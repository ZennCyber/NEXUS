#!/usr/bin/env python3
"""Build NEXUS v1.6 APK — mengikuti jalur native convert.py persis:
javac -> d8 -> aapt2 link (minSdk 24, target 34) -> zipalign -> apksigner.
Package dikunci com.zenn.nexus, label NEXUS, versionName 1.6 / versionCode 7.
Ikon launcher: logo resmi pilihan Zenn (huruf N perak bermahkota, tanpa
tulisan NEXUS), dari master ~/workspace/nexus/logo-crown-n.png.

Tujuan APK: bawaan ke path rilis di bawah; bisa diarahkan ke tempat lain
lewat argumen pertama atau env NEXUS_OUT (mis. untuk build uji di /tmp)
agar APK rilis tidak tertimpa tanpa sengaja.
"""
import os, shutil, subprocess, sys, tempfile, zipfile

BASE = os.path.dirname(os.path.abspath(__file__))
AB = os.path.expanduser("~/workspace/apk-builder")
TOOLS = os.path.join(AB, "tools")
JAVA_HOME = os.path.join(TOOLS, "jdk")
BT = os.path.join(TOOLS, "sdk", "build-tools", "34.0.0")
ANDROID_JAR = os.path.join(TOOLS, "sdk", "platforms", "android-34", "android.jar")
KEYSTORE = os.path.join(AB, "debug.keystore")
APP = os.path.join(BASE, "app")
VERSION_CODE = 7
VERSION_NAME = "1.6"
OUT = (os.environ.get("NEXUS_OUT")
       or (sys.argv[1] if len(sys.argv) > 1 else None)
       or os.path.expanduser("~/workspace/your_files/nexus/nexus-v1.6.apk"))
ICON_MASTER = os.path.join(BASE, "logo-crown-n.png")
PACKAGE = "com.zenn.nexus"
LABEL = "NEXUS"

ENV = dict(os.environ, JAVA_HOME=JAVA_HOME,
           PATH=JAVA_HOME + "/bin:" + os.environ.get("PATH", ""))

def run(cmd, **kw):
    r = subprocess.run(cmd, capture_output=True, text=True, env=ENV, **kw)
    if r.returncode != 0:
        raise RuntimeError("CMD FAILED: %s\n%s\n%s" % (" ".join(cmd), r.stdout[-3000:], r.stderr[-3000:]))
    return r

def render_logo_icon(px):
    """Ikon launcher: logo resmi Zenn — mahkota + huruf N perak di atas
    latar hitam asli logo, sudah dipotong persegi di logo-crown-n.png
    (tulisan NEXUS di bawah logo TIDAK ikut). Di sini tinggal diskalakan."""
    from PIL import Image
    im = Image.open(ICON_MASTER).convert("RGB")
    return im.resize((px, px), Image.LANCZOS)


def build_icon_res(tmp):
    resdir = os.path.join(tmp, "iconres")
    for dens, px in [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96),
                     ("xxhdpi", 144), ("xxxhdpi", 192)]:
        d = os.path.join(resdir, "mipmap-" + dens)
        os.makedirs(d, exist_ok=True)
        render_logo_icon(px).save(os.path.join(d, "ic_app_icon.png"))
    out = os.path.join(tmp, "iconres.zip")
    run([BT + "/aapt2", "compile", "--dir", resdir, "-o", out])
    return out

def main():
    if os.path.exists(OUT):
        print("PERINGATAN: %s sudah ada dan akan ditimpa." % OUT)
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    if not os.path.exists(KEYSTORE):
        run([JAVA_HOME + "/bin/keytool", "-genkeypair", "-v", "-keystore", KEYSTORE,
             "-storepass", "android", "-keypass", "android", "-alias", "androiddebugkey",
             "-keyalg", "RSA", "-keysize", "2048", "-validity", "10000",
             "-dname", "CN=Android Debug,O=Android,C=US"])
    work = tempfile.mkdtemp(prefix="nexus-build-")
    try:
        # 1. Kompilasi resource aplikasi
        res_zip = os.path.join(work, "res.zip")
        run([BT + "/aapt2", "compile", "--dir", os.path.join(APP, "res"), "-o", res_zip])

        # 2. Manifest + ikon (logo mahkota resmi, selalu dibuat)
        manifest = open(os.path.join(APP, "AndroidManifest.xml")).read()
        manifest = manifest.replace("__PACKAGE__", PACKAGE).replace("__LABEL__", LABEL)
        icon_zip = build_icon_res(work)
        manifest = manifest.replace('android:icon="@mipmap/ic_launcher"',
                                      'android:icon="@mipmap/ic_app_icon"')
        mpath = os.path.join(work, "AndroidManifest.xml")
        open(mpath, "w").write(manifest)

        # 3. Pra-link untuk membangkitkan R.java (v1.1 mulai memakai R.drawable)
        gen_dir = os.path.join(work, "gen")
        os.makedirs(gen_dir)
        pre_apk = os.path.join(work, "pre.apk")
        run([BT + "/aapt2", "link", "-o", pre_apk, "-I", ANDROID_JAR,
             "--manifest", mpath, "--min-sdk-version", "24",
             "--target-sdk-version", "34", "--version-code", str(VERSION_CODE),
             "--version-name", VERSION_NAME, "--java", gen_dir, res_zip, icon_zip])

        # 4. Kompilasi Java -> dex (sumber aplikasi + R.java hasil pra-link)
        classes = os.path.join(work, "classes")
        os.makedirs(classes)
        srcs = []
        for root_src in (os.path.join(APP, "src"), gen_dir):
            for dirpath, _d, files in os.walk(root_src):
                for f in files:
                    if f.endswith(".java"):
                        srcs.append(os.path.join(dirpath, f))
        print("sumber java:", len(srcs))
        run([JAVA_HOME + "/bin/javac", "-encoding", "UTF-8", "-cp", ANDROID_JAR,
             "-d", classes] + sorted(srcs))
        dexdir = os.path.join(work, "dexout")
        os.makedirs(dexdir)
        clsfiles = []
        for dirpath, _d, files in os.walk(classes):
            for f in files:
                if f.endswith(".class"):
                    clsfiles.append(os.path.join(dirpath, f))
        run([BT + "/d8", "--output", dexdir] + sorted(clsfiles))
        dex = os.path.join(dexdir, "classes.dex")

        # 5. Link final
        base_apk = os.path.join(work, "base.apk")
        link_cmd = [BT + "/aapt2", "link", "-o", base_apk, "-I", ANDROID_JAR,
                    "--manifest", mpath, "--min-sdk-version", "24",
                    "--target-sdk-version", "34", "--version-code", str(VERSION_CODE),
                    "--version-name", VERSION_NAME, res_zip]
        if icon_zip:
            link_cmd.append(icon_zip)
        run(link_cmd)

        # 6. Kemas dex + assets
        unsigned = os.path.join(work, "unsigned.apk")
        assets_root = os.path.join(APP, "assets")
        with zipfile.ZipFile(base_apk) as zin, \
             zipfile.ZipFile(unsigned, "w", zipfile.ZIP_DEFLATED) as zout:
            for item in zin.infolist():
                zout.writestr(item, zin.read(item.filename))
            zout.write(dex, "classes.dex")
            for dirpath, _d, files in os.walk(assets_root):
                for f in files:
                    full = os.path.join(dirpath, f)
                    rel = os.path.relpath(full, assets_root).replace(os.sep, "/")
                    zout.write(full, "assets/" + rel)

        # 7. Align + tanda tangan
        aligned = os.path.join(work, "aligned.apk")
        run([BT + "/zipalign", "-f", "-p", "4", unsigned, aligned])
        run([BT + "/apksigner", "sign", "--ks", KEYSTORE,
             "--ks-pass", "pass:android", "--key-pass", "pass:android",
             "--out", OUT, aligned])
        print("OK package=%s out=%s size=%d" % (PACKAGE, OUT, os.path.getsize(OUT)))
    finally:
        shutil.rmtree(work, ignore_errors=True)

if __name__ == "__main__":
    main()
