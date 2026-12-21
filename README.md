# Prism — Android Download Manager

An Android port of **Prism Download Manager** (`dev.prism.manager`) built with **Kotlin + Jetpack Compose**, a **Rust JNI core** (`libprism_android.so`), embedded **Python `yt-dlp`** (via Chaquopy), and **FFmpeg** (`ffmpeg-kit-16kb`).

Based on the upstream desktop engine [FortoGraphy/prism-download-manager](https://github.com/FortoGraphy/prism-download-manager) (MIT License).

---

## Features

- **Multi-Connection Download Engine**: Segmented HTTP(S), FTP(S), HLS, and DASH downloads powered by Rust (`prism-engine` / `prism-core`) supporting up to 32 concurrent connections, per-connection progress breakdown, live speed chart, and `ForegroundService` background execution.
- **Video & Playlist Downloader**: Powered by embedded `yt-dlp` (Chaquopy Python 3.12, no external Deno binary needed):
  - Fetches single video formats, audio-only streams, thumbnails, and full playlists.
  - Inline collapsible **Probe** dropdown inside playlist items with quality selectors, subtitle language track chips, embed/save subtitle toggles, and standalone thumbnail & subtitle download actions.
  - Android **Share Sheet** & clipboard auto-detection: sharing a video link to Prism jumps directly to the Video tab and starts fetching automatically.
- **BitTorrent & Magnet Links**: Integrated torrent engine (`prism-torrent`) for `.torrent` files and `magnet:` URIs.
- **Prism Send (LAN Transfer)**: Peer-to-peer local network transfer (`prism-send`).
- **Built-in Tools**: Browser Sniffer, Hugging Face Downloader, Site Grabber, Media Tools (backed by `FFmpegKit`), Batch Downloads, and Queue Management.
- **System TLS Trust**: Uses `rustls-platform-verifier` so HTTPS connections verify against Android's system certificate store.

---

## Architecture

```text
Kotlin / Jetpack Compose UI (android/app)
        │  JNI (PrismBridge.kt)
        ▼
crates/prism-android (libprism_android.so, cdylib)
   ├── crates/prism-core     (Job orchestration, queues, persistence)
   ├── crates/prism-engine   (Multi-segment HTTP/FTP/HLS/DASH transfers)
   ├── crates/prism-video    (yt-dlp & FFmpeg Android integration)
   ├── crates/prism-torrent  (BitTorrent / magnet support)
   └── crates/prism-send     (LAN file transfer v2)
```

### Android Stack (`android/`)

| Component | Details |
| :--- | :--- |
| Application ID | `dev.prism.manager` |
| SDK Levels | `minSdk 26` · `compileSdk 37` · `targetSdk 37` |
| ABI | `arm64-v8a` (`libprism_android.so` prebuilt in `jniLibs/`) |
| Build Toolchain | AGP `9.5.1` · Kotlin `2.4.21` · Compose BOM `2026.09.00` |
| Embedded Python | Chaquopy `17.2.0` (Python 3.12 with `yt-dlp` & `certifi`) |
| Media Processing | `ffmpeg-kit-16kb:6.1.1` |

---

## Project Layout

- `android/` — Android Studio / Gradle application (`PrismApplication`, `MainActivity`, `PrismBridge`, `PrismForegroundService`, Compose screens & ViewModel, unit tests).
- `crates/prism-android/` — Rust JNI bindings (`cdylib`) compiled into `libprism_android.so`.
- `crates/prism-core/`, `crates/prism-engine/`, `crates/prism-video/`, `crates/prism-torrent/`, `crates/prism-send/` — Core Rust crates powering downloads, media extraction, torrents, and LAN send.
- `app/`, `extension/`, `packaging/`, `docs/` — Original upstream workspace sources and documentation (`ARCHITECTURE.md`, `BUILD.md`, `THIRD_PARTY.md`).

---

## Building & Testing

### Option 1: Build APK directly (uses prebuilt `libprism_android.so`)

Requirements: JDK + Android SDK (the `arm64-v8a` Rust JNI shared library is already included at `android/app/src/main/jniLibs/arm64-v8a/libprism_android.so`).

```bash
cd android
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

The debug APK will be generated at `android/app/build/outputs/apk/debug/app-debug.apk`.

### Option 2: Rebuild the Rust JNI library from source

Requirements: Rust toolchain with `aarch64-linux-android` target and Android NDK installed.

```bash
cargo build --release -p prism-android --target aarch64-linux-android
cp target/aarch64-linux-android/release/libprism_android.so \
   android/app/src/main/jniLibs/arm64-v8a/libprism_android.so
```

Then run `./gradlew assembleDebug` inside `android/`.

---

## License

Licensed under the [MIT License](LICENSE). See [THIRD_PARTY.md](THIRD_PARTY.md) for third-party notices and attributions.
