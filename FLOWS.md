# Flows (automations) — Android

Open the app and tap **⚙ Flows & automations**. A *flow* is a trigger plus an ordered list of steps.
All flows live in one file, `flows.json`, in the app's folder on the phone
(`Android/data/fr.glime.botcoc/files/flows.json`). It is created from `android/flows.default.json`
the first time the app starts and loaded at every start after that. The app contains no flow in code.

## Default flows
| Flow | Starts | Notes |
|---|---|---|
| Attack – Home Village | Repeat in a loop | the attack cycle; edit/pause/delete freely |
| Attack – Builder Base | Repeat in a loop | same, for the Builder Base |
| Unknown screen recovery | When the screen is unknown | taps OK/Close pop-ups, then Back |
| Wall upgrade when storage is full | After every attack | taps the gold and elixir bars, reads *Max* (capacity) and what you have; if either is full it upgrades walls, always keeping 50 000 gold |

## Starts
Repeat in a loop · Every N attacks · Every N minutes · When a picture appears · When the screen is
unknown · Only when I run it (use **▶ Run once** to test a flow).

## Steps
Tap a button · Scroll until found · **Read a number** · **Compare two numbers** · Check resources (tag on the button) · Wait ·
Swipe · Press Back · Jump to a step · Run another flow · Built-in routine · Stop the bot.

Every step that can fail has **If it fails**: skip it, end the flow, stop the bot, or **go to any step** (used for clean-up).

* **Pictures**: *+ Image* → pick a screenshot from the gallery → drag a box around the button → *Use the box*.
  Several pictures per target: any of them is a match.
* **Several identical buttons**: *Which one* counts top to bottom, then left to right (default 1).
* **Name mode** ("Picture of its name"): save a picture of just the name word (e.g. *Wall*), so the card art and level don't matter.
* **Check resources**: for each resource (Gold, Elixir…) give (1) a picture of its pay button, e.g. the coin or drop on it
  (not the number), and where the *cost* number is (right of / left of / inside the picture); (2) a picture of the same
  resource's icon in the top bar, and where the *amount you have* is (default: left of the icon). The bot reads both numbers
  with its own digit reader and pays with the first resource where amount − reserve ≥ cost. A number it cannot read counts as
  "cannot afford" (the log says which one). Both numbers must be visible on the same screen. Turn on *debug* in the app to
  save the strip it failed to read into the debug folder.
* **Built-in routine**: troop placement, spells and battle watching stay ready-made. The buttons around/inside it
  (Attack, Find a match, End battle, Next, Return home, pop-ups…) are the pictures in the default flows: replace
  them there if the game changes their look.

## Reading numbers: "Read a number" and "Compare two numbers"
*Read a number* finds a picture, reads the number written beside it (right / left / inside / above / below) with the bot's
own digit reader, and keeps it under a name (e.g. `gold`). *Compare two numbers* asks: is `gold` (minus an optional reserve)
at least `cost`? and jumps to a different step for yes and no. A number that could not be read counts as "no", and the log
says why. The game writes a price you cannot pay in **red**, which the reader treats as unreadable; the log says so.

## Wall upgrade (made from a screen recording)
1. Tap **Build** (opens the Buildings & Heroes list).
2. Scroll the list down until a **Wall** card shows, and tap it (the game selects that wall and shows the bottom bar).
3. Read your **gold** and **elixir** from the top bar.
4. Tap the **first Upgrade button** (gold) → read the price on the dialog's CONFIRM button → *gold ≥ price?*
   yes → CONFIRM; no → cancel the dialog (X).
5. Otherwise tap the **second Upgrade button** (elixir) → read the price → *elixir ≥ price?* yes → CONFIRM; no → cancel.
6. After a CONFIRM, look for the next wall (back to step 2). When nothing is affordable (or no Wall card is found), the
   flow **closes the list** and attacking resumes. The bot never taps CONFIRM when it cannot pay, so the game's
   "You need more Elixir / Buy with gems" popup is never opened.

Pictures cut from a screenshot or video are saved with the width of the screen they came from (`…_r1296`); the bot resizes
them once for your screen and keeps the copy. Pictures you add with the crop tool record this automatically.

## Switching flows on and off while the bot runs
`flows.json` is re-read between attacks: switch a flow off (or edit it) and the log says `Flows changed: '…' is now OFF`.
If the **attack flow** is off, the bot stops attacking; flows that start on a **timer** or on a **picture** keep running
(flows set to "every N attacks" cannot run without attacks), otherwise the bot stops and says why. The attack that is
already in progress is finished first.

## The log
Open it from the main screen: **Full log ›** (next to the History switch). It shows the **last 100 lines**, kept in
`debug/journal.txt` and **kept after the bot or the app is restarted**; new lines are added after the old ones. The page
scrolls, follows new lines live, and **Copy all** puts the whole log on the clipboard.

What you will see, in order:
* `===== BOT STARTED =====`, the settings, and one line per flow (ON/OFF, how it starts, warnings about missing pictures);
* `Starting N attack(s)`, then for each attack: `Attack #n of N`, the loot read (`loot: …`), `→ enough loot: attacking this village`
  or `→ not enough loot: tapping Next`, the battle steps, and `Finished attack n of N in … min … s`;
* between attacks, `'Wall upgrade' is due (…)`, then every step of the flow on its own line:
  `step 3/5 'Pay with gold or elixir': …` with what it tapped and where, or why it did not;
* **orange `SKIPPED –` lines** = a step could not do its job and was set to skip; **red `FAILED –`** = it ended the flow or
  stopped the bot; both say what was missing (picture, number, match count);
* resource checks print the numbers: `Gold: you have 1,000,000 · cost 5,000,000 → not enough`;
* `===== BOT STOPPED: <reason> · ran 12 min 31 s · 14 attack(s) done · 3 village(s) skipped · 1 block(s) =====`.


## Storage-full check and wall upgrade (v3)
* After every attack the flow taps the gold bar, reads the pop-up's **Max** and the amount you have, then the same for elixir.
  Equal (have >= Max) means full, and the wall steps start. Otherwise the flow ends.
* The pop-up sits on a light panel, so its number is read with `"strict": true` (only pure-white pixels count).
* Wall upgrade: the list is scrolled back to the top, then wall cards #1 to #6 are tried in order; a card you cannot afford
  is skipped and the next one is tried; after every upgrade it starts again from the top. Gold keeps a 50 000 reserve
  (the *Compare* step before the gold CONFIRM; change `reserve` there).
* Upgrading from an older flows.json removes the old "Wall upgrade (Build list)" flow and any picture-triggered flow named
  like *storage* / *full*.
