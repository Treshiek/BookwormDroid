# BookwormDroid

A from-scratch, native (no emulation, no Wine, no DirectDraw) reimplementation of *Bookworm Adventures
Deluxe* for ARM64 Android, built on the game's own data files.

The point of this project is that the game's logic is **not** compiled C++: it ships as 621 Lua
bytecode scripts inside `main.pak`. Rather than reimplementing the word game, we reimplement the
*engine* that runs those scripts. That is the whole trick, and it is why a 1:1 port is realistic.

## Status

Working today:

- `.pak` reader (the container is only XOR-`0xF7`, not encrypted): 5,157 files recovered from a retail copy.
- `.luc` loader for the modified Lua 5.0 chunks: **621/621 scripts undump**, 3,411 functions,
  171,271 instructions.
- Interpreter for the recovered opcode table, including the non-stock behaviour (0-based tables,
  case-insensitive string keys, the fused `GETTABLE`, the `mFoo` self-field opcodes, `FOR` without
  `FORPREP`, EQ/LT/LE jumping on the *opposite* condition).
- Base/string/table/math/bit libraries plus `loadstring` (the scripts generate source at runtime).
- First slice of the host layer: `sexy`, `profile`, `EXTENSION`, `KeyCode`, `Rand`.
- **`main.LoadRequiredScripts()` runs to completion: 135 script modules loaded, 519 globals defined,
  zero unimplemented host calls.**
- The book/chapter screen, the tile board and the battle engine, drawn from the game's own art.
- The **main menu** (the screen the original implemented in C++): the 800x600 backdrop, the logo and
  the Adventure/Quit entries exist; Adventure drops into the chapter map and Quit closes the host.

The title-screen art is JPEG 2000. The desktop host decodes it with the ImageIO reader in `lib/`
(BSD-2-Clause) and the Android app with the bundled OpenJPEG (`jp2-android`).

Not implemented yet: audio, the options/profile/credits screens the original implemented in C++, and
the remaining menu entries (Mini-Games, Arena, Hall of Fame). Those are the remaining work.

## Layout

```
core/src/main/java/bw/lua/       game-agnostic: chunk loader, VM, stdlib, patterns
core/src/main/java/bw/engine/    the host side the scripts call into (grows as screens come up)
core/src/main/java/bw/harness/   pak reader + headless boot driver
```

`core` deliberately imports nothing from Android or AWT, so the same code runs in CI on a desktop JVM
and on-device on ART.

## Build and run

Needs a JDK 17+ (any architecture, including ARM64).

```sh
./build.sh                                   # compile
./build.sh "/path/to/main.pak"               # compile and boot the real scripts
BW_TRACE=1 ./build.sh "/path/to/main.pak"    # also list every module as it loads
```

### Run a built copy

```sh
./package.sh                                 # build bookwormdroid.jar
./run.sh                                     # boot (defaults to ./main.pak)
./run.sh /path/to/main.pak                   # boot a pak file
./run.sh /path/to/game/dir                   # boot a directory (main.pak + loose assets)
java -cp "out:lib/*" bw.harness.Play /path/to/main.pak # open the desktop game window
java -cp "out:lib/*" bw.harness.EngineTest /path/to/main.pak # headless smoke test
java -jar bookwormdroid.jar --help            # CLI help
```

`bookwormdroid.jar` is a plain JVM jar: it runs on x86_64, ARM64, and any other platform with a
JDK 17+, with no DirectDraw, Wine, or emulation layer. It is **data-less**: point it at your own
installed copy of the game.

Expected output:

```
pak: ... entries=5157
scripts: 621  undumped=621  functions=3411  instructions=171271
main.luc: executed
globals defined: 89  LoadRequiredScripts=present
LoadRequiredScripts: completed  globals=519
host calls not implemented: 0
```

## About the game data

No game assets are in this repository and none should ever be committed. The APK is meant to be
**data-less**: it asks for the user's own installed copy (or `main.pak` directly) and reads it in
place, the way ScummVM works. `bw.harness.Pak` shows the whole container format — 9-byte header, a
directory of `u8 nameLen, name, u32 size, 9-byte trailer`, then every file body back to back.

## Why this is the ARM64 answer

`main.pak` is engine-agnostic data, and every line of code in `core` is portable Java. There is no
x86 binary, no DirectDraw, no Wine or Box64 translation layer anywhere in the path: the game's own
scripts run directly on ART on an ARM64 device. The remaining work is the engine surface the scripts
call (`Graphics`, fonts, tiles, PAM, audio), plus an Android GLES shell.

See the feasibility report for the full layer-by-layer breakdown and effort estimate.

## Android app

The `android/` module is a minimal installable shell: a SAF picker for the user's own `main.pak`,
the portable `Engine` driven from a `SurfaceView`, and `BitmapFactory`-based image decoding. It is
built with the Android SDK (see [`android/README.md`](android/README.md)); it cannot be built in the
Codebuff cloud workspace, which has no Android SDK, so no APK ships from there.
