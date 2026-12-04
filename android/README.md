# BookwormDroid — Android app

This module wraps the portable `core` in a minimal Android shell: a Storage Access Framework
picker for the user's own `main.pak`, the SoftwareRenderer (`bw.engine.Surface`) blitted to a
`SurfaceView`, and touch input forwarded to `bw.engine.Engine`. No game assets are bundled.

## Verified toolchain

This APK was built and inspected with exactly these versions:

| Component | Version |
| --- | --- |
| JDK | Temurin 17.0.21.1 (any JDK 17 works) |
| Gradle | 8.7 (via the committed wrapper) |
| Android Gradle Plugin | 8.5.2 |
| Android SDK Platform | android-34 (compileSdk 34, targetSdk 34) |
| Build Tools | 34.0.0 |
| NDK | 26.3.11579264 (r26d) |
| platform-tools | 37.0.3 |
| command-line tools | 11076708 |

`minSdk` is 24. The APK is restricted to `arm64-v8a` (via `abiFilters` and a small JNI shim).

## Build a debug APK

```sh
cd android
ANDROID_HOME=/path/to/android-sdk ./gradlew assembleDebug
```

The wrapper (`gradlew`, `gradle/wrapper/*`) is committed, so no separate Gradle install is needed.
The SDK must contain `platforms;android-34`, `build-tools;34.0.0`, and `ndk;26.3.11579264`
(`sdkmanager "platforms;android-34" "build-tools;34.0.0" "ndk;26.3.11579264"`).

The APK lands at `android/app/build/outputs/apk/debug/app-debug.apk` (also copied to
`android/bookwormdroid-debug.apk`). Install with:

```sh
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

## Verified APK contents

```
aapt dump badging app-debug.apk
  package: name='com.bookwormdroid' versionCode='1'
  sdkVersion:'24'  targetSdkVersion:'34'
  launchable-activity: name='com.bookwormdroid.MainActivity'
  native-code: 'arm64-v8a'

unzip -l app-debug.apk
  lib/arm64-v8a/libbookwormabi.so
  lib/arm64-v8a/libopenjpeg.so
  classes.dex … classes6.dex
```

The dex contains `bw/engine/Engine`, `bw/engine/Surface`, `bw/harness/Pak` (including
`loadBytes`), `bw/harness/Boot`, and the `com.bookwormdroid` activity/view classes.

## How it works

- `MainActivity` opens the file picker (`ACTION_OPEN_DOCUMENT`), reads the chosen `main.pak` into
  memory, parses it with `bw.harness.Pak.loadBytes`, then boots `bw.engine.Engine`.
- `AndroidDecoder` implements `bw.engine.Decoder` with `BitmapFactory` (desktop uses ImageIO), and
  falls back to the bundled OpenJPEG (`jp2-android`, BSD-2-Clause) for the title screen's JPEG 2000
  art, which `BitmapFactory` cannot read.
- `GameView` runs the game loop on a render thread, copies `Surface.px` into a `Bitmap`, and
  scales it to the screen. Touch maps to `Engine.mouseMove/Down/Up` in the 800×600 game space.
- The portable core is compiled directly from `../core/src/main/java`; the desktop-only AWT files
  (`RenderTest`, `DesktopApp`, `Play`, `AwtDecoder`, `EngineTest`) are excluded in `build.gradle`.

## Status / limitations

- Only `main.pak` is read; loose-asset directories are a desktop convenience so far, not yet wired
  into the SAF flow.
- The main menu is drawn and clickable (Adventure/Quit), but it has only been run on a desktop JVM;
  it has not been exercised on an arm64 device or emulator.
- Audio is not implemented (same as the core).
- Rendering is a software blit upscaled to the view; a GLES backend can replace `GameView.render`
  later without touching the core.
- The `arm64-v8a` native shim is only an ABI/entrypoint marker; the game logic is all in dex.
- Signed release/AAB packaging is not set up.
