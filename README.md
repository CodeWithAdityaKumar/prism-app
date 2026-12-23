# Prism — Android Download Manager

An Android port of **Prism Download Manager** (`dev.prism.manager`) built with **Kotlin + Jetpack Compose**, a **Rust JNI core** (`libprism_android.so`), embedded **Python `yt-dlp`** (via Chaquopy), **Media3 ExoPlayer**, and **FFmpeg** (`ffmpeg-kit-16kb`).

Based on the upstream desktop engine [FortoGraphy/prism-download-manager](https://github.com/FortoGraphy/prism-download-manager) (MIT License).

---

## Features

- **Bento Pastel UI**: Crisp rounded Bento card architecture, floating dark pill bottom navigation dock, light/dark themes, and customizable accent spectrum colors (`PrismTheme.kt`, `PrismComponents.kt`).
- **Multi-Connection Download Engine**: Segmented HTTP(S), FTP(S), HLS, and DASH downloads powered by Rust (`prism-engine` / `prism-core`) supporting up to 32 concurrent connections, per-connection byte & speed breakdown, live speed chart, and `ForegroundService` background execution.
- **Cloud & Mirror Link Extractor** (`CloudLinkResolver`): Domain-agnostic multi-hop resolver supporting rotating shorteners (`?id=` base64/ROT13 payloads), archive pages (`hblinks`), and cloud file hosters (`hubdrive`, `hubcloud`, FSL/FSLv2/R2 CDNs, Pixeldrain), presenting every extracted direct server option for one-tap download or instant streaming.
- **Video, Playlist & Browser Sniffer Downloader**: Powered by embedded `yt-dlp` (Chaquopy Python 3.12, no external Deno binary needed):
  - Fetches single video formats, adaptive video/audio streams, thumbnails, and full playlists.
  - Inline collapsible **Probe** dropdown inside playlist items with quality selectors, subtitle language track chips, embed/save subtitle toggles, and standalone thumbnail & subtitle download actions.
  - Built-in **Browser Sniffer** to detect media URLs while browsing.
  - Android **Share Sheet** & clipboard URL auto-detection: sharing a video link to Prism jumps directly to the Video tab and starts fetching automatically.
- **Built-in Media Player & File Previewer** (`PrismMediaViewer`):
  - **Video Player (Media3 ExoPlayer `1.10.2`)**: Preview completed downloads, in-progress `.prismpart` files, YouTube adaptive `MergingMediaSource` streams (separate video + audio tracks), audio track selection, speed/mute/fit-fill controls, and fullscreen mode.
  - **Chunked Range Streaming (`ChunkedHttpDataSourceFactory`)**: Splits large HTTP(S) media streams into 1 MB `Range` chunks with 3-chunk parallel prefetching and a bounded 24 MB LRU cache to minimize buffering stalls, falling back to `DefaultHttpDataSource` for HLS/DASH or non-range servers.
  - **Chained Tail MKV Seeking (`MkvTailSeekResolver`)**: Parses chained `SeekHead -> Cues` EBML tables at the end of `.mkv` files over HTTP `Range` requests or local storage and builds an `IndexSeekMap` for accurate progress bar scrubbing on cloud/local Matroska streams.
  - **Audio, Image, PDF & Text Viewers**: Audio player with embedded metadata/album art & loop/speed controls, pinch/pan/rotate Image viewer, native `PdfRenderer` PDF reader, and Text/Subtitle/Log previewer.
- **BitTorrent & Magnet Links**: Integrated torrent engine (`prism-torrent`) for `.torrent` files and `magnet:` URIs.
- **Prism Send (LAN Transfer)**: Peer-to-peer local network transfer (`prism-send`).
- **Built-in Tools**: Hugging Face Downloader, Site Grabber, Media Tools (backed by `FFmpegKit`), Batch Downloads, and Queue Management.
- **System TLS Trust**: Uses `rustls-platform-verifier` so HTTPS connections verify against Android's system certificate store.

---

## Architecture

```text
Kotlin / Jetpack Compose UI (android/app)
   ├── Core & Cloud Resolver (PrismBridge.kt, CloudLinkResolver.kt)
   ├── Built-in Media3 Player & Viewers (PrismMediaViewer.kt, ChunkedRangeDataSource.kt, MkvTailSeekResolver.kt)
   │
   ▼  JNI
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
| Version | `1.4.3` (`versionCode 143`) |
| SDK Levels | `minSdk 26` · `compileSdk 37` · `targetSdk 37` |
| ABI | `arm64-v8a` (`libprism_android.so` prebuilt in `jniLibs/`) |
| Build Toolchain | AGP `9.5.1` · Kotlin `2.4.21` · Compose BOM `2026.09.00` |
| Embedded Python | Chaquopy `17.2.0` (Python 3.12 with `yt-dlp` & `certifi`) |
| Media Playback | AndroidX Media3 `1.10.2` (ExoPlayer, HLS, DASH, DataSource) |
| Media Processing | `ffmpeg-kit-16kb:6.1.1` |

---

## Project Layout

- `android/` — Android Studio / Gradle application (`PrismApplication`, `MainActivity`, `PrismBridge`, `CloudLinkResolver`, `PrismForegroundService`, Bento Compose screens & components, built-in `ui/player/` media viewer & range/MKV resolvers, and JVM unit tests in `app/src/test/`).
- `crates/prism-android/` — Rust JNI bindings (`cdylib`) compiled into `libprism_android.so`.
- `crates/prism-core/`, `crates/prism-engine/`, `crates/prism-video/`, `crates/prism-torrent/`, `crates/prism-send/` — Core Rust crates powering downloads, media extraction, torrents, and LAN send.
- `app/`, `extension/`, `packaging/`, `docs/` — Original upstream workspace sources and documentation (`ARCHITECTURE.md`, `BUILD.md`, `THIRD_PARTY.md`).

---

## Building & Testing

### Option 1: Build APK directly (uses prebuilt `libprism_android.so`)

Requirements: JDK 17+ + Android SDK (the `arm64-v8a` Rust JNI shared library is already included at `android/app/src/main/jniLibs/arm64-v8a/libprism_android.so`).

```bash
cd android
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

`testDebugUnitTest` runs unit tests covering formatting, ViewModel state/helpers, `CloudLinkResolver`, `ChunkedRangeDataSource`, `MediaViewerSupport`, and `MkvTailSeekResolver`.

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
