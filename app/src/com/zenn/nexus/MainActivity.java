package com.zenn.nexus;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Map;

/**
 * NEXUS v1.6 — proxy pencegat untuk belajar pentest.
 * Semua UI dibangun programatis; dua tema: V1 Monokrom, V2 Pink.
 * Enam fitur di nav bawah (tombol beneran + ikon SVG); Panduan dan
 * Pengaturan berada di kiri atas (ikon buku dan gir).
 */
public class MainActivity extends Activity {

    // ---------- Tema ----------
    static class Theme {
        String name;
        int bg, panel, panelAlt, border, text, muted, accent, accentText, danger, wallOverlay;
        int glassFill, glassStroke;
        String wallpaper;
        String[] banners; // [0] = banner Home; fitur lain merotasi daftar ini
        Typeface fontDisplay, fontBody;
    }

    private Theme theme;
    private String themeId;
    private SharedPreferences prefs;

    private FrameLayout content;
    private LinearLayout navBar;
    private String screen = "home";
    private long screenArg = -1;
    private TextView homeStatus;
    private Button homeToggle;
    private final Map<String, SpinButton> navButtons = new HashMap<>();
    private final Map<String, Integer> navIcons = new HashMap<>();
    private String repeaterText =
            "GET http://neverssl.com/ HTTP/1.1\nHost: neverssl.com\nUser-Agent: NEXUS-Repeater\nAccept: */*\n\n";
    private String repeaterStatus = "";
    private String repeaterResult = "";
    private String decoderInput = "";
    private String decoderOutput = "";

    private static Typeface FONT_V1, FONT_V2, FONT_V2B;

    private static final String[] FEATURES =
            {"home", "proxy", "intercept", "riwayat", "repeater", "decoder"};
    private static final String[] FEATURE_LABELS =
            {"Home", "Proxy", "Intercept", "Riwayat", "Repeater", "Decoder"};
    private static final int[] FEATURE_ICONS = {
            R.drawable.ic_home, R.drawable.ic_proxy, R.drawable.ic_intercept,
            R.drawable.ic_history, R.drawable.ic_repeat, R.drawable.ic_code};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refreshDynamic();
            handler.postDelayed(this, 1200);
        }
    };

    private static final Map<String, Bitmap> IMG_CACHE = new HashMap<>();

    // ---------- Tombol berputar (efek tekan 360 derajat) ----------

    private static final Handler SPIN_HANDLER = new Handler(Looper.getMainLooper());

    /** Putar view 360 derajat secara smooth, lalu jalankan aksi di tengah putaran. */
    static void spinThen(final View v, final Runnable action) {
        if (v != null) {
            v.animate().rotationBy(360f).setDuration(540)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
        if (action != null) {
            SPIN_HANDLER.postDelayed(action, 260);
        }
    }

    /** Button yang otomatis berputar 360 derajat setiap kali dipencet. */
    static class SpinButton extends Button {
        SpinButton(Context c) {
            super(c);
        }

        @Override
        public void setOnClickListener(final OnClickListener l) {
            if (l == null) {
                super.setOnClickListener(null);
                return;
            }
            super.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(final View v) {
                    spinThen(v, new Runnable() {
                        @Override
                        public void run() {
                            l.onClick(v);
                        }
                    });
                }
            });
        }
    }

    // ---------- Siklus hidup ----------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("nexus", MODE_PRIVATE);
        themeId = prefs.getString("theme", "v1");
        Store.port = prefs.getInt("port", 8080);
        Store.interceptOn = prefs.getBoolean("intercept", false);
        // Android 13+: POST_NOTIFICATIONS sudah dideklarasikan di manifest,
        // tetapi tanpa permintaan runtime sistem menyembunyikan notifikasi
        // foreground proxy dari laci notifikasi. Minta sekali di awal;
        // sesudah ditolak, panggilan berikutnya tidak memunculkan dialog.
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            try {
                requestPermissions(
                        new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1);
            } catch (Exception ignored) { }
        }
        loadFonts();
        theme = makeTheme(themeId);
        buildUi();
        showScreen("home", -1);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(refresher);
        handler.post(refresher);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refresher);
    }

    private void loadFonts() {
        if (FONT_V1 != null) return;
        try {
            FONT_V1 = Typeface.createFromAsset(getAssets(), "fonts/font-v1.ttf");
        } catch (Exception e) {
            FONT_V1 = Typeface.SERIF;
        }
        try {
            FONT_V2 = Typeface.createFromAsset(getAssets(), "fonts/font-v2.ttf");
        } catch (Exception e) {
            FONT_V2 = Typeface.DEFAULT;
        }
        try {
            FONT_V2B = Typeface.createFromAsset(getAssets(), "fonts/font-v2-bold.ttf");
        } catch (Exception e) {
            FONT_V2B = Typeface.DEFAULT_BOLD;
        }
    }

    private Theme makeTheme(String id) {
        Theme t = new Theme();
        if ("v2".equals(id)) {
            t.name = "V2 Pink";
            t.bg = 0xFFFFF6F9;
            t.panel = 0xFFFFFFFF;
            t.panelAlt = 0xCCFDE7F0;
            t.border = 0xFFE3A6BE;
            t.text = 0xFF40222F;
            t.muted = 0xFF9A6B7E;
            t.accent = 0xFFD6336C;
            t.accentText = 0xFFFFFFFF;
            t.danger = 0xFFB00020;
            t.wallOverlay = 0xB8FFF6F9;
            t.glassFill = 0xD9FFFFFF;
            t.glassStroke = 0xFFF0A8C4;
            t.wallpaper = "wallpaper-2.jpg";
            t.banners = new String[]{"banner-2.jpg", "banner-3.jpg", "banner-4.jpg"};
            t.fontDisplay = FONT_V2B;
            t.fontBody = FONT_V2;
        } else {
            t.name = "V1 Monokrom";
            t.bg = 0xFF0B0B0B;
            t.panel = 0xFF161616;
            t.panelAlt = 0xCC1F1F1F;
            t.border = 0xFF3D3D3D;
            t.text = 0xFFF2F2F2;
            t.muted = 0xFF9E9E9E;
            t.accent = 0xFFF2F2F2;
            t.accentText = 0xFF0B0B0B;
            t.danger = 0xFFD64545;
            t.wallOverlay = 0xA6000000;
            t.glassFill = 0xD9161616;
            t.glassStroke = 0xFF5A5A5A;
            t.wallpaper = "wallpaper-1.jpg";
            t.banners = new String[]{"home-v1.jpg", "banner-1.jpg", "banner-v1-b.jpg"};
            t.fontDisplay = FONT_V1;
            t.fontBody = Typeface.SERIF;
        }
        return t;
    }

    // ---------- Kerangka UI ----------

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(theme.bg);

        // KERANGKA KEBAL (v1.4): header diberi TINGGI TETAP dp(56), bukan
        // WRAP_CONTENT. Riwayat bug layar kosong: di HP Zenn, bar header
        // terbukti menempati seluruh tinggi jendela (latar panel menutupi
        // 100% layar, anak-anaknya terpusat vertikal, konten+nav terdorong
        // keluar) pada v1.1 (addView tanpa params), v1.2, dan v1.3 (params
        // eksplisit WRAP) — gejalanya identik di ketiganya. Klaim lama bahwa
        // params bawaan LinearLayout vertikal adalah tinggi MATCH_PARENT
        // itu KELIRU: generateDefaultLayoutParams() untuk orientasi
        // vertikal menghasilkan (MATCH_PARENT, WRAP_CONTENT). Jadi params
        // bukan akarnya; yang terbukti hanya: bug muncul sejak header ada
        // (v1.0 tanpa header tampil normal) dan bar header-lah yang
        // mengklaim jendela. Dengan tinggi konkret dp(56), induk memberi
        // spesifikasi EXACTLY 56dp — bar secara fisik tidak bisa lagi
        // mengklaim jendela, apa pun keanehan pengukurannya di perangkat.
        root.addView(buildHeader(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));

        View line1 = new View(this);
        line1.setBackgroundColor(theme.border);
        root.addView(line1, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        View line2 = new View(this);
        line2.setBackgroundColor(theme.border);
        root.addView(line2, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setBackgroundColor(theme.panel);
        navButtons.clear();
        navIcons.clear();
        for (int i = 0; i < FEATURES.length; i++) {
            final String key = FEATURES[i];
            SpinButton b = new SpinButton(this);
            b.setText(FEATURE_LABELS[i]);
            b.setTextSize(10.5f);
            b.setAllCaps(false);
            b.setTypeface(theme.fontDisplay);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setPadding(dp(2), dp(6), dp(2), dp(6));
            b.setCompoundDrawablePadding(dp(2));
            // v1.5: sel nav menjadi pil kaca — beri margin antar-sel agar
            // pil tidak saling menempel; total tinggi tetap 58dp seperti v1.4.
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, dp(52), 1f);
            nlp.setMargins(dp(2), dp(3), dp(2), dp(3));
            b.setLayoutParams(nlp);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showScreen(key, -1);
                }
            });
            navBar.addView(b);
            navButtons.put(key, b);
            navIcons.put(key, FEATURE_ICONS[i]);
        }
        // Params eksplisit juga di sini — alasan sama seperti header di atas.
        root.addView(navBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
    }

    /** Bar atas: Panduan (buku) dan Pengaturan (gir) di kiri atas, bersebelahan. */
    private LinearLayout buildHeader() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(theme.panel);
        bar.setPadding(dp(10), dp(6), dp(10), dp(6));

        bar.addView(headerIcon(R.drawable.ic_book, new Runnable() {
            @Override
            public void run() {
                showScreen("panduan", -1);
            }
        }));
        bar.addView(headerIcon(R.drawable.ic_gear, new Runnable() {
            @Override
            public void run() {
                showScreen("pengaturan", -1);
            }
        }));

        TextView title = new TextView(this);
        title.setText("NEXUS");
        title.setTextSize(18);
        title.setTextColor(theme.text);
        title.setTypeface(theme.fontDisplay);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(dp(10), 0, 0, 0);
        title.setLayoutParams(tlp);
        bar.addView(title);

        View spacer = new View(this);
        bar.addView(spacer, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView ver = new TextView(this);
        ver.setText(theme.name + "  •  v1.6");
        ver.setTextSize(11);
        ver.setTextColor(theme.muted);
        bar.addView(ver, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return bar;
    }

    private View headerIcon(int resId, final Runnable action) {
        LinearLayout boxL = new LinearLayout(this);
        boxL.setGravity(Gravity.CENTER);
        // Tombol ikon header (buku/gir): lingkaran penuh + glass (v1.5).
        boxL.setBackground(pillGlass(theme.panelAlt, theme.border));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(40), dp(40));
        lp.setMargins(0, 0, dp(8), 0);
        boxL.setLayoutParams(lp);
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(tintedIcon(resId, theme.text));
        boxL.addView(iv, new LinearLayout.LayoutParams(dp(22), dp(22)));
        boxL.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                spinThen(v, action);
            }
        });
        return boxL;
    }

    private Drawable tintedIcon(int resId, int color) {
        Drawable d = getDrawable(resId);
        if (d != null) {
            d = d.mutate();
            d.setTint(color);
        }
        return d;
    }

    private void paintNav() {
        for (Map.Entry<String, SpinButton> e : navButtons.entrySet()) {
            SpinButton b = e.getValue();
            String key = e.getKey();
            boolean active = key.equals(screenBase());
            b.setText(navLabel(key));
            b.setCompoundDrawablesWithIntrinsicBounds(null,
                    tintedIcon(navIcons.get(key), active ? theme.accentText : theme.text),
                    null, null);
            if (active) {
                b.setBackground(pillGlass(theme.accent, theme.accent));
                b.setTextColor(theme.accentText);
            } else {
                b.setBackground(pillGlass(theme.panelAlt, theme.border));
                b.setTextColor(theme.text);
            }
        }
    }

    private String navLabel(String key) {
        switch (key) {
            case "home": return "Home";
            case "proxy": return "Proxy";
            case "intercept":
                int n = Store.pending.size();
                return n > 0 ? "Intercept (" + n + ")" : "Intercept";
            case "riwayat": return "Riwayat";
            case "repeater": return "Repeater";
            case "decoder": return "Decoder";
            default: return key;
        }
    }

    private String screenBase() {
        if (screen.equals("editor") || screen.equals("intercept")) return "intercept";
        if (screen.equals("detail")) return "riwayat";
        return screen;
    }

    private void showScreen(String name, long arg) {
        screen = name;
        screenArg = arg;
        content.removeAllViews();
        View v;
        switch (name) {
            case "proxy": v = buildProxy(); break;
            case "intercept": v = buildIntercept(); break;
            case "editor": v = buildEditor(arg); break;
            case "riwayat": v = buildRiwayat(); break;
            case "detail": v = buildDetail(arg); break;
            case "repeater": v = buildRepeater(); break;
            case "decoder": v = buildDecoder(); break;
            case "panduan": v = buildPanduan(); break;
            case "pengaturan": v = buildPengaturan(); break;
            default: v = buildHome(); break;
        }
        content.addView(v, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        paintNav();
    }

    private void refreshDynamic() {
        paintNav();
        if (screen.equals("home") && homeStatus != null) {
            homeStatus.setText(statusText());
            // Label tombol MULAI/BERHENTIKAN ikut disegarkan — dulu hanya
            // teks status yang diperbarui sehingga label bisa basi bila
            // keadaan proxy berubah di luar tombol ini.
            if (homeToggle != null) {
                homeToggle.setText(Store.proxyRunning ? "BERHENTIKAN PROXY" : "MULAI PROXY");
            }
        } else if (screen.equals("intercept") || screen.equals("riwayat")) {
            // bangun ulang daftar agar data terbaru tampil
            showScreen(screen, screenArg);
        }
    }

    private String statusText() {
        StringBuilder sb = new StringBuilder();
        sb.append("Proxy: ").append(Store.proxyRunning ? "BERJALAN" : "BERHENTI");
        sb.append("  •  Port: ").append(Store.port);
        sb.append("\nIntercept: ").append(Store.interceptOn ? "NYALA" : "MATI");
        sb.append("  •  Tertahan: ").append(Store.pending.size());
        sb.append("  •  Riwayat: ").append(Store.history.size()).append(" request");
        if (!Store.lastError.isEmpty()) {
            sb.append("\nCatatan: ").append(Store.lastError);
        }
        return sb.toString();
    }

    // ---------- Helper tampilan ----------

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable box(int fill, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(0);
        g.setColor(fill);
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    /** Liquid Glass ringan: isi semi-transparan + kilau vertikal halus + tepi highlight 1px. */
    private GradientDrawable glassBg(int fill, int stroke) {
        int top = lighten(fill, 0.16f);
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, fill});
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(0);
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    /** Varian pill KHUSUS tombol & sel nav (v1.5): efek glass yang sama
     *  dengan glassBg, tetapi sudut membulat penuh — pada view persegi
     *  hasilnya lingkaran, pada tombol lebar hasilnya pil. Panel, kartu,
     *  input, dan elemen bukan tombol tetap memakai glassBg/box bersudut
     *  siku persis seperti v1.4 — helper ini tidak dipakai untuk mereka. */
    private GradientDrawable pillGlass(int fill, int stroke) {
        GradientDrawable g = glassBg(fill, stroke);
        g.setCornerRadius(dp(100));
        return g;
    }

    private static int lighten(int color, float frac) {
        int a = Color.alpha(color);
        int r = Color.red(color), g = Color.green(color), b = Color.blue(color);
        r += (int) ((255 - r) * frac);
        g += (int) ((255 - g) * frac);
        b += (int) ((255 - b) * frac);
        return Color.argb(a, r, g, b);
    }

    private TextView label(String s, float sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(theme.text);
        t.setTypeface(bold ? theme.fontDisplay : theme.fontBody);
        return t;
    }

    private TextView body(String s) {
        TextView t = label(s, 14, false);
        t.setLineSpacing(0, 1.25f);
        return t;
    }

    private TextView small(String s) {
        TextView t = label(s, 12, false);
        t.setTextColor(theme.muted);
        t.setLineSpacing(0, 1.25f);
        return t;
    }

    private TextView explain(String s) {
        TextView t = body(s);
        t.setTextColor(theme.muted);
        return t;
    }

    private TextView mono(String s, float sp) {
        TextView t = label(s, sp, false);
        t.setTypeface(Typeface.MONOSPACE);
        return t;
    }

    private LinearLayout panel() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setBackground(glassBg(theme.glassFill, theme.glassStroke));
        p.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, dp(6));
        p.setLayoutParams(lp);
        return p;
    }

    private Button btn(String s, boolean accent) {
        SpinButton b = new SpinButton(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTypeface(theme.fontDisplay);
        if (accent) {
            b.setBackground(pillGlass(theme.accent, theme.accent));
            b.setTextColor(theme.accentText);
        } else {
            b.setBackground(pillGlass(theme.panelAlt, theme.border));
            b.setTextColor(theme.text);
        }
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), dp(8), dp(4));
        b.setLayoutParams(lp);
        return b;
    }

    private Button btnFull(String s, boolean accent) {
        Button b = btn(s, accent);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        b.setLayoutParams(lp);
        return b;
    }

    private EditText input(String hint, boolean multi) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(14);
        e.setTextColor(theme.text);
        e.setHintTextColor(theme.muted);
        e.setBackground(box(theme.panel, theme.border));
        e.setPadding(dp(10), dp(8), dp(10), dp(8));
        if (multi) {
            e.setSingleLine(false);
            e.setGravity(Gravity.TOP | Gravity.START);
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        e.setLayoutParams(lp);
        return e;
    }

    private ScrollView scrollOf(LinearLayout inner) {
        ScrollView sv = new ScrollView(this);
        sv.addView(inner, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    private LinearLayout page() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(14), dp(12), dp(14), dp(20));
        return p;
    }

    /** Bungkus halaman dengan latar wallpaper blur (dihitung sekali, di-cache) + lapisan penutup. */
    private View screenRoot(LinearLayout inner) {
        FrameLayout root = new FrameLayout(this);
        // Pengaman: kegagalan decode/blur wallpaper (termasuk Error seperti
        // OutOfMemoryError) TIDAK boleh mengosongkan layar — jatuh ke latar
        // polos, dan ScrollView konten selalu dipasang apa pun yang terjadi.
        Bitmap bgWall = null;
        try {
            Bitmap wall = safeDecode(theme.wallpaper, 900);
            if (wall != null) bgWall = blur(wall, theme.wallpaper);
        } catch (Throwable t) {
            bgWall = null;
        }
        if (bgWall != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(bgWall);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            root.addView(iv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            View overlay = new View(this);
            overlay.setBackgroundColor(theme.wallOverlay);
            root.addView(overlay, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            root.setBackgroundColor(theme.bg);
        }
        root.addView(scrollOf(inner), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return root;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ---------- Gambar ----------

    /** Masukkan ke cache gambar dengan batas jumlah entri — cache statis
     *  yang tak pernah dibersihkan menekan memori di HP RAM kecil. */
    private static void cachePut(String key, Bitmap b) {
        if (IMG_CACHE.size() >= 32) IMG_CACHE.clear();
        IMG_CACHE.put(key, b);
    }

    private Bitmap decodeAsset(String name, int targetW) {
        String key = name + "@" + targetW;
        Bitmap cached = IMG_CACHE.get(key);
        if (cached != null) return cached;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            // try-with-resources: stream pasti tertutup juga saat decode
            // melempar pengecualian (dulu is/is2 hanya ditutup di jalur sukses).
            try (InputStream is = getAssets().open(name)) {
                BitmapFactory.decodeStream(is, null, bounds);
            }
            int sample = 1;
            while (bounds.outWidth / sample > targetW * 2 && sample < 32) sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            Bitmap b;
            try (InputStream is2 = getAssets().open(name)) {
                b = BitmapFactory.decodeStream(is2, null, o);
            }
            if (b != null) cachePut(key, b);
            return b;
        } catch (Exception e) {
            return null;
        }
    }

    /** Decode aset dengan pengaman penuh: kegagalan apa pun (Exception maupun
     *  Error) menghasilkan null, sehingga pemanggil cukup melewatkan gambar
     *  dan sisa layar tetap dibangun. */
    private Bitmap safeDecode(String name, int targetW) {
        try {
            return decodeAsset(name, targetW);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Blur sederhana: kecilkan ekstrem lalu besarkan kembali dua kali. Hasil di-cache. */
    private Bitmap blur(Bitmap src, String keyName) {
        if (src == null) return null;
        // Kunci cache dari NAMA aset, bukan identityHashCode bitmap sumber —
        // tabrakan hash teoretis bisa menampilkan blur milik gambar lain.
        String key = "blur@" + keyName + "@" + src.getWidth() + "x" + src.getHeight();
        Bitmap cached = IMG_CACHE.get(key);
        if (cached != null) return cached;
        Bitmap cur = src;
        for (int i = 0; i < 2; i++) {
            int w = Math.max(1, cur.getWidth() / 18);
            int h = Math.max(1, cur.getHeight() / 18);
            Bitmap small = Bitmap.createScaledBitmap(cur, w, h, true);
            cur = Bitmap.createScaledBitmap(small, src.getWidth(), src.getHeight(), true);
        }
        cachePut(key, cur);
        return cur;
    }

    /** Banner pembuka sebuah fitur, dari set banner tema aktif. */
    private String bannerFor(String featureKey) {
        int idx = 0;
        for (int i = 0; i < FEATURES.length; i++) {
            if (FEATURES[i].equals(featureKey)) { idx = i; break; }
        }
        return theme.banners[idx % theme.banners.length];
    }

    /** Kepala banner di awal layar fitur: gambar + kilau lensa diagonal halus. */
    private View bannerHeader(String featureKey, boolean big) {
        final String asset = bannerFor(featureKey);
        FrameLayout wrap = new FrameLayout(this);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(big ? 190 : 118));
        wlp.setMargins(0, 0, 0, dp(6));
        wrap.setLayoutParams(wlp);
        wrap.setBackground(box(theme.panel, theme.border));
        ImageView iv = new ImageView(this);
        Bitmap b = safeDecode(asset, 1200);
        if (b != null) iv.setImageBitmap(b);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        wrap.addView(iv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // Efek Lensa ala iOS: sorotan gloss diagonal lembut di bagian atas banner.
        View gloss = new View(this);
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0x42FFFFFF, 0x14FFFFFF, 0x00FFFFFF});
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setCornerRadius(0);
        gloss.setBackground(gd);
        gloss.setClickable(false);
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0);
        glp.height = (int) (wlp.height * 0.55f);
        glp.gravity = Gravity.TOP;
        wrap.addView(gloss, glp);
        wrap.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showImageDialog(asset);
            }
        });
        return wrap;
    }

    private void showImageDialog(String assetName) {
        Bitmap b = safeDecode(assetName, 1400);
        if (b == null) {
            toast("Gambar tidak ditemukan.");
            return;
        }
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(b);
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        new AlertDialog.Builder(this)
                .setView(iv)
                .setPositiveButton("Tutup", null)
                .show();
    }

    // ---------- Footer (selalu di bawah setiap fitur) ----------

    private View footer() {
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.VERTICAL);
        f.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.setMargins(0, dp(18), 0, 0);
        f.setLayoutParams(flp);

        View line = new View(this);
        line.setBackgroundColor(theme.border);
        f.addView(line, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        TextView cr = new TextView(this);
        cr.setText("© Copyright Reserved");
        cr.setTextSize(12);
        cr.setTextColor(theme.muted);
        cr.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, dp(10), 0, 0);
        cr.setLayoutParams(clp);
        f.addView(cr);

        TextView nm = new TextView(this);
        nm.setText("Zenn");
        nm.setTextSize(16);
        nm.setTextColor(theme.text);
        nm.setTypeface(theme.fontDisplay);
        nm.setGravity(Gravity.CENTER);
        f.addView(nm);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, dp(8), 0, dp(2));
        row.setLayoutParams(rlp);
        // Instagram KIRI, WhatsApp TENGAH, TikTok KANAN.
        row.addView(socialIcon(R.drawable.ic_instagram,
                "https://www.instagram.com/ryyn_rfrdhn"));
        row.addView(socialIcon(R.drawable.ic_whatsapp,
                "https://wa.me/6289527502018?text=Halo%20Kak%20!%20Saya%20ingin%20bertanya%20soal%20NEXUS"));
        // TikTok: glyph resmi yang sama, warna hitam resmi untuk latar
        // terang (V2) dan varian putih resmi untuk latar gelap (V1).
        row.addView(socialIcon("v2".equals(themeId)
                        ? R.drawable.ic_tiktok : R.drawable.ic_tiktok_light,
                "https://www.tiktok.com/@ryyn_rfrdhn"));
        f.addView(row);
        return f;
    }

    private View socialIcon(int resId, final String url) {
        final ImageView iv = new ImageView(this);
        iv.setImageDrawable(getDrawable(resId));
        // Tombol ikon sosial: chip kaca berbentuk lingkaran (v1.5).
        iv.setBackground(pillGlass(theme.panelAlt, theme.border));
        iv.setPadding(dp(7), dp(7), dp(7), dp(7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(42), dp(42));
        lp.setMargins(dp(6), 0, dp(6), 0);
        iv.setLayoutParams(lp);
        iv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                spinThen(v, new Runnable() {
                    @Override
                    public void run() {
                        openLink(url);
                    }
                });
            }
        });
        return iv;
    }

    private void openLink(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            toast("Tidak ada aplikasi untuk membuka tautan ini.");
        }
    }

    // ---------- Layar: Home ----------

    private View buildHome() {
        LinearLayout p = page();
        p.addView(bannerHeader("home", true));
        p.addView(small("Banner utama tema " + theme.name + " — ketuk untuk memperbesar."));

        LinearLayout intro = panel();
        intro.addView(label("Selamat Datang di NEXUS", 17, true));
        intro.addView(explain("Proxy pencegat untuk belajar keamanan web — versi Android dari cara kerja Burp Suite. "
                + "Tahan, baca, ubah, dan kirim ulang request dari HP-mu sendiri."));
        p.addView(intro);

        LinearLayout statusPanel = panel();
        statusPanel.addView(label("Status Proxy", 15, true));
        homeStatus = body(statusText());
        statusPanel.addView(homeStatus);
        p.addView(statusPanel);

        Button toggle = btnFull(Store.proxyRunning ? "BERHENTIKAN PROXY" : "MULAI PROXY", true);
        homeToggle = toggle;
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleProxy();
            }
        });
        p.addView(toggle);

        LinearLayout shortPanel = panel();
        shortPanel.addView(label("Jalan Pintas Fitur", 15, true));
        shortPanel.addView(explain("Enam fitur NEXUS juga selalu tersedia di bar bawah. Ganti tema tampilan sekarang ada di Pengaturan (ikon gir di kiri atas)."));
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 3; c++) {
                int i = r * 3 + c;
                final String key = FEATURES[i];
                SpinButton b = new SpinButton(this);
                b.setText(FEATURE_LABELS[i]);
                b.setTextSize(11);
                b.setAllCaps(false);
                b.setTypeface(theme.fontDisplay);
                b.setTextColor(theme.text);
                b.setMinWidth(0);
                b.setMinimumWidth(0);
                b.setPadding(dp(2), dp(8), dp(2), dp(8));
                b.setCompoundDrawablesWithIntrinsicBounds(null,
                        tintedIcon(FEATURE_ICONS[i], theme.text), null, null);
                b.setCompoundDrawablePadding(dp(3));
                b.setBackground(pillGlass(theme.panelAlt, theme.border));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(66), 1f);
                blp.setMargins(dp(3), dp(4), dp(3), dp(4));
                b.setLayoutParams(blp);
                b.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showScreen(key, -1);
                    }
                });
                row.addView(b);
            }
            shortPanel.addView(row);
        }
        p.addView(shortPanel);

        p.addView(footer());
        return screenRoot(p);
    }

    private void setTheme(String id) {
        themeId = id;
        prefs.edit().putString("theme", id).apply();
        theme = makeTheme(id);
        IMG_CACHE.clear();
        buildUi();
        showScreen("pengaturan", -1);
        toast("Tema diganti ke " + theme.name + ".");
    }

    private void toggleProxy() {
        if (Store.proxyRunning) {
            stopService(new Intent(this, ProxyService.class));
            Store.proxyRunning = false;
            toast("Proxy dihentikan.");
        } else {
            Store.port = prefs.getInt("port", 8080);
            Store.lastError = "";
            Intent i = new Intent(this, ProxyService.class);
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(i);
            } else {
                startService(i);
            }
            toast("Menjalankan proxy di 127.0.0.1:" + Store.port + " ...");
        }
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                showScreen("home", -1);
            }
        }, 700);
    }

    // ---------- Layar: Proxy ----------

    private View buildProxy() {
        LinearLayout p = page();
        p.addView(bannerHeader("proxy", false));
        p.addView(label("Pengaturan Proxy", 20, true));
        p.addView(explain("Di sini kamu mengatur pintu masuk proxy: port tempat NEXUS mendengarkan, "
                + "dan saklar Intercept — fitur penahan request agar bisa kamu baca dan ubah dulu sebelum diteruskan."));

        LinearLayout portPanel = panel();
        portPanel.addView(label("Port Proxy", 15, true));
        portPanel.addView(explain("Nomor pintu di alamat 127.0.0.1. Bawaan 8080. Bila bentrok dengan aplikasi lain, ganti misalnya ke 8888. "
                + "Port baru langsung dipakai walau proxy sedang berjalan."));
        final EditText portInput = input("Port, contoh 8080", false);
        portInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        portInput.setText(String.valueOf(Store.port));
        portPanel.addView(portInput);
        Button save = btn("SIMPAN PORT", true);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String s = portInput.getText().toString().trim();
                int val;
                try {
                    val = Integer.parseInt(s);
                } catch (Exception e) {
                    toast("Port harus berupa angka.");
                    return;
                }
                if (val < 1 || val > 65535) {
                    toast("Port harus antara 1 dan 65535.");
                    return;
                }
                prefs.edit().putInt("port", val).apply();
                Store.port = val;
                toast("Port disimpan: " + val + ".");
                if (Store.proxyRunning) {
                    stopService(new Intent(MainActivity.this, ProxyService.class));
                    Store.proxyRunning = false;
                    handler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            Intent i = new Intent(MainActivity.this, ProxyService.class);
                            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
                            else startService(i);
                            toast("Proxy dijalankan ulang di port " + Store.port + ".");
                        }
                    }, 400);
                }
            }
        });
        portPanel.addView(save);
        p.addView(portPanel);

        LinearLayout intPanel = panel();
        intPanel.addView(label("Intercept (Penahan Request)", 15, true));
        intPanel.addView(explain("Saat NYALA, setiap request HTTP berhenti dulu di layar Intercept. "
                + "Kamu bisa membacanya, mengubahnya, lalu memilih Teruskan atau Buang. "
                + "Saat MATI, semua request langsung diteruskan tanpa ditahan."));
        LinearLayout srow = new LinearLayout(this);
        srow.setOrientation(LinearLayout.HORIZONTAL);
        srow.setGravity(Gravity.CENTER_VERTICAL);
        final Switch sw = new Switch(this);
        sw.setChecked(Store.interceptOn);
        sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                Store.interceptOn = checked;
                prefs.edit().putBoolean("intercept", checked).apply();
                toast("Intercept " + (checked ? "NYALA — request berikutnya akan ditahan." : "MATI."));
            }
        });
        srow.addView(sw);
        TextView swLabel = body(Store.interceptOn ? "  Intercept NYALA" : "  Intercept MATI");
        srow.addView(swLabel);
        intPanel.addView(srow);
        p.addView(intPanel);

        LinearLayout statusPanel = panel();
        statusPanel.addView(label("Status", 15, true));
        statusPanel.addView(body(statusText()));
        p.addView(statusPanel);

        LinearLayout guidePanel = panel();
        guidePanel.addView(label("Cara Mengarahkan Browser ke Proxy", 15, true));
        guidePanel.addView(body(
                "1. Di Home, tekan MULAI PROXY sampai status BERJALAN.\n"
                + "2. Buka Pengaturan HP > Wi-Fi, tahan nama Wi-Fi yang tersambung, pilih Ubah jaringan > Opsi lanjutan.\n"
                + "3. Ubah Proxy menjadi Manual. Isi Nama host proxy: 127.0.0.1 dan Port proxy: "
                + Store.port + ", lalu simpan.\n"
                + "4. Buka browser dan kunjungi situs berawalan http:// — request-nya lewat NEXUS dan tercatat di Riwayat.\n"
                + "5. Selesai berlatih: kembalikan Proxy Wi-Fi ke \"Tidak ada\", lalu berhentikan proxy di Home.\n\n"
                + "Catatan: sebagian aplikasi tidak mengikuti proxy Wi-Fi, tetapi browser umumnya mengikuti. "
                + "Situs https:// tetap lewat sebagai tunnel terenkripsi (penjelasan lengkap di Panduan — ikon buku di kiri atas)."));
        p.addView(guidePanel);
        p.addView(footer());
        return screenRoot(p);
    }

    // ---------- Layar: Pengaturan ----------

    private View buildPengaturan() {
        LinearLayout p = page();
        p.addView(label("Pengaturan", 20, true));
        p.addView(explain("Pengaturan aplikasi NEXUS. Di sinilah tempat mengganti Versi tema tampilan — "
                + "pilihanmu tersimpan dan berlaku di semua layar."));

        LinearLayout themePanel = panel();
        themePanel.addView(label("Versi Tema Tampilan", 15, true));
        themePanel.addView(explain("Dua versi, dua rasa. V1 Monokrom: tinta hitam-putih dengan huruf serif tegas (Cinzel). "
                + "V2 Pink: pastel merah muda dengan huruf bulat lembut (National Park). Masing-masing versi punya banner, wallpaper, dan hurufnya sendiri."));
        Button b1 = btnFull("V1 MONOKROM" + ("v1".equals(themeId) ? "  — AKTIF" : ""), "v1".equals(themeId));
        b1.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { setTheme("v1"); }
        });
        Button b2 = btnFull("V2 PINK" + ("v2".equals(themeId) ? "  — AKTIF" : ""), "v2".equals(themeId));
        b2.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { setTheme("v2"); }
        });
        themePanel.addView(b1);
        themePanel.addView(b2);
        p.addView(themePanel);

        LinearLayout aboutPanel = panel();
        aboutPanel.addView(label("Tentang NEXUS", 15, true));
        aboutPanel.addView(body("NEXUS versi 1.6 — proxy pencegat ala Burp Suite untuk Android, "
                + "dibangun oleh Zenn untuk belajar keamanan web secara aman dan legal.\n"
                + "Ikon aplikasinya memakai logo resmi pilihan Zenn: huruf N perak bermahkota."));
        p.addView(aboutPanel);

        p.addView(footer());
        return screenRoot(p);
    }

    // ---------- Layar: Intercept ----------

    private View buildIntercept() {
        LinearLayout p = page();
        p.addView(bannerHeader("intercept", false));
        p.addView(label("Intercept — Request Tertahan", 20, true));
        p.addView(explain("Request yang berhenti di sini sedang menunggu keputusanmu — seperti petugas gerbang yang menahan mobil. "
                + "Buka isinya, ubah bila perlu, lalu Teruskan (Forward) agar lanjut ke server, atau Buang (Drop) agar berhenti di sini. "
                + "Request otomatis ditutup bila ditahan lebih dari 180 detik. Nyalakan Intercept di layar Proxy."));
        if (Store.pending.isEmpty()) {
            LinearLayout ep = panel();
            ep.addView(body("Belum ada request yang tertahan."));
            ep.addView(small("Pastikan proxy berjalan, Intercept NYALA, dan browser sudah diarahkan ke proxy — lalu buka sebuah situs http://."));
            p.addView(ep);
        }
        for (final Store.Pending pd : Store.pending) {
            LinearLayout row = panel();
            row.addView(label(pd.method + "  " + pd.url, 14, true));
            row.addView(small("Ditahan pukul " + timeStr(pd.time) + " — menunggu keputusanmu."));
            Button open = btn("LIHAT & EDIT", true);
            open.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showScreen("editor", pd.id);
                }
            });
            row.addView(open);
            p.addView(row);
        }
        p.addView(footer());
        return screenRoot(p);
    }

    private View buildEditor(final long pendingId) {
        final Store.Pending pd = Store.findPending(pendingId);
        LinearLayout p = page();
        p.addView(label("Edit Request Tertahan", 20, true));
        if (pd == null) {
            p.addView(body("Request ini sudah tidak tertahan (mungkin sudah diteruskan, dibuang, atau kedaluwarsa)."));
            Button back0 = btn("KEMBALI KE INTERCEPT", true);
            back0.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) { showScreen("intercept", -1); }
            });
            p.addView(back0);
            return screenRoot(p);
        }
        p.addView(explain("Ini isi mentah request-nya. Kamu boleh mengubah apa pun — alamat, header, atau body — "
                + "lalu perubahanmu itulah yang dikirim ke server. Editanmu tersimpan otomatis selama mengetik, "
                + "jadi tidak hilang bila kamu berpindah layar. Hati-hati: request yang rusak bentuknya bisa ditolak server."));
        p.addView(label(pd.method + "  " + pd.url, 13, true));
        final EditText editor = input("", true);
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setTextSize(12);
        editor.setText(pd.editedText != null ? pd.editedText : pd.rawText);
        editor.setMinLines(12);
        // A3: simpan editan ke Pending setiap teks berubah — tidak lagi
        // bergantung pada tombol Teruskan/Kembali.
        editor.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override
            public void afterTextChanged(Editable s) {
                pd.editedText = s.toString();
            }
        });
        p.addView(editor);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button fwd = btn("TERUSKAN (FORWARD)", true);
        fwd.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pd.forward(editor.getText().toString());
                toast("Request diteruskan.");
                showScreen("intercept", -1);
            }
        });
        Button drop = btn("BUANG (DROP)", false);
        drop.setTextColor(theme.danger);
        drop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pd.drop();
                toast("Request dibuang.");
                showScreen("intercept", -1);
            }
        });
        Button back = btn("KEMBALI", false);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { showScreen("intercept", -1); }
        });
        row.addView(fwd);
        row.addView(drop);
        row.addView(back);
        p.addView(row);
        p.addView(small("TERUSKAN mengirim request (versi editanmu bila diubah). BUANG menutup koneksi tanpa mengirim apa pun — browser akan menampilkan kesalahan."));
        return screenRoot(p);
    }

    // ---------- Layar: Riwayat ----------

    private View buildRiwayat() {
        LinearLayout p = page();
        p.addView(bannerHeader("riwayat", false));
        p.addView(label("Riwayat Request", 20, true));
        p.addView(explain("Semua request yang pernah lewat proxy tercatat di sini (maksimal 200, hanya di memori — hilang bila aplikasi ditutup). "
                + "Ketuk satu baris untuk melihat isi lengkap request dan responsnya, atau kirim ke Repeater untuk dicoba ulang."));
        Button clear = btn("BERSIHKAN RIWAYAT", false);
        clear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Store.history.clear();
                toast("Riwayat dibersihkan.");
                showScreen("riwayat", -1);
            }
        });
        p.addView(clear);
        if (Store.history.isEmpty()) {
            LinearLayout ep = panel();
            ep.addView(body("Riwayat masih kosong."));
            ep.addView(small("Jalankan proxy, arahkan browser ke proxy, lalu buka sebuah situs — request-nya akan muncul di sini."));
            p.addView(ep);
        }
        for (final Store.Entry e : Store.historySnapshot()) {
            LinearLayout row = panel();
            String status = e.status == 0 ? "—" : String.valueOf(e.status);
            row.addView(label(e.method + "  " + status + "  " + e.url, 13, true));
            row.addView(small(timeStr(e.time) + "  •  request " + e.reqBytes + " B  •  respons " + e.respBytes + " B"
                    + (e.note.isEmpty() ? "" : "  •  " + e.note)));
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) { showScreen("detail", e.id); }
            });
            p.addView(row);
        }
        p.addView(footer());
        return screenRoot(p);
    }

    private View buildDetail(final long entryId) {
        final Store.Entry e = Store.findEntry(entryId);
        LinearLayout p = page();
        p.addView(label("Detail Request", 20, true));
        if (e == null) {
            p.addView(body("Entri ini sudah tidak ada di riwayat."));
            return screenRoot(p);
        }
        p.addView(label(e.method + "  " + e.url, 14, true));
        p.addView(small("Status: " + (e.status == 0 ? "—" : e.status)
                + "  •  " + timeStr(e.time)
                + "  •  request " + e.reqBytes + " B  •  respons " + e.respBytes + " B"));
        if (!e.note.isEmpty()) p.addView(small("Catatan: " + e.note));
        Button toRep = btn("KIRIM KE REPEATER", true);
        toRep.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                repeaterText = e.reqText.replace("\r\n", "\n");
                toast("Request disalin ke Repeater.");
                showScreen("repeater", -1);
            }
        });
        p.addView(toRep);
        p.addView(label("Request (yang dikirim klien)", 15, true));
        TextView rq = mono(e.reqText.isEmpty() ? "(kosong)" : e.reqText, 11);
        rq.setBackground(box(theme.panel, theme.border));
        rq.setPadding(dp(10), dp(10), dp(10), dp(10));
        p.addView(rq);
        p.addView(label("Respons (yang dijawab server)", 15, true));
        TextView rs = mono(e.respText.isEmpty() ? "(tidak ada respons tercatat)" : e.respText, 11);
        rs.setBackground(box(theme.panel, theme.border));
        rs.setPadding(dp(10), dp(10), dp(10), dp(10));
        p.addView(rs);
        Button back = btn("KEMBALI KE RIWAYAT", false);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) { showScreen("riwayat", -1); }
        });
        p.addView(back);
        return screenRoot(p);
    }

    // ---------- Layar: Repeater ----------

    private View buildRepeater() {
        LinearLayout p = page();
        p.addView(bannerHeader("repeater", false));
        p.addView(label("Repeater — Kirim Ulang Request", 20, true));
        p.addView(explain("Repeater adalah tempat mencoba request yang sama berulang kali sambil mengubah isinya — "
                + "alat utama untuk menguji manual: ganti satu angka atau kata, kirim, lihat perbedaan jawaban server. "
                + "Tulis URL lengkap (http:// atau https://) di baris pertama. Editanmu tersimpan otomatis selama mengetik."));
        final EditText editor = input("", true);
        editor.setTypeface(Typeface.MONOSPACE);
        editor.setTextSize(12);
        editor.setText(repeaterText);
        editor.setMinLines(8);
        // A3: teks editor tersimpan ke field setiap berubah, bukan hanya saat KIRIM.
        editor.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override
            public void afterTextChanged(Editable s) {
                repeaterText = s.toString();
            }
        });
        p.addView(editor);
        final TextView status = body(repeaterStatus);
        final TextView result = mono(repeaterResult, 11);
        result.setBackground(box(theme.panel, theme.border));
        result.setPadding(dp(10), dp(10), dp(10), dp(10));
        Button send = btn("KIRIM REQUEST", true);
        send.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String raw = editor.getText().toString();
                repeaterText = raw;
                repeaterStatus = "Mengirim...";
                repeaterResult = "";
                status.setText(repeaterStatus);
                result.setText("");
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        String outStatus;
                        String outBody;
                        try {
                            NetUtil.RawResponse rr = sendFromRaw(raw);
                            outStatus = rr.statusLine + "  •  " + rr.millis + " ms  •  " + rr.raw.length + " byte";
                            outBody = new String(rr.raw, NetUtil.LATIN);
                        } catch (final Exception ex) {
                            outStatus = "Gagal mengirim.";
                            outBody = "Sebab: " + ex.getMessage()
                                    + "\n\nPeriksa: URL lengkap dan benar, HP terhubung internet, "
                                    + "dan baris pertama berbentuk: METODE URL HTTP/1.1";
                        }
                        final String fs = outStatus;
                        final String fb = outBody;
                        repeaterStatus = fs;
                        repeaterResult = fb;
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (status.isAttachedToWindow()) {
                                    status.setText(fs);
                                    result.setText(fb);
                                } else if (screen.equals("repeater")) {
                                    // Pengguna sempat pindah layar lalu kembali
                                    // sebelum respons tiba: view yang ditangkap
                                    // thread ini sudah dibuang, jadi bangun
                                    // ulang layar dari field yang tersimpan —
                                    // hasil tidak lagi hilang dari pandangan.
                                    showScreen("repeater", -1);
                                }
                                // Bila pengguna masih di layar lain, hasil
                                // tampil dari field saat ia kembali ke Repeater.
                            }
                        });
                    }
                }).start();
            }
        });
        p.addView(send);
        p.addView(status);
        p.addView(label("Respons Server", 15, true));
        p.addView(result);
        p.addView(footer());
        return screenRoot(p);
    }

    /** Uraikan teks request mentah dari editor lalu kirim lewat socket langsung. */
    private NetUtil.RawResponse sendFromRaw(String raw) throws Exception {
        String norm = raw.replace("\r\n", "\n");
        int sep = norm.indexOf("\n\n");
        if (sep < 0) throw new Exception("Tidak ada baris kosong pemisah header dan body.");
        String headPart = norm.substring(0, sep);
        String bodyPart = norm.substring(sep + 2);
        String headCrlf = headPart.replace("\n", "\r\n") + "\r\n\r\n";
        NetUtil.Headers h = NetUtil.parseHeaders(headCrlf.getBytes(NetUtil.LATIN));
        String[] rl = NetUtil.splitRequestLine(h.firstLine);
        if (rl.length < 2) throw new Exception("Baris pertama harus: METODE URL HTTP/1.1");
        String method = rl[0].toUpperCase();
        NetUtil.Target t = NetUtil.parseTarget(rl[1], h);
        if (t.host == null || t.host.isEmpty()) {
            throw new Exception("Host tujuan tidak ditemukan — tulis URL lengkap atau header Host.");
        }
        byte[] body = bodyPart.getBytes(NetUtil.LATIN);
        byte[] fwd = NetUtil.buildForwardRequest(method, t, h, body);
        return NetUtil.exchange(method, t.host, t.port, t.tls, fwd, 15000, 30000);
    }

    // ---------- Layar: Decoder ----------

    private View buildDecoder() {
        LinearLayout p = page();
        p.addView(bannerHeader("decoder", false));
        p.addView(label("Decoder — Penerjemah Kode Teks", 20, true));
        p.addView(explain("Request sering membawa teks yang dikodekan: URL encoding (tanda %20 dan kawan-kawan) dan Base64. "
                + "Di sini kamu menerjemahkannya dua arah — membaca yang dikodekan, atau mengodekan teksmu sendiri."));
        final EditText in = input("Tulis atau tempel teks di sini...", true);
        in.setText(decoderInput);
        in.setMinLines(4);
        in.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override
            public void afterTextChanged(Editable s) {
                decoderInput = s.toString();
            }
        });
        p.addView(in);
        LinearLayout r1 = new LinearLayout(this);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout r2 = new LinearLayout(this);
        r2.setOrientation(LinearLayout.HORIZONTAL);
        final TextView out = mono(decoderOutput, 12);
        out.setBackground(box(theme.panel, theme.border));
        out.setPadding(dp(10), dp(10), dp(10), dp(10));
        out.setTextIsSelectable(true);

        Button urlEnc = btn("URL Encode", false);
        Button urlDec = btn("URL Decode", false);
        Button b64Enc = btn("Base64 Encode", false);
        Button b64Dec = btn("Base64 Decode", false);
        View.OnClickListener mode = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String s = in.getText().toString();
                decoderInput = s;
                String res;
                try {
                    if (v == urlEnc) {
                        res = URLEncoder.encode(s, "UTF-8").replace("+", "%20");
                    } else if (v == urlDec) {
                        res = URLDecoder.decode(s, "UTF-8");
                    } else if (v == b64Enc) {
                        res = android.util.Base64.encodeToString(
                                s.getBytes("UTF-8"), android.util.Base64.NO_WRAP);
                    } else {
                        byte[] d = android.util.Base64.decode(s.trim(), android.util.Base64.DEFAULT);
                        res = new String(d, "UTF-8");
                    }
                } catch (Exception e) {
                    res = "Gagal: " + e.getMessage();
                }
                decoderOutput = res;
                out.setText(res);
            }
        };
        urlEnc.setOnClickListener(mode);
        urlDec.setOnClickListener(mode);
        b64Enc.setOnClickListener(mode);
        b64Dec.setOnClickListener(mode);
        r1.addView(urlEnc);
        r1.addView(urlDec);
        r2.addView(b64Enc);
        r2.addView(b64Dec);
        p.addView(r1);
        p.addView(r2);
        p.addView(label("Hasil", 15, true));
        p.addView(out);
        Button copy = btn("SALIN HASIL", true);
        copy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String s = out.getText().toString();
                if (s.isEmpty()) {
                    toast("Belum ada hasil untuk disalin.");
                    return;
                }
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("nexus", s));
                    toast("Hasil disalin.");
                }
            }
        });
        p.addView(copy);
        p.addView(footer());
        return screenRoot(p);
    }

    // ---------- Layar: Panduan ----------

    private View buildPanduan() {
        LinearLayout p = page();
        p.addView(label("Panduan Pemula", 20, true));
        p.addView(explain("Kamu membuka Panduan dari ikon buku di kiri atas. Pengaturan — termasuk ganti Versi tema — ada di ikon gir di sebelahnya."));
        LinearLayout g = panel();
        g.addView(body(
                "APA ITU PROXY?\n"
                + "Proxy adalah perantara. Biasanya browser bicara langsung ke server situs. Dengan proxy, browser bicara ke NEXUS dulu, "
                + "baru NEXUS meneruskannya ke server — dan jawaban server pun pulang lewat NEXUS. Karena semua lewat tengah, kamu bisa melihat, "
                + "menahan, dan mengubah pembicaraan itu. Itulah pekerjaan utama Burp Suite, dan itulah yang NEXUS lakukan di HP-mu.\n\n"
                + "CARA KERJA INTERCEPT\n"
                + "Intercept seperti gerbang tol: request berhenti, kamu periksa isinya, lalu kamu putuskan — teruskan apa adanya, teruskan setelah diubah, "
                + "atau buang. Mengubah request sebelum sampai ke server adalah cara klasik menguji: apakah server percaya begitu saja pada data yang dikirim klien?\n\n"
                + "RIWAYAT & REPEATER\n"
                + "Riwayat adalah buku catatan semua yang lewat. Repeater adalah meja percobaan: ambil satu request dari Riwayat, ubah satu hal kecil, "
                + "kirim ulang, bandingkan jawabannya. Menguji dengan perubahan kecil yang terkendali — bukan menebak secara acak — adalah kebiasaan pentester yang baik.\n\n"
                + "CATATAN JUJUR SOAL HTTPS\n"
                + "Situs https:// mengenkripsi isinya. Di versi ini, NEXUS meneruskan HTTPS sebagai tunnel (terowongan) tertutup: nama host tujuan terlihat dan tercatat di Riwayat, "
                + "tetapi isinya TIDAK bisa dibaca atau diubah — seperti amplop tersegel yang hanya alamatnya terbaca. Burp Suite bisa membuka amplop itu karena ia memasang sertifikat CA khusus "
                + "di perangkat dan berpura-pura menjadi server bagi browser. Fitur dekripsi HTTPS seperti itu adalah fitur lanjutan dan TIDAK ada di NEXUS saat ini. Untuk berlatih membaca dan mengubah request, "
                + "pakailah situs http:// dan lab latihanmu sendiri.\n\n"
                + "ATURAN MAIN (ETIKA)\n"
                + "Alat ini untuk belajar pada target yang memang disediakan untuk itu: lab latihanmu sendiri, situs milikmu, atau program resmi yang memberi izin tertulis. "
                + "Mencegat dan mengubah lalu lintas milik orang lain tanpa izin adalah perbuatan melanggar hukum, di mana pun alatnya dibuat. "
                + "Pentester yang baik selalu bisa menunjukkan izinnya sebelum menunjukkan hasilnya.\n\n"
                + "TENTANG NEXUS v1.6\n"
                + "NEXUS dibangun oleh Zenn. Fungsi intinya meniru cara kerja Burp Suite — Proxy, Intercept, Riwayat, Repeater, Decoder — "
                + "dalam bentuk aplikasi Android asli yang ringan dan berbahasa sederhana. Versi 1.1 menambahkan tombol beneran berikon SVG yang berputar saat dipencet, "
                + "panel Liquid Glass ringan, kilau lensa pada banner, huruf khas tiap tema, dan perbaikan kestabilan proxy dari hasil audit versi 1.0. "
                + "Versi 1.2 memperbaiki bug tampilan awal pada 1.1 (layar yang hanya menampilkan bar atas) dan memasang logo resmi bermahkota sebagai ikon aplikasi. "
                + "Versi 1.3 adalah rilis pembersihan: seluruh temuan audit kode dibereskan — tanpa fitur baru dan tanpa perubahan tampilan. "
                + "Versi 1.4 membangun ulang kerangka tampilan awal dengan header berketinggian tetap, setelah terbukti perbaikan di 1.2 tidak menyentuh akar masalah layar kosong itu. "
                + "Versi 1.5 membuat semua tombol dan sel nav bawah membulat dengan efek kaca — panel dan kartu sengaja dibiarkan persis seperti semula — "
                + "dan mengganti logo Instagram, WhatsApp, serta TikTok di footer dengan glyph resmi dari Simple Icons. "
                + "Versi 1.6 memperbaiki crash saat aplikasi dibuka pada 1.5: glyph WhatsApp resmi itu memakai flag busur yang tidak bisa dibaca parser vektor Android, "
                + "jadi ketiga logo footer sekarang dirender sebagai gambar PNG dari path resmi yang sama persis — bentuknya tetap glyph resmi, hanya wadahnya yang diganti."));
        p.addView(g);
        p.addView(footer());
        return screenRoot(p);
    }

    private String timeStr(long millis) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US);
        return f.format(new java.util.Date(millis));
    }
}
