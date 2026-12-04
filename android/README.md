# BookwormDroid — Android app

This module wraps the portable `core` in a minimal Android shell: a Storage Access Framework
picker for the user's own `main.pak`, the SoftwareRenderer (`bw.engine.Surface`) blitted to a
`SurfaceView`, and touch input forwarded to `bw.engine.Engine`. No game assets are bundled.

## Requirements

- Android SDK 34 (compileSdk 34), Build Tools, platform-tools
- JDK 17
- Gradle 8.7+ (or open the `android/` folder in Android Studio, which supplies its own)

This module is **not built or verified in the Codebuff cloud workspace** — that environment has no
Android SDK, so no APK is produced there. Build it on a machine with the Android SDK.

## Build a debug APK

```sh
cd android
# first time only, if you don't use Android Studio:
gradle wrapper --gradle-version 8.7
./gradlew assembleDebug
```

The APK lands at `android/app/build/outputs/apk/debug/app-debug.apk`. Install with:

```sh
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

## How it works

- `MainActivity` opens the file picker (`ACTION_OPEN_DOCUMENT`), reads the chosen `main.pak` into
  memory, parses it with `bw.harness.Pak.loadBytes`, then boots `bw.engine.Engine`.
- `AndroidDecoder` implements `bw.engine.Decoder` with `BitmapFactory` (desktop uses ImageIO).
- `GameView` runs the game loop on a render thread, copies `Surface.px` into a `Bitmap`, and
  scales it to the screen. Touch maps to `Engine.mouseMove/Down/Up` in the 800×600 game space.
- The portable core is compiled directly from `../core/src/main/java`; the desktop-only AWT files
  (`RenderTest`, `DesktopApp`, `Play`, `AwtDecoder`, `EngineTest`) are excluded in `build.gradle`.

## Status / limitations

- Only `main.pak` is read; loose-asset directories are a desktop convenience so far, not yet wired
  into the SAF flow.
- Audio is not implemented (same as the core).
- Rendering is a software blit upscaled to the view; a GLES backend can replace `GameView.render`
  later without touching the core.
- Signed release/AAB packaging is not set up.
