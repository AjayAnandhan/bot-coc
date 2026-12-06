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
| Wall upgrade | Every 3 attacks | **disabled** until you add its pictures |

## Starts
Repeat in a loop · Every N attacks · Every N minutes · When a picture appears · When the screen is
unknown · Only when I run it (use **▶ Run once** to test a flow).

## Steps
Tap a button · Scroll until found · Check resources (can I afford it?) · Wait · Swipe · Press Back ·
Jump to a step · Run another flow · Built-in routine · Stop the bot.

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

## Wall upgrade example
Open upgrade list → scroll to the *Wall* name and tap it → *Check resources* for Gold and Elixir (reads cost and what you
have, taps the first one you can afford) → Confirm → jump back to step 1. When you can afford neither, the flow ends and
attacking resumes.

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
