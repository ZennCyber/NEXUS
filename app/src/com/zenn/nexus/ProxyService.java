package com.zenn.nexus;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/** Service agar proxy tetap hidup saat pengguna pindah ke browser. */
public class ProxyService extends Service {

    private ProxyServer server;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        int port = Store.port;
        Notification notif = buildNotification(port);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(1, notif);
            }
        } catch (Exception e) {
            // Bila foreground ditolak sistem, tetap coba jalankan server.
            Store.lastError = "Notifikasi foreground gagal: " + e.getMessage();
        }
        // S4: bila server sudah berjalan di port LAMA sedangkan Store.port
        // sudah diganti pengguna, matikan server lama dan buat ulang di
        // port baru — UI tidak lagi mengklaim port yang tidak dipakai.
        if (server != null && server.getPort() != port) {
            server.stop();
            server = null;
        }
        if (server == null) {
            server = new ProxyServer(port);
            try {
                server.start();
            } catch (Exception e) {
                Store.proxyRunning = false;
                Store.lastError = "Port " + port + " tidak dapat dipakai: " + e.getMessage()
                        + " — coba port lain, misalnya 8888.";
                stopSelf();
            }
        }
        return START_STICKY;
    }

    // Konstruktor Notification.Builder(Context) tanpa channel memang
    // deprecated sejak API 26, tetapi tetap satu-satunya jalan di API 24–25;
    // cabang >= 26 memakai konstruktor ber-channel. Warning ditekan di sini
    // saja, bukan di seluruh file.
    @SuppressWarnings("deprecation")
    private Notification buildNotification(int port) {
        String channelId = "nexus_proxy";
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(channelId) == null) {
                NotificationChannel ch = new NotificationChannel(
                        channelId, "Proxy NEXUS", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Menandakan proxy NEXUS sedang berjalan");
                nm.createNotificationChannel(ch);
            }
        }
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int piFlags = Build.VERSION.SDK_INT >= 23
                ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                : PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, piFlags);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, channelId)
                : new Notification.Builder(this);
        b.setContentTitle("NEXUS Proxy berjalan")
                .setContentText("Mendengarkan di 127.0.0.1:" + port)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentIntent(pi)
                .setOngoing(true);
        return b.build();
    }

    @Override
    public void onDestroy() {
        if (server != null) {
            server.stop();
            server = null;
        }
        Store.proxyRunning = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
