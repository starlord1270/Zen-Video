# Zen Video

**Zen Video** is an ultra-lightweight, high-performance, clutter-free video player for Android built with modern **AndroidX Media3 (ExoPlayer)** and **Kotlin**.

Designed for ultimate speed, minimalist UI, and battery efficiency, Zen Video drops legacy native code bloat, reducing the app size from **~200 MB down to ~3.1 MB** (a ~98.5% size reduction).

---

## ✨ Key Features

- ⚡ **Ultra Lightweight (~3.1 MB)**: Instant startup with minimal RAM and storage footprint.
- 🎬 **AndroidX Media3 Engine**: Smooth, hardware-accelerated playback for MP4, MKV, WEBM, AVI, MOV, TS, and streaming URLs.
- 📱 **Smart Vertical / Horizontal Handling**: Automatic orientation, gestures for volume/brightness, and double-tap seeking.
- 🎨 **Minimalist Zen UI**: Clean dark gunmetal aesthetic with modern Material 3 rounded styling.
- 🗑️ **Full System File Management**: Long-press any video to **Share** or **Permanently Delete** files directly from your device storage.
- 🌐 **Automatic Multilingual Support**: Seamless native localization for Spanish, English, Portuguese, Russian, and more.

---

## 🛠️ Build & Installation

### Requirements
- Android 6.0+ (API level 23+)
- JDK 17+
- Android SDK 36

### Build APK
```bash
./gradlew assembleDefaultRelease
```
The output APK will be located at `app/build/outputs/apk/default/release/app-default-release.apk`.

### Install on Device via ADB
```bash
./gradlew installDefaultRelease
```

---

## 📄 License
Zen Video is open-source.
