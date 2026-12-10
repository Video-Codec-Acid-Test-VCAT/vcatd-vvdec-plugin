# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

A VVC (H.266) software video decoder plugin for VCAT (Video Codec Acid Test), wrapping the [vvdec](https://github.com/fraunhoferhhi/vvdec) reference decoder. **One project, two outputs:**

- **Android:** an AAR, via JNI and the Media3-based plugin SPI (plugin API 2.0.0) (`app/`, Gradle).
- **iOS:** an `.xcframework` holding one self-describing dynamic library for vcat-d-ios (`ios/` + `native/`, `ios/build_xcframework.sh`).

`plugin.json` is the single source of truth for the id (`vcat.vvdec`), MIME type and the pinned vvdec ref. Gradle reads it, and so does the iOS script. Gradle only includes `app/`; the iOS script never touches Gradle and needs no Android SDK. Keep platform-specific code in `app/` (Android) or `ios/` + `native/` (iOS). vvdec 3.0 (`vcatd-vvdec-30-plugin`) is Android-only and gets no iOS output.

The AAR is published to Maven Local: `com.roncatech.vcat:vcatd-vvdec-plugin:0.0.1`

## Build Commands

```bash
# Build release AAR + inject classes.dex → build/outputs/dist/vcatd-vvdec-plugin.aar
./gradlew dist

# Build and publish to Maven Local (~/.m2/repository/com/roncatech/vcat/vcatd-vvdec-plugin/)
./gradlew publishPlugin

# Run unit tests
./gradlew test

# Run a single test class

# Standard assemble
./gradlew assembleRelease
```

The build automatically fetches and compiles vvdec at the `plugin.json` pin (v3.2.0) for both `arm64-v8a` and `armeabi-v7a`. Override the source with the `VVDEC_SRC` environment variable to point to a local clone.

iOS:

```bash
ios/build_xcframework.sh   # → build/dist/vcatd-vvdec-plugin.xcframework (needs Xcode, cmake, ninja,
                           #   and vcat-d-ios next to this repo for plugin-api/vcat_decoder_plugin.h)
```

The iOS plugin is `native/vcat_plugin_vvdec.c` (vcat-d-ios plugin C ABI v2, exporting only `vcat_plugin_entry`), linked with `clang++` against vvdec into `vcatd_vvdec.framework`. The manifest generated from `plugin.json` sits in `__TEXT,__vcat_manifest` and is also returned by `manifest_json()`; read it with `segedit -extract` (`otool -s` prints target-endian words). It must keep the decode-loop rules of `vvdec_jni.cc`: TRY_AGAIN = consumed (never resend), never refuse input, drop a rejected AU and continue, cts passthrough, `vvdec_flush` only after `end_of_stream` (a NULL AU mid-stream is an error). `decoder_name` = `vcat-vvdec-` + `vvdec_get_version()`, untruncated, same as Android. The CMake toolchain is `ios/cmake/ios.toolchain.cmake` (moved here from vcat-d-ios).

The `dist` task post-processes the AAR: it extracts `classes.jar`, runs D8 to produce `classes.dex` (minApi 29), then repacks the AAR with the DEX injected — required for plugin loading by the host app.

## Architecture

### Plugin Layer
- **`VcatVvcdecPlugin`** — SPI entry point. Implements `VcatDecoder`; declares MIME type `video/vvc` and no container parser: Media3's MP4 extractor parses VVC (`vvc1`/`vvi1` + `vvcC`) and supplies the parameter sets in `Format.initializationData`.
- **`VvdecProvider`** — Factory for `VvdecVideoRenderer`. Checks JNI library availability before advertising support.

### Decoder Layer
- **`VvdecVideoRenderer`** — Extends the plugin API's `VcatDecoderVideoRenderer` (a Media3 `DecoderVideoRenderer`). Manages the decoder lifecycle, surface blitting (YV12 → ANativeWindow), format negotiation, and late-frame dropping/seeking policy (drop if >50ms late, seek keyframe if ~0.5s behind).
- **`VvdecDecoder`** — Extends the plugin API's `MultiOutputDecoder` (drain-all). `sendInput()` sends parameter sets when needed, then the access unit; `fillOutput()` takes the next ready picture, draining with `vvdec_flush()` at end of stream.
- **`VvdecOutputBuffer`** — Extends `VideoDecoderOutputBuffer`. Carries a `nativePic` handle (pointer to `vvdecFrame*`) that is passed back to native for rendering or release.

### JNI Bridge
- **`NativeVvdec`** — Declares all `native` methods.
- **`VvdecLibrary`** — Thread-safe `System.loadLibrary("vcat_vvdec_jni")` wrapper.
- **`app/src/main/cpp/vvdec_jni.cc`** — Full JNI implementation. Key structs:
  - `NativeCtx` — holds `vvdecDecoder*`, a pending input deque (`InputNode*`), a ready frame deque (`vvdecFrame*`), and a mutex-guarded `ANativeWindow*`.
  - `InputNode` — wraps `vvdecAccessUnit` with PTS.
  - `PictureHolder` — wraps `vvdecFrame*` for JNI callback return.

### Parsing Utilities

## Key Design Decisions

- **AndroidX Media3 1.11.1** — the plugin SPI and decoder base classes (ExoPlayer 2.19.1 before plugin API 2.0.0).
- **DEX injection** — The `dist` task injects a `classes.dex` into the AAR so the plugin classloader can load it at runtime without compilation.
- **Compile-only dependencies** — `vcatd-decoder-plugin-api` 2.0.0 and the `media3-*` modules are `compileOnly`; they must be provided by the host app at runtime.
- **JNI mirrors dav1d pattern** — The native layer follows the same idiom used by the dav1d plugin for consistency across VCAT plugins.
- **Thread-safe surface binding** — `nativeSetSurface` holds a mutex when swapping `ANativeWindow*` to avoid races with the render thread.
