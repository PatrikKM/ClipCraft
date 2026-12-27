> 🇬🇧 **English** | 🇨🇿 [Česká verze](README.md)

# ClipCraft — Android Video & MP3 Editor (FFmpeg)

**ClipCraft** is a clean, fast, 100% offline Android app powered by **FFmpeg** for editing your own phone videos and MP3 audio files. Built with **Material 3** (Light, Dark, and System themes) and an instant in-app **CZ ↔ EN** language switcher.

---

## Download & Install (APK)

Download the latest signed release APK directly from GitHub Releases:

➡️ **[Download latest ClipCraft APK](https://github.com/PatrikKM/ClipCraft/releases/latest)**

1. Download `ClipCraft-v2.3.0.apk` to your Android device.
2. Open the downloaded file and allow installing apps from unknown sources for your browser / file manager if prompted.
3. Launch **ClipCraft** — it runs 100% offline with no accounts or internet access required.

---

## How Cutting Works

- **Tap directly ON THE VIDEO (or waveform preview in MP3 mode):**
  - **1st tap** marks **Cut from**.
  - **2nd tap** marks **Cut to**.
- **Red / Green bar + two dedicated sliders:**
  - **Green** = segments that **stay**.
  - **Red** = segments that will be **cut out**.
  - **Slider 1 (From start)** and **Slider 2 (From end)** let you fine-tune both boundaries with live frame scrubbing (Slider 2 displays both timestamp and offset from the end).
  - Switch between **Cut out marked** and **Keep only marked** to remove a middle section or trim the edges.

### 5 Modes from the Home Screen (plus built-in Guide/README via the `?` icon)
1. **Video Editor (MP4)** – cut out sections, trim, and join videos via `FFmpeg` (`libx264` + `aac`, automatic SAR normalization and letterboxing matching the first clip).
2. **Standalone MP3 Editor (MP3)** – audio waveform view (with streaming sampling for large files), cut out sections, trim, and join any MP3 files via `FFmpeg` (`libmp3lame`).
3. **Video + Audio (MP3)** – video cutting combined with a separate MP3 track, start offset, MP3 trim, volume mixer, and original audio mute support.
4. **Extract MP3 from Video (MP3)** – extract audio from one or more videos (whole or trimmed/cut) and save directly as MP3 in `Download`.
5. **AI Auto-Edit (`EXPERIMENTAL`, 100% offline / no API)** – analyzes silence, black frames, static freezes, exposure/color, and loudness locally with `FFmpeg`; explains every planned step before cutting (each individually toggleable) and saves a new copy while keeping the original file untouched.

---

## Tech Stack

- **UI & Preview:** Kotlin, Jetpack Compose, Material 3, AndroidX Media3 `ExoPlayer`
- **Media Processing:** `FFmpegKit` (`dev.ffmpegkit-maintained:ffmpeg-kit-full-gpl:8.1.9`) inside `ExportForegroundService`
- **Output Storage:** Saved directly into your phone's **`Download`** folder (`MediaStore.Downloads` on Android 10+, `FileProvider` + `Environment.DIRECTORY_DOWNLOADS` on Android 8–9).
- **Android Support:** `minSdk 26` (Android 8.0) – `targetSdk 35` (Android 15)
- **Privacy & Offline First:** No telemetry or uploads; your original files are never modified.

---

## Build & Run

1. Open `ClipCraft` in **Android Studio** (JDK 17+ / JBR).
2. For a signed release build, copy [`keystore.properties.example`](keystore.properties.example) to `keystore.properties` and fill in your keystore path and passwords (`keystore.properties` and `*.jks` are gitignored and must never be committed).
3. Run unit tests:
   ```bash
   ./gradlew testDebugUnitTest
   ```
4. Build release APK:
   ```bash
   ./gradlew lintVitalRelease assembleRelease
   ```

---

## License

This project is licensed under the **[GNU General Public License v3.0 (GPL-3.0)](LICENSE)**, matching the bundled `ffmpeg-kit-full-gpl` dependency.
