package com.zenn.nexus;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;

/** State bersama antara ProxyService/ProxyServer dan UI. Semua di memori. */
public class Store {

    public static volatile boolean proxyRunning = false;
    public static volatile boolean interceptOn = false;
    public static volatile int port = 8080;
    public static volatile String lastError = "";

    public static class Entry {
        public long id;
        public long time;
        public String method = "";
        public String url = "";
        public String host = "";
        public int status = 0;
        public long reqBytes = 0;
        public long respBytes = 0;
        public String reqText = "";
        public String respText = "";
        public String note = "";
    }

    public static class Pending {
        public long id;
        public long time;
        public String method = "";
        public String url = "";
        public String rawText = "";
        public volatile String editedText = null;
        public volatile int action = 0; // 0=menunggu 1=teruskan 2=buang
        public final CountDownLatch latch = new CountDownLatch(1);

        // Keputusan pertama yang menang: Forward/Drop yang datang belakangan
        // (klik ganda, atau stop() setelah Forward) tidak boleh membalik
        // action yang sudah dibaca thread proxy.
        public synchronized void forward(String edited) {
            if (action != 0) return;
            editedText = edited;
            action = 1;
            latch.countDown();
        }

        public synchronized void drop() {
            if (action != 0) return;
            action = 2;
            latch.countDown();
        }
    }

    private static long nextId = 1;

    public static synchronized long newId() {
        return nextId++;
    }

    public static final List<Entry> history = new CopyOnWriteArrayList<>();
    public static final List<Pending> pending = new CopyOnWriteArrayList<>();

    public static void addHistory(Entry e) {
        // Tambah + pangkas harus atomik: tanpa kunci, dua thread proxy yang
        // bersamaan bisa berlomba pada indeks terakhir CopyOnWriteArrayList
        // (IndexOutOfBoundsException / terpangkas berlebih).
        synchronized (history) {
            history.add(0, e);
            while (history.size() > 200) {
                history.remove(history.size() - 1);
            }
        }
    }

    public static Pending findPending(long id) {
        for (Pending p : pending) {
            if (p.id == id) return p;
        }
        return null;
    }

    public static Entry findEntry(long id) {
        for (Entry e : history) {
            if (e.id == id) return e;
        }
        return null;
    }

    public static List<Entry> historySnapshot() {
        return new ArrayList<>(history);
    }

    public static String truncate(String s, int max) {
        if (s == null) return "";
        if (s.length() <= max) return s;
        return s.substring(0, max) + "\n... [dipotong, total " + s.length() + " karakter]";
    }
}
