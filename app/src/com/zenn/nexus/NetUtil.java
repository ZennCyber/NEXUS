package com.zenn.nexus;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Util HTTP mentah berbasis socket — tanpa library luar.
 * Semua konversi byte<->teks memakai ISO-8859-1 agar byte mentah tidak berubah.
 */
public class NetUtil {

    public static final Charset LATIN = Charset.forName("ISO-8859-1");
    public static final int MAX_HEADER = 64 * 1024;
    public static final int MAX_BODY_CAPTURE = 32 * 1024 * 1024;

    public static class Headers {
        public String firstLine = "";
        public final List<String[]> pairs = new ArrayList<>(); // [nama, nilai]

        public String get(String name) {
            for (String[] p : pairs) {
                if (p[0].equalsIgnoreCase(name)) return p[1];
            }
            return null;
        }
    }

    public static Headers parseHeaders(byte[] block) {
        Headers h = new Headers();
        String text = new String(block, LATIN);
        String[] lines = text.split("\r\n|\n", -1);
        if (lines.length > 0) h.firstLine = lines[0].trim();
        for (int i = 1; i < lines.length; i++) {
            String ln = lines[i];
            if (ln.isEmpty()) continue;
            int c = ln.indexOf(':');
            if (c > 0) {
                h.pairs.add(new String[]{ln.substring(0, c).trim(), ln.substring(c + 1).trim()});
            }
        }
        return h;
    }

    /** Baca blok header sampai CRLFCRLF (atau LFLF). Null bila koneksi tutup sebelum ada data. */
    public static byte[] readHeaderBlock(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int w0 = -1, w1 = -1, w2 = -1, w3 = -1; // jendela 4 byte terakhir
        int b;
        boolean any = false;
        while ((b = in.read()) != -1) {
            any = true;
            buf.write(b);
            if (buf.size() > MAX_HEADER) throw new IOException("Header terlalu besar");
            w0 = w1; w1 = w2; w2 = w3; w3 = b;
            if (w0 == '\r' && w1 == '\n' && w2 == '\r' && w3 == '\n') break;
            if (w2 == '\n' && w3 == '\n') break;
        }
        if (!any) return null;
        return buf.toByteArray();
    }

    private static void readFully(InputStream in, byte[] dst, int off, int len) throws IOException {
        int got = 0;
        while (got < len) {
            int r = in.read(dst, off + got, len - got);
            if (r == -1) throw new IOException("Koneksi tertutup di tengah body");
            got += r;
        }
    }

    public static class BodyRead {
        public byte[] raw = new byte[0];       // byte body apa adanya (untuk relay, termasuk framing chunk)
        public byte[] content = new byte[0];   // body setelah de-chunk (untuk tampil/teruskan)
    }

    /**
     * Baca body sesuai framing header. Mengisi raw (byte persis dari kabel,
     * termasuk framing chunk) dan content (isi bersih).
     * untilEof=true dipakai untuk respons tanpa Content-Length.
     */
    public static BodyRead readBody(InputStream in, Headers h, boolean untilEof) throws IOException {
        BodyRead out = new BodyRead();
        String te = h.get("Transfer-Encoding");
        String cl = h.get("Content-Length");
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        if (te != null && te.toLowerCase().contains("chunked")) {
            while (true) {
                // baca baris ukuran chunk sambil merekam byte mentahnya
                ByteArrayOutputStream lineBuf = new ByteArrayOutputStream();
                int b;
                while ((b = in.read()) != -1) {
                    lineBuf.write(b);
                    raw.write(b);
                    if (b == '\n') break;
                }
                String line = new String(lineBuf.toByteArray(), LATIN).trim();
                int semi = line.indexOf(';');
                if (semi >= 0) line = line.substring(0, semi).trim();
                int size;
                try {
                    size = line.isEmpty() ? 0 : Integer.parseInt(line, 16);
                } catch (NumberFormatException nfe) {
                    // Jangan biarkan NumberFormatException (unchecked) lolos
                    // dari method yang hanya menyatakan throws IOException.
                    throw new IOException("Ukuran chunk tidak valid: \"" + line + "\"");
                }
                // S3: validasi ukuran chunk SEBELUM alokasi agar server jahat/aneh
                // tidak memicu OutOfMemoryError lewat ukuran chunk raksasa.
                if (size < 0 || size > MAX_BODY_CAPTURE) {
                    throw new IOException("Ukuran chunk tidak wajar: " + size);
                }
                if (size == 0) {
                    // trailer sampai baris kosong
                    while (true) {
                        ByteArrayOutputStream tl = new ByteArrayOutputStream();
                        while ((b = in.read()) != -1) {
                            tl.write(b);
                            raw.write(b);
                            if (b == '\n') break;
                        }
                        if (tl.size() <= 2) break;
                    }
                    break;
                }
                byte[] chunk = new byte[size];
                readFully(in, chunk, 0, size);
                raw.write(chunk);
                content.write(chunk);
                // CRLF penutup chunk
                int c1 = in.read();
                if (c1 != -1) raw.write(c1);
                if (c1 == '\r') {
                    int c2 = in.read();
                    if (c2 != -1) raw.write(c2);
                }
                if (raw.size() > MAX_BODY_CAPTURE) throw new IOException("Body terlalu besar");
            }
        } else if (cl != null) {
            int len;
            try {
                len = Integer.parseInt(cl.trim());
            } catch (Exception e) {
                // Content-Length yang tidak terbaca adalah kesalahan protokol;
                // dulu diam-diam dianggap 0 sehingga body terpotong tanpa
                // catatan. Sekarang ditolak dengan alasan yang jelas.
                throw new IOException("Content-Length tidak valid: \"" + cl.trim() + "\"");
            }
            if (len < 0 || len > MAX_BODY_CAPTURE) throw new IOException("Content-Length tidak wajar");
            byte[] body = new byte[len];
            readFully(in, body, 0, len);
            raw.write(body);
            content.write(body);
        } else if (untilEof) {
            byte[] tmp = new byte[8192];
            int r;
            while ((r = in.read(tmp)) != -1) {
                raw.write(tmp, 0, r);
                content.write(tmp, 0, r);
                if (raw.size() > MAX_BODY_CAPTURE) throw new IOException("Body terlalu besar");
            }
        }
        out.raw = raw.toByteArray();
        out.content = content.toByteArray();
        return out;
    }

    public static class Target {
        public String host = "";
        public int port = 80;
        public boolean tls = false;
        public String pathQuery = "/";
    }

    /** Uraikan request-target (absolute-form / origin-form / authority-form) + header Host. */
    public static Target parseTarget(String requestTarget, Headers h) {
        Target t = new Target();
        String rt = requestTarget == null ? "" : requestTarget.trim();
        if (rt.startsWith("http://") || rt.startsWith("https://")) {
            t.tls = rt.startsWith("https://");
            String rest = rt.substring(t.tls ? 8 : 7);
            int slash = rest.indexOf('/');
            String authority = slash >= 0 ? rest.substring(0, slash) : rest;
            t.pathQuery = slash >= 0 ? rest.substring(slash) : "/";
            applyAuthority(t, authority, t.tls ? 443 : 80);
        } else if (rt.startsWith("/")) {
            t.pathQuery = rt;
            String host = h.get("Host");
            if (host != null) applyAuthority(t, host, 80);
        } else {
            // authority-form (CONNECT)
            applyAuthority(t, rt, 443);
            t.pathQuery = rt;
        }
        if (t.pathQuery.isEmpty()) t.pathQuery = "/";
        return t;
    }

    private static void applyAuthority(Target t, String authority, int defPort) {
        String a = authority.trim();
        int colon = a.lastIndexOf(':');
        if (colon > 0 && a.indexOf(']') < colon) {
            t.host = a.substring(0, colon);
            try {
                t.port = Integer.parseInt(a.substring(colon + 1));
            } catch (Exception e) {
                t.port = defPort;
            }
        } else {
            t.host = a;
            t.port = defPort;
        }
        // Literal IPv6 datang berkurung siku ("[::1]"); kurungnya harus
        // dilepas agar nama host bisa di-resolve / disambungkan.
        if (t.host.startsWith("[") && t.host.endsWith("]") && t.host.length() > 2) {
            t.host = t.host.substring(1, t.host.length() - 1);
        }
    }

    /**
     * Pisahkan baris request menjadi token (metode, target, versi) dengan
     * toleransi spasi ganda / tab. Dulu pemanggil memakai split(" ", 3)
     * sehingga "GET␣␣/x HTTP/1.1" menghasilkan target kosong dan request
     * yang sah ditolak sebagai tidak ber-Host.
     */
    public static String[] splitRequestLine(String line) {
        if (line == null) return new String[0];
        String t = line.trim();
        if (t.isEmpty()) return new String[0];
        return t.split("\\s+");
    }

    /**
     * Bangun request origin-form untuk diteruskan ke server asal.
     * Connection dipaksa "close" agar respons mudah dibaca sampai selesai.
     */
    public static byte[] buildForwardRequest(String method, Target t, Headers h, byte[] body) {
        StringBuilder sb = new StringBuilder();
        sb.append(method).append(' ').append(t.pathQuery).append(" HTTP/1.1\r\n");
        boolean hasHost = false;
        for (String[] p : h.pairs) {
            String name = p[0];
            if (name.equalsIgnoreCase("Connection")
                    || name.equalsIgnoreCase("Proxy-Connection")
                    || name.equalsIgnoreCase("Content-Length")
                    || name.equalsIgnoreCase("Transfer-Encoding")
                    || name.equalsIgnoreCase("Keep-Alive")) {
                continue;
            }
            if (name.equalsIgnoreCase("Host")) hasHost = true;
            sb.append(name).append(": ").append(p[1]).append("\r\n");
        }
        if (!hasHost) {
            sb.append("Host: ").append(t.host);
            if (t.port != 80 && t.port != 443) sb.append(':').append(t.port);
            sb.append("\r\n");
        }
        sb.append("Content-Length: ").append(body == null ? 0 : body.length).append("\r\n");
        sb.append("Connection: close\r\n");
        sb.append("\r\n");
        byte[] head = sb.toString().getBytes(LATIN);
        if (body == null || body.length == 0) return head;
        byte[] out = new byte[head.length + body.length];
        System.arraycopy(head, 0, out, 0, head.length);
        System.arraycopy(body, 0, out, head.length, body.length);
        return out;
    }

    public static class RawResponse {
        public int status = 0;
        public String statusLine = "";
        public byte[] raw = new byte[0];
        public long millis = 0;
    }

    /**
     * Kirim request mentah (dipakai Repeater dan penerusan proxy).
     * Mengembalikan respons mentah lengkap (header+body sesuai framing).
     * method dipakai untuk aturan body: respons atas request HEAD tidak
     * pernah membawa body (S2), sama seperti status 1xx/204/304.
     */
    public static RawResponse exchange(String method, String host, int port, boolean tls, byte[] requestBytes,
                                       int connectTimeoutMs, int readTimeoutMs) throws IOException {
        Socket sock;
        if (tls) {
            SSLSocketFactory f = (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket ss = (SSLSocket) f.createSocket();
            ss.connect(new InetSocketAddress(host, port), connectTimeoutMs);
            ss.setSoTimeout(readTimeoutMs);
            // SNI: tanpa nama host, server virtual-host (Vercel/Cloudflare)
            // bisa menyajikan sertifikat bawaan atau menolak handshake.
            // Hanya untuk nama host (bukan literal IP); kegagalan memasang
            // SNI tidak boleh menggagalkan koneksi — lanjut tanpa SNI.
            try {
                if (host != null && !looksLikeIp(host)) {
                    SSLParameters params = ss.getSSLParameters();
                    params.setServerNames(Collections.singletonList(new SNIHostName(host)));
                    ss.setSSLParameters(params);
                }
            } catch (Exception ignored) { }
            ss.startHandshake();
            sock = ss;
        } else {
            Socket s = new Socket();
            s.connect(new InetSocketAddress(host, port), connectTimeoutMs);
            s.setSoTimeout(readTimeoutMs);
            sock = s;
        }
        long t0 = System.currentTimeMillis();
        try {
            OutputStream out = sock.getOutputStream();
            out.write(requestBytes);
            out.flush();
            InputStream in = sock.getInputStream();
            byte[] headBlock = readHeaderBlock(in);
            if (headBlock == null) throw new IOException("Server tidak menjawab");
            Headers rh = parseHeaders(headBlock);
            // status 1xx/204/304 tidak punya body; respons HEAD juga tidak (S2)
            int status = parseStatus(rh.firstLine);
            boolean headRequest = method != null && method.equalsIgnoreCase("HEAD");
            BodyRead body;
            if (headRequest || (status >= 100 && status < 200) || status == 204 || status == 304) {
                body = new BodyRead();
            } else {
                body = readBody(in, rh, true);
            }
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            all.write(headBlock);
            all.write(body.raw);
            RawResponse rr = new RawResponse();
            rr.status = status;
            rr.statusLine = rh.firstLine;
            rr.raw = all.toByteArray();
            rr.millis = System.currentTimeMillis() - t0;
            return rr;
        } finally {
            try { sock.close(); } catch (Exception ignored) { }
        }
    }

    /** Tebakan sederhana: literal IPv4/IPv6 (untuk keperluan SNI saja). */
    private static boolean looksLikeIp(String host) {
        if (host.indexOf(':') >= 0) return true; // IPv6
        boolean allNumDot = true;
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            if (!(c >= '0' && c <= '9' || c == '.')) { allNumDot = false; break; }
        }
        return allNumDot;
    }

    public static int parseStatus(String statusLine) {
        if (statusLine == null) return 0;
        String[] parts = statusLine.split(" ");
        for (String p : parts) {
            if (p.length() == 3) {
                try {
                    return Integer.parseInt(p);
                } catch (Exception ignored) { }
            }
        }
        return 0;
    }
}
