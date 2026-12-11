<p align="center"><img src="docs/banner-bot-coc.png" alt="bot_coc" width="100%"></p>

<p align="center"><img src="https://img.shields.io/badge/python-3-3776ab?style=flat-square" alt="python"> <img src="https://img.shields.io/badge/OpenCV-template%20matching-5c3ee8?style=flat-square" alt="opencv"> <img src="https://img.shields.io/badge/Android-ADB%20%2B%20scrcpy-3ddc84?style=flat-square" alt="android"> <img src="https://img.shields.io/badge/license-MIT-610089?style=flat-square" alt="license"></p>

<p align="center"><a href="README.fr.md">🇫🇷 Version française</a></p>

**A Clash of Clans attack loop driven by image recognition** — the phone is controlled over ADB, OpenCV finds the buttons on screen, and no button coordinate is hard-coded.

> [!WARNING]
> Automating the game is against Supercell's Terms of Service, and Supercell runs ban waves against bots. Use it on an account you're ready to lose. This is a personal computer-vision project, shared for learning.

<p align="center"><img src="docs/bot-coc-boucle.png" width="100%" alt="attack loop"></p>

## How it works

- **Vision**: the screen arrives as a live h264 stream from the scrcpy server, decoded with PyAV: a fresh frame in ~50 ms instead of ~1.5 s for `adb screencap` (which stays as a fallback). OpenCV template matching with color/contrast checks for every button (`templates/`); a button is only tapped once it is seen at the same place on two frames in a row, so menu animations don't fool it. Sizes and positions found are remembered.
- **50 % render**: the game is switched to 50 % resolution (`cmd game set --downscale 0.5`) and left there; every template is tuned for it.
- **Fingers**: the official [scrcpy](https://github.com/Genymobile/scrcpy) server (bundled in `outils/`, Apache-2.0) is pushed to the phone and driven directly: real two-finger pinch to zoom out (no root), fast taps and swipes. Falls back to `adb input` if needed.
- **Reading numbers**: a tiny OCR on the game's own digit glyphs to read loot and troop counts — skips villages below a loot threshold: either the total (`--butin`, gold + elixir + 120 × dark elixir) or a minimum per resource (`--or`, `--elixir`, `--noir`, one or several, all of them must be met).
- **Deployment**: troop bar cards are recognized whatever the background (new cards are learned automatically); the map edges are probed once then saved in `templates/carte.json`; troops, heroes and siege machine are placed along the edges, then checked and redeployed until everything is out. The camera position is measured on every attack, since the game shifts it by up to ~180 px.
- **Spells**: cast once every troop is out, during the battle, on the troop groups that move the most (three video frames 0.12 s apart, compared at quarter resolution): half from the bottom view, the rest from the top view. Every bar card is checked so a spell is never dropped as a troop.
- **End of battle**: the bot surrenders when "Overall damage" hasn't changed for 6 s (`--fige`, and at least 20 s after deployment started), or once the `--duree` time is up, instead of waiting for the timer. From 46 % with no star yet, it gives the attack more time (doubled delay, duration + 15 s) to reach the star and the victory bonus: stars are read in the bottom-right corner of the screen.
- **Surprise pop-ups**: buttons in `templates/popups/` (OK, close…) are tapped when an unexpected window shows up. The "Rentrer" button of the opponent search screen is not one of them (it cancelled every search): it is only tapped after the screen has been frozen for 25 s.
- **Game updates**: when nothing is recognised any more, the bot looks at what sits where each button usually is. If it still looks half like the button, it taps it, and if the expected screen opens, it remakes the button's image by itself (the old one is kept in `templates/anciens/`). On an unknown screen it tries the Back key twice, then stops with a clear message instead of restarting the game in a loop.
- **Sound and frame rate**: only Clash of Clans is muted while the bot runs (`appops PLAY_AUDIO`), and sound comes back at the end. The game's 30 fps cap is set again at each start if it was lost.
- **Light on the PC**: video is decoded at 10 fps (about 5 % of one core while waiting), and the bot runs on the efficiency cores of a hybrid Intel CPU (found automatically, `COEURS` setting at the top of the script), never on the first core. The adb server is moved to the same cores.
- **USB or Wi-Fi**: the bot uses the phone plugged in over USB, otherwise the one connected over Wi-Fi (`adb connect`), with a lighter video stream (4 Mbit/s). If the Wi-Fi link drops, it reconnects with an `adb-a54` script when one is installed.
- **Auto mode** (`--auto`): at startup it looks at the screen and picks the home village or the Builder Base by itself. If Clash of Clans isn't in the foreground, it launches it.
- **Builder Base** (`--nuit`): two stages, deploys all around the enemy base, triggers each camp's ability 5 s after it lands, the hero ability whenever its gauge is full, and taps the ×4 speed button only when it shows 1×. Every Builder Base battle is played to the end: `--duree` and `--fige` only apply to the home village, even in auto mode.

<p align="center"><img src="docs/bot-coc-run.png" width="820" alt="example run"><br><sub>example output</sub></p>

## Automations

A page on both apps (PC: the "Automations" tab; Android: the button at the top of the main screen) to build flows by hand: steps with images, links on success or failure, triggers, repeat rules, and a log of every step (last 100 lines, scrollable).

- **Ready-made flow "Wall upgrade"**: after every attack the bot reads the amount on the gold and elixir bars (digits, no bar template), taps the bar to read the capacity the game shows (the *Max.* line) and compares the two. When the amount reaches the capacity (*Counts as full from* = 100 %; the capacity is cached, so the bar is only tapped when the amount is above 90 % of it) the flow opens the Build list, scrolls through the **whole** list (wall rows of different levels are not next to each other), reads the price of every wall row and picks the first one it can pay. It upgrades with the full resource first; gold is only used if **at least *Gold to keep in reserve* (50,000 by default) stays afterwards** — the price written on the Confirm dialog is checked once more before confirming. It repeats until no wall row can be paid, then closes the list and goes back to attacking. The log shows every decision (`gold 13,082,062 - price 8,000,000 = 5,082,062 (keep 50,000) -> enough`).
- **Attacks, then the wall flow (and back):** on "Attack - Home village" set *Repeat* to "Run a number of times" (number of attacks) and *When it is finished* to "Run flow: Wall upgrade"; on "Wall upgrade" keep *Start this flow* on "When a storage is full" (it also starts by itself in the middle of the attacks when a storage is full) and set *When it is finished* to "Run flow: Attack - Home village". The bot then attacks N times, runs the wall flow, attacks N times again, and so on until you press Stop. A flow set to follow another one ("After another flow finishes") and the flow named in "When it is finished" are never run twice.
- **Stop** at any moment: the Stop button of the Bot tab / the Automations page / the Android notification stops the bot and any running flow. **Run this flow now** runs one flow alone.
- The two attack loops are listed as built-in flows; they cannot be deleted. "Run this flow now" on one starts the real attack loop of that village with the Bot page settings. A button image you replace on a built-in step becomes the button the loop looks for (the original is kept as `templates/NAME.orig.png` and comes back if you put the step back). Switch one off and the bot no longer attacks in that village: it only runs the automations (storage check every 10 s).
- Flows are saved on the device (PC: app settings; Android: `flows/flows.json`) and created from `templates/flows_default.json` on first start. The engine is `flux.py` (PC, adb) and `FlowRunner.java` (Android).
- Images shipped with the wall flow are in `templates/flows/` (cut from a 1296x592 recording of a **French** game, scaled to your screen automatically; the English ones are kept in `templates/flows/en/`). If a step does not find its button on your phone, replace its image with a crop of your own screenshot. The coin and drop on the Upgrade buttons, and the X buttons, do not depend on the language; the Build button, the list title, the wall row name (*Rempart x*) and the Confirm button do.
- The flow *Wall upgrade* replaces the older flow of the same name (id `wall-upgrade`): the first time the app starts after the update the new one is added and the old one is switched off (not deleted, your own images are kept).

## Install

```bash
git clone https://github.com/glime32/bot-coc && cd bot-coc
./install.sh                       # creates .venv with opencv-python, numpy and PyAV
```

Needs `adb` and an Android phone with **USB debugging** on (or wireless debugging, already connected with `adb connect`). The bundled templates were captured on a French-language game at 2340×1080; for another language or screen, recreate them with `capture NOM`.

## Commands

```bash
.venv/bin/python bot_coc.py                  # main village, endless loop (Ctrl+C to stop)
.venv/bin/python bot_coc.py --nuit           # Builder Base
.venv/bin/python bot_coc.py --auto           # home village or Builder Base, read from the screen
.venv/bin/python bot_coc.py --attaques 1     # a single attack to check
.venv/bin/python bot_coc.py --duree 90       # surrender after 90 s of battle
.venv/bin/python bot_coc.py --fige 10        # surrender after 10 s without new damage (0 = never)
.venv/bin/python bot_coc.py --butin 3M       # attack only if loot ≥ 3 million
.venv/bin/python bot_coc.py --or 1M --noir 8000   # gold ≥ 1 million and dark elixir ≥ 8,000
.venv/bin/python bot_coc.py --butin 0        # no minimum: attack the first village
.venv/bin/python bot_coc.py test             # analyze the current screen -> debug/
.venv/bin/python bot_coc.py capture NOM      # create templates/NOM.png (frame the button)
.venv/bin/python bot_coc.py chiffres         # re-learn the digits on your screen
.venv/bin/python bot_coc.py recalibrer       # probe the map edges again next battle
```

## KDE app

<p align="center"><img src="docs/bot-coc-appli.png" width="820" alt="Bot CoC app"></p>

A window to start and watch the bot without a terminal (Rust + [cxx-qt](https://github.com/KDAB/cxx-qt) + Kirigami, French UI):

- **Settings**: village (auto, home village or Builder Base), number of attacks, max battle time, delay without new damage before surrendering, minimum loot (total, or any choice of gold / elixir / dark elixir). They are remembered between runs.
- **Monitoring**: live colored log (or just the current step), attack / "Next" / stuck counters, a notification when it finishes or gets stuck.
- **Phone**: without a cable, it connects the phone over Wi-Fi on startup with an `adb-a54` script when one exists, and disconnects it on exit.
- **Clean stop**: closing the window stops the bot. The log is followed with inotify: no wake-ups while the bot is quiet.

```bash
sudo pacman -S rust qt6-declarative kirigami qqc2-breeze-style   # Arch / CachyOS
cd appli && ./installer.sh        # builds it and adds "Bot CoC" to the application menu
```

## Android app

The same bot, rewritten in Java, running **on the phone itself**: no PC and no adb needed during the attacks (`android/` folder, French UI).

- **Vision**: Android screen sharing (MediaProjection) at half resolution, one fresh frame only when the bot asks for it, and nothing at all while it is stopped. OpenCV for Android (only the arm64 part, ~10 MB, downloaded by `build.sh`). Since `matchTemplate` only uses one core there, a button search first runs at quarter resolution, then refines around the best spots, trying the sizes in parallel.
- **Fingers**: an accessibility service (batched taps, swipes, two-finger pinch). The bot only ever touches Clash of Clans: if another app, the notification shade or the lock screen comes up, it pauses.
- **Floating pill** over the game, top center: current attack and state. Tap it for a panel with Start / Stop, the counters and the last log lines. It also stops from the notification or with a long press on volume down.
- **Battery**: screen at minimum brightness while the bot plays, screen sharing paused as soon as it stops, accessibility service turned off 2 min after leaving the game and back on at the next start.
- **Sound**: media volume muted while the bot plays, restored as soon as it stops or pauses. Like the PC bot, the app remakes by itself the image of a button redrawn by a game update.
- **Settings**: the same as the KDE app, in the "Bot CoC" app. Home village and Builder Base, like the PC bot.

```bash
cd android && ./build.sh            # Android SDK (build-tools and platform 36) + Java 21, no Gradle
adb install -r build/bot-coc.apk
# once, so there is never a permission prompt again:
adb shell appops set fr.glime.botcoc PROJECT_MEDIA allow                      # screen sharing without asking
adb shell pm grant fr.glime.botcoc android.permission.WRITE_SECURE_SETTINGS   # the app turns its accessibility back on
# optional: game at 50 % and 30 fps in the "battery" mode Game Booster sets at every launch
adb shell cmd game set --mode 3 --downscale 0.5 --fps 30 com.supercell.clashofclans
```

Then open the "Bot CoC" app, set it up and tap "Lancer": it opens the game, the pill and starts attacking.

Fan-made, not affiliated with or endorsed by Supercell.
