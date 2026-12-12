package com.zenn.nexus;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Server proxy HTTP di 127.0.0.1. Satu thread per koneksi.
 * HTTP biasa: diteruskan (atau ditahan bila intercept menyala).
 * HTTPS (CONNECT): tunnel passthrough terenkripsi — isi tidak dibaca.
 */
public class ProxyServer {

    private volatile boolean running = false;
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private final int port;
    /** Semua socket yang sedang aktif (klien + ujung jauh tunnel) agar stop() bisa menutupnya. */
    private final List<Socket> activeSockets = new CopyOnWriteArrayList<>();

    public ProxyServer(int port) {
        this.port = port;
    }

    public int getPort() {
        return port;
    }

    public synchronized void start() throws IOException {
        if (running) return;
        serverSocket = new ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"));
        running = true;
        Store.proxyRunning = true;
        Store.lastError = "";
        acceptThread = new Thread(new Runnable() {
            @Override
            public void run() {
                acceptLoop();
            }
        }, "nexus-accept");
        acceptThread.start();
    }

    public synchronized void stop() {
        running = false;
        Store.proxyRunning = false;
        if (serverSocket != null) {
            try { serverSocket.close(); } catch (Exception ignored) { }
            serverSocket = null;
        }
        // S5: lepaskan semua request yang tertahan di Intercept sebagai Drop,
        // supaya browser tidak menggantung sampai timeout 180 detik.
        for (Store.Pending p : new java.util.ArrayList<>(Store.pending)) {
            p.drop();
        }
        // Tutup semua socket aktif (koneksi biasa maupun kedua ujung tunnel).
        for (Socket s : activeSockets) {
            closeQuiet(s);
        }
        activeSockets.clear();
    }

    public boolean isRunning() {
        return running;
    }

    private void acceptLoop() {
        while (running) {
            try {
                final Socket client = serverSocket.accept();
                Thread t = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        handle(client);
                    }
                }, "nexus-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (!running) return;
                if (serverSocket == null || serverSocket.isClosed()) return;
                // Kesalahan sementara: beri jeda singkat. Tanpa jeda, accept()
                // yang gagal beruntun (mis. kehabisan file descriptor karena
                // tunnel menumpuk) membuat loop ini berputar panas dan
                // membakar CPU.
                try {
                    Thread.sleep(100);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private void handle(Socket client) {
        activeSockets.add(client);
        try {
            handleInner(client);
        } finally {
            activeSockets.remove(client);
        }
    }

    private void handleInner(Socket client) {
        Store.Entry entry = new Store.Entry();
        entry.id = Store.newId();
        entry.time = System.currentTimeMillis();
        try {
            client.setSoTimeout(60000);
            InputStream in = new BufferedInputStream(client.getInputStream());
            OutputStream out = client.getOutputStream();
            byte[] headBlock = NetUtil.readHeaderBlock(in);
            if (headBlock == null) {
                closeQuiet(client);
                return;
            }
            NetUtil.Headers headers = NetUtil.parseHeaders(headBlock);
            String[] rl = NetUtil.splitRequestLine(headers.firstLine);
            if (rl.length < 2) {
                sendSimple(out, 400, "Request tidak dikenali.");
                closeQuiet(client);
                return;
            }
            String method = rl[0].toUpperCase();
            String target = rl[1];
            entry.method = method;

            if (method.equals("CONNECT")) {
                doTunnel(client, in, out, target, entry);
                return;
            }

            NetUtil.Target t = NetUtil.parseTarget(target, headers);
            // R2: request tanpa Host yang jelas tidak punya tujuan — tolak 400,
            // jangan diteruskan ke host kosong (yang bisa berujung ke HP sendiri).
            if (t.host == null || t.host.trim().isEmpty()) {
                entry.status = 400;
                entry.note = "Ditolak: header Host tidak ada / tujuan tidak jelas.";
                entry.reqText = new String(headBlock, NetUtil.LATIN);
                Store.addHistory(entry);
                sendSimple(out, 400, "Request tidak memiliki header Host / tujuan yang jelas.");
                closeQuiet(client);
                return;
            }
            entry.host = t.host;
            entry.url = targetUrl(t);

            NetUtil.BodyRead body = NetUtil.readBody(in, headers, false);
            byte[] bodyBytes = body.content;

            String rawText = new String(headBlock, NetUtil.LATIN)
                    + new String(bodyBytes, NetUtil.LATIN);
            entry.reqText = Store.truncate(rawText, 65536);
            entry.reqBytes = headBlock.length + body.raw.length;

            // --- Intercept: tahan request sampai pengguna memutuskan ---
            if (Store.interceptOn) {
                Store.Pending p = new Store.Pending();
                p.id = entry.id;
                p.time = entry.time;
                p.method = method;
                p.url = entry.url;
                p.rawText = rawText;
                Store.pending.add(p);
                boolean signaled = false;
                try {
                    signaled = p.latch.await(180, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) { }
                Store.pending.remove(p);
                if (!signaled || p.action == 2) {
                    entry.status = 0;
                    entry.note = !signaled
                            ? "Waktu tahan habis (180 detik), koneksi ditutup."
                            : "Dibuang (Drop) oleh pengguna.";
                    Store.addHistory(entry);
                    closeQuiet(client);
                    return;
                }
                if (p.editedText != null && !p.editedText.equals(rawText)) {
                    // Uraikan ulang request hasil editan pengguna.
                    try {
                        ParsedEdited pe = parseEdited(p.editedText);
                        method = pe.method;
                        t = pe.target;
                        headers = pe.headers;
                        bodyBytes = pe.body;
                        entry.method = method;
                        entry.host = t.host;
                        entry.url = targetUrl(t);
                        entry.reqText = Store.truncate(p.editedText, 65536);
                        entry.note = "Hasil editan di Intercept.";
                    } catch (Exception ex) {
                        entry.status = 0;
                        entry.note = "Editan tidak dapat diuraikan: " + ex.getMessage();
                        Store.addHistory(entry);
                        sendSimple(out, 400, "Request hasil editan tidak valid: " + ex.getMessage());
                        closeQuiet(client);
                        return;
                    }
                }
            }

            // --- Teruskan ke server asal ---
            // R1: hormati skema dari request-target — absolute-form https://
            // diteruskan lewat TLS (flag dari parseTarget), bukan HTTP polos.
            byte[] fwd = NetUtil.buildForwardRequest(method, t, headers, bodyBytes);
            NetUtil.RawResponse resp = NetUtil.exchange(method, t.host, t.port, t.tls, fwd, 15000, 45000);
            out.write(resp.raw);
            out.flush();
            entry.status = resp.status;
            entry.respBytes = resp.raw.length;
            entry.respText = Store.truncate(new String(resp.raw, NetUtil.LATIN), 65536);
            Store.addHistory(entry);
            closeQuiet(client);
        } catch (Exception e) {
            entry.status = 502;
            entry.note = "Gagal meneruskan: " + e.getMessage();
            entry.respText = "";
            Store.addHistory(entry);
            try {
                sendSimple(client.getOutputStream(), 502,
                        "NEXUS tidak dapat menghubungi server tujuan.\nSebab: " + e.getMessage()
                                + "\nPeriksa koneksi internet dan alamat tujuan.");
            } catch (Exception ignored) { }
            closeQuiet(client);
        }
    }

    private static String targetUrl(NetUtil.Target t) {
        String scheme = t.tls ? "https" : "http";
        int def = t.tls ? 443 : 80;
        return scheme + "://" + t.host + (t.port != def ? ":" + t.port : "") + t.pathQuery;
    }

    private static class ParsedEdited {
        String method;
        NetUtil.Target target;
        NetUtil.Headers headers;
        byte[] body;
    }

    private ParsedEdited parseEdited(String text) throws Exception {
        int headEnd = text.indexOf("\r\n\r\n");
        int sepLen = 4;
        if (headEnd < 0) {
            headEnd = text.indexOf("\n\n");
            sepLen = 2;
        }
        if (headEnd < 0) throw new Exception("Tidak ada baris kosong pemisah header dan body.");
        String headPart = text.substring(0, headEnd);
        String bodyPart = text.substring(headEnd + sepLen);
        String normalized = headPart.replace("\r\n", "\n").replace("\n", "\r\n") + "\r\n\r\n";
        NetUtil.Headers h = NetUtil.parseHeaders(normalized.getBytes(NetUtil.LATIN));
        String[] rl = NetUtil.splitRequestLine(h.firstLine);
        if (rl.length < 2) throw new Exception("Baris pertama harus: METODE URL HTTP/1.1");
        ParsedEdited pe = new ParsedEdited();
        pe.method = rl[0].toUpperCase();
        pe.target = NetUtil.parseTarget(rl[1], h);
        pe.headers = h;
        pe.body = bodyPart.getBytes(NetUtil.LATIN);
        return pe;
    }

    /** Batas diam tunnel: tanpa data selama ini, arah itu dianggap selesai. */
    private static final int TUNNEL_IDLE_MS = 120000;

    private void doTunnel(Socket client, InputStream in, OutputStream out,
                          String authority, Store.Entry entry) {
        NetUtil.Target t = NetUtil.parseTarget(authority, null);
        entry.host = t.host;
        entry.url = "https://" + authority;
        entry.reqText = "CONNECT " + authority + " HTTP/1.1";
        Socket remote = null;
        boolean recorded = false;
        try {
            remote = new Socket();
            remote.connect(new java.net.InetSocketAddress(t.host, t.port), 15000);
            activeSockets.add(remote);
            // S1: timeout idle di kedua socket — tunnel yang ditinggalkan
            // browser tidak lagi menggantungkan thread selamanya.
            remote.setSoTimeout(TUNNEL_IDLE_MS);
            client.setSoTimeout(TUNNEL_IDLE_MS);
            out.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(NetUtil.LATIN));
            out.flush();

            // S1: catat ke Riwayat SEKARANG (tunnel terbuka), bukan menunggu
            // kedua arah mati. Byte diisi di akhir; objek yang sama terlihat UI.
            entry.status = 200;
            entry.respText = "";
            entry.note = "Tunnel HTTPS terbuka — isi terenkripsi, tidak dapat dibaca.";
            Store.addHistory(entry);
            recorded = true;

            final Socket r = remote;
            final InputStream clientIn = in;
            final OutputStream clientOut = out;
            final AtomicLong upBytes = new AtomicLong(0);
            final AtomicLong downBytes = new AtomicLong(0);
            Thread up = new Thread(new Runnable() {
                @Override
                public void run() {
                    pump(clientIn, r, upBytes);
                }
            }, "nexus-tun-up");
            Thread down = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        pump(r.getInputStream(), client, downBytes);
                    } catch (Exception ignored) { }
                }
            }, "nexus-tun-down");
            up.setDaemon(true);
            down.setDaemon(true);
            up.start();
            down.start();
            // S1: jangan join() tanpa batas — beri tenggat keseluruhan, lalu
            // paksa tutup kedua socket agar thread pump ikut selesai.
            long deadline = System.currentTimeMillis() + 10L * 60L * 1000L;
            while ((up.isAlive() || down.isAlive()) && System.currentTimeMillis() < deadline) {
                up.join(1000);
                down.join(250);
            }
            closeQuiet(client);
            closeQuiet(r);
            up.join(2000);
            down.join(2000);
            entry.reqBytes = upBytes.get();
            entry.respBytes = downBytes.get();
            entry.note = "Tunnel HTTPS selesai — isi terenkripsi, tidak dapat dibaca. Naik "
                    + upBytes.get() + " B, turun " + downBytes.get() + " B.";
        } catch (Exception e) {
            entry.status = 502;
            entry.note = "Tunnel HTTPS gagal: " + e.getMessage();
            if (!recorded) Store.addHistory(entry);
            try {
                sendSimple(out, 502, "NEXUS gagal membuka tunnel ke " + authority + ": " + e.getMessage());
            } catch (Exception ignored) { }
        } finally {
            closeQuiet(client);
            closeQuiet(remote);
            if (remote != null) activeSockets.remove(remote);
        }
    }

    /**
     * Salin byte dari in ke socket tujuan. Saat arah ini selesai (EOF,
     * timeout idle, atau error), output socket tujuan di-shutdown agar arah
     * sebaliknya ikut selesai — tidak ada thread yang parkir selamanya (S1).
     */
    private static void pump(InputStream in, Socket dest, AtomicLong counter) {
        byte[] buf = new byte[16384];
        int r;
        try {
            OutputStream out = dest.getOutputStream();
            while ((r = in.read(buf)) != -1) {
                out.write(buf, 0, r);
                out.flush();
                counter.addAndGet(r);
            }
        } catch (Exception ignored) {
            // EOF paksa / timeout idle / socket ditutup — arah ini selesai.
        } finally {
            try { dest.shutdownOutput(); } catch (Exception ignored) { }
        }
    }

    private void sendSimple(OutputStream out, int code, String message) {
        try {
            String reason = code == 400 ? "Bad Request" : "Bad Gateway";
            byte[] body = (message == null ? "" : message).getBytes("UTF-8");
            String head = "HTTP/1.1 " + code + " " + reason + "\r\n"
                    + "Content-Type: text/plain; charset=utf-8\r\n"
                    + "Content-Length: " + body.length + "\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(head.getBytes(NetUtil.LATIN));
            out.write(body);
            out.flush();
        } catch (Exception ignored) { }
    }

    private static void closeQuiet(Socket s) {
        if (s != null) {
            try { s.close(); } catch (Exception ignored) { }
        }
    }
}
