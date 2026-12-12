# NEXUS

**Native Android web-security testing companion — built entirely on a phone.**

NEXUS is a beginner-friendly, Burp-style HTTP proxy toolkit that runs natively on Android (no WebView). It was designed and built by **Zenn** for learning web security testing on his own labs.

## Features

- **Proxy** — local HTTP proxy on `127.0.0.1:8080`
- **Intercept** — hold, edit, forward, or drop requests
- **History** — browse captured traffic (up to 200 entries)
- **Repeater** — resend and tweak requests, with TLS/SNI support
- **Decoder** — URL and Base64 encode/decode
- **Panduan** — built-in beginner guide (Bahasa Indonesia)
- **Two themes** — V1 Monokrom and V2 Pink, switchable in Settings
- Liquid-glass buttons with a smooth 360° spin on press, blurred wallpapers, per-feature banners

## Honest limitations

- HTTPS is CONNECT-tunnel passthrough only — no CA/MITM decryption yet
- Bodies are buffered (32 MB cap), no streaming
- Built for learning on your own labs and authorized targets only

## Build

Pure Java, no Gradle. The build script compiles with `javac`, dexes with `d8`, links resources with `aapt2`, then aligns and signs:

```
python3 build_nexus.py
```

Requires a JDK and Android SDK build-tools. A debug keystore is generated automatically on first build.

## Author

Zenn — Bug Hunter, Pentester, Web Developer.
Instagram / TikTok: [@ryyn_rfrdhn](https://www.instagram.com/ryyn_rfrdhn)

## License

MIT — see [LICENSE](LICENSE).
