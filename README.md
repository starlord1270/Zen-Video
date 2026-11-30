# Zen Video

[![GitHub Downloads](https://img.shields.io/github/downloads/starlord1270/Zen-Video/total?style=for-the-badge&color=00E5FF&label=Downloads)](https://github.com/starlord1270/Zen-Video/releases)
[![Latest Release](https://img.shields.io/github/v/release/starlord1270/Zen-Video?style=for-the-badge&color=7C4DFF)](https://github.com/starlord1270/Zen-Video/releases/latest)

**Zen Video** is an ultra-lightweight, high-performance, clutter-free video player for Android built with modern **AndroidX Media3 (ExoPlayer)** and **Kotlin**.

Designed for ultimate speed, minimalist UI, and battery efficiency, Zen Video provides smooth playback and an intuitive user experience.

---

### 🆕 New Version / Nueva Versión (`v1.1.0`)

- [**Click here to download the new version / Descargar nueva versión v1.1.0 (app-default-release.apk)**](https://github.com/starlord1270/Zen-Video/releases/download/v1.1.0/app-default-release.apk)
- [**Latest Release / Última versión directa (app-default-release.apk)**](https://github.com/starlord1270/Zen-Video/releases/latest/download/app-default-release.apk)

**Novedades / What's New (`v1.1.0`):**
- 🔄 Botón modular de escaneo de almacenamiento (`0%` → `100%`) con alerta verde `"Escaneo completado"`.
- ☑️ Selección múltiple para **Reproducir**, **Compartir** o **Eliminar** varios videos en lote (borrado físico corregido en Android 10).
- ▶️ Cola de reproducción automática por carpeta o selección, botones **Anterior/Siguiente**, panel rápido de cola y **Autoplay ON/OFF**.
- 🎨 Mejora visual minimalista: mayor contraste por planos, pastillas de carpetas con borde plateado, miniaturas `16:9` con badge de resolución, controles flotantes redondeados en el reproductor y tipografía `Roboto Flex`.

---

## ✨ Key Features

- ⚡ **Ultra Lightweight (~3.1 MB)**: Instant startup with minimal RAM and storage footprint.
- 🎬 **AndroidX Media3 Engine**: Smooth, hardware-accelerated playback for MP4, MKV, WEBM, AVI, MOV, TS, and streaming URLs.
- 📱 **Smart Orientation & Touch Gestures**: Automatic orientation, intuitive gestures for volume, brightness, and double-tap seeking.
- 🎨 **Minimalist Zen UI**: Clean dark gunmetal aesthetic with modern Material 3 rounded styling.
- 🗑️ **Full System File Management**: Long-press any video to **Share** or **Permanently Delete** files directly from your device storage.
- 🌐 **Automatic Multilingual Support**: Native localization for Spanish, English, Portuguese, Russian, and more.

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

---

## 📄 License
Zen Video is open-source.
