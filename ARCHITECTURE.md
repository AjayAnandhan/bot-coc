# ARCHITECTURE

Working notes for the Android-first rebuild of bot-coc. Read this before touching the code.

## Branch rules
- Base app = `main`. All work happens on **`Claude-test`**. Never merge into or push to `main`.
- Earlier experimental work (wall-upgrade flows, Builder Base 2-point attack, flow import/export) lives in the history of `Claude-test` at `fff5771`.

## Repository layout
| Path | What it is | Status |
|---|---|---|
| `android/` | Android app (Java, package `app.botcoc`, no Gradle yet, built by `android/build.sh`) | **Active: the only target for now** |
| `templates/` | Button/card images and `map.json` (grid calibration), bundled into the APK as assets | Active. Button images still show French text and must be re-captured in English. |
| `bot_coc.py`, `desktop-app/`, `install.sh`, `scrcpy/` | PC bot (Python/ADB/scrcpy) and KDE app (Rust/Qt) | Frozen and not translated. It no longer finds the renamed templates; it is only a reference for the later Windows port. |
| `tools/compile-check.sh` | Compiles the Android sources with plain `javac` (no SDK needed beyond downloaded jars) | Use after every change |
| `.github/workflows/build-apk.yml` | Builds the APK in GitHub Actions | Active |

## Android app: how it works today
Vision = MediaProjection screen frames (half resolution, 1170x540) + OpenCV template matching. Hands = an accessibility service (taps, swipes, two-finger pinch). Everything is coordinate-free: buttons are found by image, the map by a calibrated isometric grid.

| Area | Classes | Responsibility |
|---|---|---|
| Entry / UI | `MainActivity`, `Overlay`, `SliderView`, `Slider`, `ConsentActivity` | Settings screen, floating pill + panel over the game, screen-share consent |
| Services | `BotService` (accessibility), `CaptureService` (screen capture), `Command` (adb broadcast receiver) | Gestures, frames, remote start/stop |
| Control | `Controller`, `Startup`, `StopRequest`, `Stuck`, `BattleOver` | Bot thread, counters, start sequence, control-flow exceptions |
| Vision core | `Img`, `Screen`, `Templates`, `Digits`, `SelfRepair` | Image buffers, a captured frame, template matching, digit OCR, self-repair of redrawn buttons |
| Battle bar | `Cards`, `Card`, `Spells` | Troop/hero/spell/siege cards, counters, spell casting |
| Home village | `Battle`, `GridMap`, `Chest` | Camera (max zoom-out, two fixed views), map grid (`GridMap`), deployment, end of battle, attack cycle, chest |
| Builder Base | `BuilderBase` | Whole Builder Base flow (bar, base diamond, deployment, abilities, 2nd stage) |
| Support | `Config`, `AppSettings`, `TemplateFiles`, `BotLog`, `Sound`, `AccessRestorer`, `Phone`, `AndroidPhone`, `Found`, `OfflineTest` | Settings, asset sync, log, muting, accessibility restore, phone abstraction, offline test runner |

Map model (`GridMap`): 44x44 isometric grid; camera has two fixed positions (top view / bottom view) after a full zoom-out; the bottom view is the top view shifted by a measured offset. This is the foundation for the base-analysis phase.

## Build
`android/build.sh` (no Gradle): aapt2 + javac + d8 + apksigner, OpenCV 4.12.0 arm64 pulled from Maven Central, assets = `templates/`. In Actions a new keystore is generated every run, so each APK has a different signature (updates over a previous install fail until the old app is uninstalled). Fix planned: keep one keystore in a repo secret.

## Roadmap (agreed with the owner)
0. English conversion (identifiers, comments, templates), CI on every push, stable signing, Gradle/Kotlin UI later
1. Game-data layer (stats, TH caps) with validation
2. **Base analysis v1 = the gate**: camera normalization, grid mapping, sprite template matching, footprint/TH rule checks, measured accuracy on real screenshots
3. Simulator + planner (pathing, Monte Carlo, genetic algorithm), dry-run mode
4. Staged execution with verification and replanning, post-battle reports
5. Simulator calibration from recorded battles and reports
6. Learned parts (YOLO detector, RL agent) trained on Colab, exported to ONNX

## Rules of the game (owner decisions)
- Android only for now; PC (Windows) port later by reusing a platform-independent engine module.
- Home Village and Builder Base. English game UI.
- Town Hall level is detected per base; building levels are read from the base and capped by the TH maximum.
- Anything not visible (defending heroes, Clan Castle troops) = maximum level for that TH; Clan Castle = strongest full set of defending troops. No estimates, no trap modelling.
- Throwaway account: no anti-ban work.
