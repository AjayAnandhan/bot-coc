"""Automations: runs the flows built on the Automations page (steps with images, branches, repeats).

The attack loop of bot_coc.py keeps running as before. Between two attacks it asks `Flux.apres_attaque()`
whether a flow has to start (a storage is full, every N minutes...), and when the screen is not recognised
it asks `Flux.ecran_inconnu()`. A flow can also be started alone from the app (`--flux-seul ID`).

Every line the engine prints starts with "[flow]" so the app can show them in its log panel (last 100).
Stopping works as everywhere in the bot: SIGTERM raises KeyboardInterrupt, which is never caught here.
"""
import base64
import json
import shutil
import time
from pathlib import Path
from urllib.parse import unquote, urlparse

import cv2
import numpy as np

SCALES = (1.0, 0.93, 1.07, 0.86, 1.15, 0.8, 1.25)
MAX_STEPS = 400            # steps in one run: a flow that loops through its links is stopped
RED_SHARE_MAX = 0.50       # a price whose text is more than half red is "not enough" (white text ~0-35 %, red text 70-100 %)
LEFT_OF_BAR = 5.2          # where the amount is written left of the icon of a resource bar, in widths of that icon
SAMPLES = {"gold": "flows/hud_coin", "elixir": "flows/hud_drop"}
LECTEUR = None             # bot_coc, set by it: reads the digits (lire_nombre_droite)
# where the build list keeps a row's price, as fractions of the screen (the list sits at the right edge)
PRIX_X0, ICONE_X0, ICONE_X1, PRIX_DY0, PRIX_DY1 = 0.80, 0.94, 0.975, 0.012, 0.058


class Hit:
    __slots__ = ("x", "y", "w", "h", "score")

    def __init__(self, x, y, w, h, score):
        self.x, self.y, self.w, self.h, self.score = int(x), int(y), int(w), int(h), float(score)

    @property
    def cx(self):
        return self.x + self.w // 2

    @property
    def cy(self):
        return self.y + self.h // 2

    def __repr__(self):
        return f"Hit({self.x},{self.y} {self.w}x{self.h} {self.score:.2f})"


# ─── vision (pure functions on BGR images) ───────────────────────────────────

def zone_px(img, zone):
    h, w = img.shape[:2]
    x0, y0, x1, y1 = zone
    return int(w * x0 / 100), int(h * y0 / 100), int(w * x1 / 100), int(h * y1 / 100)


def find_all(img, tpl, scale_hint, zone=(0, 0, 100, 100), minimum=0.8, colour_tol=60):
    """Every place of `img` (inside the zone, in %) that looks like `tpl`, best first.
    `scale_hint`: size of the template on this screen compared to the template file."""
    x0, y0, x1, y1 = zone_px(img, zone)
    sub = img[y0:y1, x0:x1]
    if sub.size == 0 or tpl is None:
        return []
    red = 0.5 if (x1 - x0) > 700 else 1.0              # half resolution on big zones: faster, as the bot does
    g = cv2.cvtColor(sub, cv2.COLOR_BGR2GRAY)
    t0 = cv2.cvtColor(tpl, cv2.COLOR_BGR2GRAY)
    if red != 1.0:
        g = cv2.resize(g, None, fx=red, fy=red, interpolation=cv2.INTER_AREA)
    best = None
    for k in SCALES:
        e = scale_hint * k * red
        t = cv2.resize(t0, None, fx=e, fy=e, interpolation=cv2.INTER_AREA if e < 1 else cv2.INTER_LINEAR)
        if min(t.shape[:2]) < 6 or t.shape[0] > g.shape[0] or t.shape[1] > g.shape[1]:
            continue
        r = cv2.matchTemplate(g, t, cv2.TM_CCOEFF_NORMED)
        mv = float(r.max())
        if best is None or mv > best[0]:
            best = (mv, r, t.shape[1], t.shape[0])
    if best is None or best[0] < minimum:
        return []
    _, r, tw, th = best
    r = r.copy()
    couleur = tpl.reshape(-1, 3).mean(axis=0)
    hits = []
    for _ in range(12):
        _, mv, _, loc = cv2.minMaxLoc(r)
        if mv < minimum:
            break
        px, py = loc
        cv2.rectangle(r, (max(0, px - tw // 2), max(0, py - th // 2)), (px + tw // 2, py + th // 2), -1.0, -1)
        X, Y, W, H = int(px / red) + x0, int(py / red) + y0, int(tw / red), int(th / red)
        zone_img = img[Y:Y + H, X:X + W]
        if zone_img.size and np.abs(zone_img.reshape(-1, 3).mean(axis=0) - couleur).max() > colour_tol:
            continue                                       # same shape, other colours (gold coin vs elixir drop)
        hits.append(Hit(X, Y, W, H, mv))
    return hits


def price_state(img, x0, y0, x1, y1):
    """(white pixels, red pixels, red share) of a price text: white = enough resources, red = not enough."""
    x0, y0, x1, y1 = max(0, int(x0)), max(0, int(y0)), min(img.shape[1], int(x1)), min(img.shape[0], int(y1))
    if x1 <= x0 or y1 <= y0:
        return 0, 0, None
    r = img[y0:y1, x0:x1].astype(int)
    B, G, R = r[..., 0], r[..., 1], r[..., 2]
    white = int(((B >= 200) & (G >= 200) & (R >= 200)).sum())
    red = int(((R >= 170) & (R - np.maximum(G, B) >= 45)).sum())
    total = white + red
    area = (x1 - x0) * (y1 - y0)
    if total < max(8, area * 0.008):
        return white, red, None                            # no text found there
    return white, red, red / total


def bright_pixels(img, x0, y0, x1, y1, level):
    x0, y0, x1, y1 = max(0, int(x0)), max(0, int(y0)), min(img.shape[1], int(x1)), min(img.shape[0], int(y1))
    if x1 <= x0 or y1 <= y0:
        return 0.0
    g = cv2.cvtColor(img[y0:y1, x0:x1], cv2.COLOR_BGR2GRAY)
    return float((g >= level * 2.55).mean())


def lire_hud(img, hit):
    """The amount written left of the icon of a resource bar (white digits, right-aligned), or None."""
    roi = img[hit.y:hit.y + hit.h, max(0, int(hit.x - LEFT_OF_BAR * hit.w)):hit.x]
    return LECTEUR.lire_nombre_droite(roi, 0.55 * hit.h, 165) if LECTEUR and roi.size else None


def panneau_ouvert(img, hit):
    """True when the beige panel that opens under a bar is on the screen (about 47 % of the strip under the bar is
    beige with the pop-up open, 0 without it)."""
    y0, y1 = int(hit.y + 0.6 * hit.h), int(hit.y + 1.85 * hit.h)
    roi = img[max(0, y0):y1, max(0, int(hit.x - LEFT_OF_BAR * hit.w)):hit.x]
    if not roi.size:
        return False
    hsv = cv2.cvtColor(roi, cv2.COLOR_BGR2HSV)
    beige = ((hsv[..., 0] >= 12) & (hsv[..., 0] <= 28) & (hsv[..., 1] >= 15) & (hsv[..., 1] <= 95)
             & (hsv[..., 2] >= 190) & (hsv[..., 2] <= 235))
    return float(beige.mean()) >= 0.25


def lire_max(img, hit):
    """The \"Max\" line of the pop-up that opens under a bar when it is tapped: white digits on a beige panel; None
    when the panel is not open (what is written there is then another line, the elixir bar for instance)."""
    if not panneau_ouvert(img, hit):
        return None
    y0, y1 = int(hit.y + 0.6 * hit.h), int(hit.y + 1.85 * hit.h)
    roi = img[max(0, y0):y1, max(0, int(hit.x - LEFT_OF_BAR * hit.w)):hit.x]
    return LECTEUR.lire_nombre_droite(roi, 0.55 * hit.h, 238) if LECTEUR else None


def cout_ligne(img, hit):
    """Price of a build-list row (label found at hit): (cost, currency: 1 gold, 2 elixir, 0 unknown) or None."""
    h, w = img.shape[:2]
    cy = int(hit.y + hit.h / 2)
    y0, y1 = cy + int(PRIX_DY0 * h), cy + int(PRIX_DY1 * h)
    ix0, ix1 = int(ICONE_X0 * w), int(ICONE_X1 * w)
    zone = img[max(0, y0):y1, ix0:ix1].astype(int)
    if zone.size == 0:
        return None
    B, G, R = zone[..., 0], zone[..., 1], zone[..., 2]
    or_ = (R >= 200) & (G >= 150) & (B <= 90)
    elixir = (R >= 150) & (B >= 150) & (G <= 120) & (R - G >= 50)
    mini = max(6, int(0.00002 * w * h))
    nb_or, nb_el = int(or_.sum()), int(elixir.sum())
    monnaie = 1 if nb_or >= mini and nb_or > nb_el else 2 if nb_el >= mini and nb_el > nb_or else 0
    cols = np.flatnonzero((or_ | elixir).any(axis=0))
    gauche = ix0 + int(cols[0]) if len(cols) else ix0
    px1 = min(ix0, max(ix0 - int(0.01 * w), gauche - 2))
    roi = img[max(0, y0):y1, int(PRIX_X0 * w):px1]
    cout = LECTEUR.lire_nombre_droite(roi, 0.8 * hit.h, 165) if LECTEUR and roi.size else None
    return None if cout is None else (cout, monnaie)


def image_ligne(img, hit):
    """A small grey picture of a build-list row, to recognise the same row after the list moved."""
    h, w = img.shape[:2]
    cy = int(hit.y + hit.h / 2)
    zone = img[max(0, cy - int(0.03 * h)):cy + int(0.06 * h), int(0.76 * w):int(0.975 * w)]
    return cv2.resize(cv2.cvtColor(zone, cv2.COLOR_BGR2GRAY), (40, 10), interpolation=cv2.INTER_AREA).astype(int)


def meme_ligne(a, b):
    """Two captures of the same row (the highlight of a tapped row differs a little) are close; two rows are not."""
    return a is not None and b is not None and a.shape == b.shape and float(np.abs(a - b).mean()) < 14


def screens_differ(a, b, zone):
    x0, y0, x1, y1 = zone_px(a, zone)
    ga = cv2.resize(cv2.cvtColor(a[y0:y1, x0:x1], cv2.COLOR_BGR2GRAY), (48, 48), interpolation=cv2.INTER_AREA)
    gb = cv2.resize(cv2.cvtColor(b[y0:y1, x0:x1], cv2.COLOR_BGR2GRAY), (48, 48), interpolation=cv2.INTER_AREA)
    return float(np.abs(ga.astype(int) - gb.astype(int)).mean()) > 2.5


# ─── the engine ──────────────────────────────────────────────────────────────

def decode_flux(b64):
    """The app sends the flows as base64 of the JSON text."""
    data = json.loads(base64.b64decode(b64).decode("utf-8"))
    return data["flows"] if isinstance(data, dict) else data


class Flux:
    def __init__(self, flows, templates, say=print, nuit=False):
        self.flows = [f for f in flows if isinstance(f, dict)]
        self.templates = Path(templates)
        self.say_out = say
        self.nuit = nuit
        self.cache = {}
        self.dernier = {}                  # flow id -> when it last finished (cooldown)
        self.depart = {}                   # flow id -> when it last started
        self.sans_barre = 0.0
        self.t_inconnu = 0.0
        self.deja_dit = False
        self.essayees = []                 # pictures of the list rows tapped during this run of the flow
        self.monnaie_ligne = 0             # currency of the row tapped last: 1 gold, 2 elixir, 0 unknown
        self.flux_en_cours = {}
        self.dits = set()
        self.repos_dit = False
        self.stop_demande = False          # a flow finished with "stop the bot"
        self.force_attaque = False         # a built-in attack flow started by hand ignores its Enabled switch

    # --- helpers
    def dire(self, message):
        self.say_out("[flow] " + message)

    def flux(self, id_):
        for f in self.flows:
            if f.get("id") == id_:
                return f
        return None

    def image(self, im):
        """(BGR image or None, scale hint) of the image of a step."""
        if not im or im.get("kind") in (None, "none"):
            return None, 1.0
        ref = im.get("ref", "")
        cle = (im.get("kind"), ref)
        if cle not in self.cache:
            if im["kind"] == "builtin":
                chemin = self.templates / (ref + ".png")
            else:
                chemin = Path(unquote(urlparse(ref).path)) if ref.startswith("file:") else Path(ref)
            self.cache[cle] = cv2.imread(str(chemin)) if chemin.is_file() else None
        return self.cache[cle], im

    def echelle(self, tpl_info, img):
        src = tpl_info.get("srcH", 0) if isinstance(tpl_info, dict) else 0
        return img.shape[0] / src if src else 1.0

    def chercher(self, tel, s, minimum=None):
        tpl, info = self.image(s.get("image"))
        if tpl is None:
            return None, []
        ecran = tel.capture()
        img = ecran.img
        hits = find_all(img, tpl, self.echelle(info, img), s.get("zone", [0, 0, 100, 100]),
                        minimum if minimum is not None else s.get("match", 0.8))
        return img, hits

    def attendre(self, tel, s):
        """Looks for the image of the step for up to `timeout` seconds (once at least). (img, hits)."""
        fin = time.time() + float(s.get("timeout", 10))
        while True:
            img, hits = self.chercher(tel, s)
            if hits or time.time() >= fin:
                return img, hits
            time.sleep(0.35)

    @staticmethod
    def choisir(hits, pick):
        if not hits:
            return None
        if pick == "top":
            return min(hits, key=lambda h: (h.y, -h.score))
        if pick == "bottom":
            return max(hits, key=lambda h: (h.y, h.score))
        if pick == "left":
            return min(hits, key=lambda h: (h.x, -h.score))
        if pick == "right":
            return max(hits, key=lambda h: (h.x, h.score))
        return max(hits, key=lambda h: h.score)

    def prix_ligne(self, img, hit, s):
        """The cost text of a list row sits right of / under the row label."""
        return price_state(img, hit.x + 0.9 * hit.w, hit.y + 0.95 * hit.h, hit.x + 6.0 * hit.w, hit.y + 2.15 * hit.h)

    # --- running a flow
    def lancer(self, tel, flow, raison="manual", profondeur=0):
        nom = flow.get("name", "?")
        self.dire(f"start: {nom} ({raison})")
        t0 = time.time()
        self.depart[flow["id"]] = t0
        rep = flow.get("repeat", {})
        mode, n = rep.get("mode", "once"), int(rep.get("count", 1))
        maxi = float(flow.get("maxMinutes", 0)) * 60
        fois, res = 0, "success"
        while True:
            res = self.une_fois(tel, flow, profondeur, t0, maxi)
            fois += 1
            if res != "success" or mode in ("once", "bot_attacks"):
                break
            if mode == "count" and fois >= n:
                break
            if maxi and time.time() - t0 > maxi:
                self.dire(f"time limit reached ({flow.get('maxMinutes')} min)")
                break
        self.dernier[flow["id"]] = time.time()
        self.dire(f"end: {nom}: {res} after {fois} run(s), {time.time() - t0:.0f} s")
        return res

    def une_fois(self, tel, flow, profondeur, t0, maxi):
        steps = flow.get("steps", [])
        self.flux_en_cours = flow
        self.essayees = []
        self.dits = set()
        self.monnaie_ligne = 0
        index = {s["id"]: i for i, s in enumerate(steps)}
        i, faits = 0, 0
        while i < len(steps):
            s = steps[i]
            if not s.get("enabled", True):
                i += 1
                continue
            faits += 1
            if faits > MAX_STEPS:
                self.dire("too many steps in one run (a loop?): stopped")
                return "fail"
            if maxi and time.time() - t0 > maxi:
                self.dire(f"time limit reached ({flow.get('maxMinutes')} min)")
                return "fail"
            ok = self.etape(tel, flow, s, i, len(steps), profondeur)
            if isinstance(ok, tuple):                      # an "end" step
                return ok[1]
            time.sleep(max(0, s.get("waitAfter", 0)) / 1000.0)
            cible = s.get("ok", "next") if ok else s.get("fail", "stop")
            if cible == "next":
                i += 1
            elif cible == "stop":
                return "success" if ok else "fail"
            elif cible.startswith("step:") and cible[5:] in index:
                i = index[cible[5:]]
            elif cible.startswith("flow:"):
                autre = self.flux(cible[5:])
                if autre is not None and profondeur < 4:
                    self.lancer(tel, autre, f"from {flow.get('name')}", profondeur + 1)
                i += 1
            else:
                i += 1
        return "success"

    def etape(self, tel, flow, s, i, n, profondeur):
        """Does one step; True / False for its outcome, ("end", result) for an end step."""
        a = s.get("action")
        entete = f"{flow.get('name')} {i + 1}/{n} \"{s.get('name')}\""
        try:
            if a == "tap_image":
                img, hits = self.attendre(tel, s)
                h = self.choisir(hits, s.get("pick", "best"))
                if h is None:
                    self.dire(f"{entete}: image not found")
                    return False
                x = h.cx + s.get("offX", 0) * h.w
                y = h.cy + s.get("offY", 0) * h.w
                tel.toucher((int(x), int(y)))
                self.dire(f"{entete}: tapped ({int(x)}, {int(y)}) score {h.score:.2f}")
                return True
            if a in ("wait_image", "if_image"):
                img, hits = self.attendre(tel, s)
                self.dire(f"{entete}: image {'found' if hits else 'not found'}")
                return bool(hits)
            if a == "scroll_find":
                return self.defiler(tel, s, entete)
            if a == "scroll_top":
                return self.remonter(tel, s, entete)
            if a == "check_amount":
                return self.verifier(tel, s, entete)
            if a == "tap_point":
                w, h = tel.taille()
                x, y = int(w * s.get("x", 50) / 100), int(h * s.get("y", 50) / 100)
                tel.toucher((x, y))
                self.dire(f"{entete}: tapped ({x}, {y})")
                return True
            if a == "swipe":
                w, h = tel.taille()
                tel.glisser(w * s.get("x", 50) / 100, h * s.get("y", 50) / 100, w * s.get("x2", 50) / 100,
                            h * s.get("y2", 30) / 100, int(s.get("swipeMs", 400)))
                self.dire(f"{entete}: swiped")
                return True
            if a == "wait":
                time.sleep(float(s.get("seconds", 1)))
                self.dire(f"{entete}: waited {s.get('seconds', 1)} s")
                return True
            if a == "back":
                tel.shell("input keyevent KEYCODE_BACK")
                self.dire(f"{entete}: Back key")
                return True
            if a == "run_flow":
                autre = self.flux(s.get("flow", ""))
                if autre is None or profondeur >= 4:
                    self.dire(f"{entete}: no flow to run")
                    return False
                return self.lancer(tel, autre, f"from {flow.get('name')}", profondeur + 1) in ("success", "done")
            if a == "builtin":
                self.dire(f"{entete}: built-in routine, only available in the attack loop (skipped)")
                return True
            if a == "end":
                res = s.get("result", "success")
                self.dire(f"{entete}: finished ({res})")
                return ("end", res)
        except (KeyboardInterrupt, SystemExit):
            raise
        except Exception as e:                             # a bad step must not stop the whole bot
            self.dire(f"{entete}: error {type(e).__name__}: {e}")
            return False
        self.dire(f"{entete}: unknown action {a}")
        return False

    def defiler(self, tel, s, entete):
        """Scroll until the image is found (and, if asked, its price is not red); then tap it if asked."""
        tpl, info = self.image(s.get("image"))
        if tpl is None:
            self.dire(f"{entete}: no image")
            return False
        w, h = tel.taille()
        sens = s.get("direction", "down")
        long = s.get("scrollPct", 30) / 100.0
        ax, ay = s.get("areaX", 50) / 100.0, s.get("areaY", 50) / 100.0
        maxi = int(s.get("maxScrolls", 12))
        zone = s.get("zone", [0, 0, 100, 100])

        self.deja_dit = False

        def trouver():
            ecran = tel.capture()
            img = ecran.img
            hits = find_all(img, tpl, self.echelle(info, img), zone, s.get("match", 0.8))
            if s.get("skipTried") and self.essayees:
                hits = [hh for hh in hits if not any(meme_ligne(image_ligne(img, hh), t) for t in self.essayees)]
            if s.get("affordableOnly"):
                garde = int(self.flux_en_cours.get("keepGold", 0) or 0)
                or_dispo = None
                bons = []
                for hh in hits:
                    _, _, part = self.prix_ligne(img, hh, s)
                    if part is None or part > RED_SHARE_MAX:
                        continue
                    if garde > 0:
                        c = cout_ligne(img, hh)
                        if c is None or c[1] != 2:              # gold, or not sure: the reserve must be proved
                            if or_dispo is None:
                                or_dispo = self.solde(tel, "gold", img)
                            if c is None or c[0] <= 0 or or_dispo is None:
                                self.dire_une_fois(f"{entete}: a row's gold price or the gold amount is unreadable, row left alone")
                                continue
                            if or_dispo - c[0] < garde:
                                self.dire_une_fois(f"{entete}: row costing {c[0]} gold skipped ({or_dispo} gold in the bank, {garde} must stay)")
                                continue
                    bons.append(hh)
                if hits and not bons and not self.deja_dit:
                    self.dire(f"{entete}: {len(hits)} row(s) seen, none usable")
                    self.deja_dit = True
                hits = bons
            return img, self.choisir(hits, s.get("pick", "best"))

        def glisser(vers_fin):
            x1 = x2 = w * ax
            y1 = y2 = h * ay
            if sens in ("down", "up"):
                sgn = 1 if (sens == "down") == vers_fin else -1
                y1, y2 = h * (ay + sgn * long / 2), h * (ay - sgn * long / 2)
            else:
                sgn = 1 if (sens == "right") == vers_fin else -1
                x1, x2 = w * (ax + sgn * long / 2), w * (ax - sgn * long / 2)
            avant = tel.capture().img
            tel.glisser(x1, y1, x2, y2, 450, 0.35)
            time.sleep(0.5)
            apres = tel.capture().img
            return screens_differ(avant, apres, zone)

        img, h0 = trouver()
        n = 0
        for vers_fin in (True, False):                      # first the chosen way, then back the other way
            while h0 is None and n < maxi * 2:
                n += 1
                if not glisser(vers_fin):
                    break                                   # the list does not move any more: end reached
                img, h0 = trouver()
            if h0 is not None:
                break
        if h0 is None:
            self.dire(f"{entete}: not found after {n} scroll(s)")
            return False
        self.dire(f"{entete}: found after {n} scroll(s) at ({h0.cx}, {h0.cy}) score {h0.score:.2f}")
        if s.get("affordableOnly") or s.get("skipTried"):
            img = tel.capture().img
            c = cout_ligne(img, h0)
            self.monnaie_ligne = c[1] if c else 0
            self.essayees.append(image_ligne(img, h0))
        if s.get("tapFound"):
            tel.toucher((h0.cx, h0.cy))
            self.dire(f"{entete}: tapped it")
        return True

    def dire_une_fois(self, ligne):
        if ligne not in self.dits:
            self.dits.add(ligne)
            self.dire(ligne)

    def remonter(self, tel, s, entete):
        """Swipes the list back to its very top (stops when the screen no longer moves)."""
        w, h = tel.taille()
        long = s.get("scrollPct", 30) / 100.0
        ax, ay = s.get("areaX", 50) / 100.0, s.get("areaY", 50) / 100.0
        zone = s.get("zone", [0, 0, 100, 100])
        vertical = s.get("direction", "down") not in ("left", "right")
        n = 0
        while n < int(s.get("maxScrolls", 12)) * 4:
            n += 1
            avant = tel.capture().img
            if vertical:
                tel.glisser(w * ax, h * (ay - long / 2), w * ax, h * (ay + long / 2), 300, 0.35)
            else:
                tel.glisser(w * (ax - long / 2), h * ay, w * (ax + long / 2), h * ay, 300, 0.35)
            time.sleep(0.5)
            if not screens_differ(avant, tel.capture().img, zone):
                break
        self.dire(f"{entete}: back at the top after {n} swipe(s)")
        return True

    def solde(self, tel, ressource, img=None):
        """The amount of gold or elixir written in the bar at the top right, or None."""
        img, h = self.trouver_icone(tel, ressource, img)
        return lire_hud(img, h) if h is not None else None

    def verifier(self, tel, s, entete):
        """check_amount: finds the icon next to a price, then looks whether the price text is white or red."""
        nom = s.get("resource", "gold")
        if s.get("requireRow"):                          # only the currency of the row that was tapped
            voulu = {"gold": 1, "elixir": 2}.get(nom, -1)
            if self.monnaie_ligne != voulu:
                self.dire(f"{entete}: the row tapped is not paid in {nom}, skipped")
                return False
        img, hits = self.attendre(tel, s)
        h = self.choisir(hits, s.get("pick", "best"))
        if h is None:
            self.dire(f"{entete}: image not found, taken as not enough")
            return False
        x0, y0 = h.x - s.get("textSpan", 5.2) * h.w, h.y
        if s.get("method") == "brightness":
            part = bright_pixels(img, x0, y0, h.x, h.y + h.h, s.get("brightness", 55))
            ok = part >= 0.03
            self.dire(f"{entete}: {nom} brightness {part * 100:.1f}% -> {'enough' if ok else 'not enough'}")
            return ok
        blanc, rouge, part = price_state(img, x0, y0, h.x, h.y + h.h)
        if part is None:
            self.dire(f"{entete}: {nom} price not readable, taken as not enough")
            return False
        ok = part <= RED_SHARE_MAX
        self.dire(f"{entete}: {nom} price {'white' if ok else 'red'} ({part * 100:.0f}% red, {blanc} white / {rouge} red px) -> {'enough' if ok else 'not enough'}")
        return ok

    # --- the buttons of the built-in attack flows
    def synchroniser_boutons(self):
        """A button image changed on a step of a built-in flow becomes the file the attack loop looks for
        (templates/KEY.png, the original kept as KEY.orig.png); a step put back to its original gets it back."""
        for f in self.flows:
            if not f.get("builtin"):
                continue
            for s in f.get("steps", []):
                cle = s.get("key") or ""
                if not cle:
                    continue
                im = s.get("image") or {}
                dest, sauve = self.templates / (cle + ".png"), self.templates / (cle + ".orig.png")
                try:
                    if im.get("kind") == "file":
                        ref = im.get("ref", "")
                        src = Path(unquote(urlparse(ref).path)) if ref.startswith("file:") else Path(ref)
                        if not src.is_file():
                            self.dire(f"button image of \"{cle}\" not found: {src}")
                            continue
                        if dest.is_file() and not sauve.exists():
                            shutil.copyfile(dest, sauve)
                        if not dest.is_file() or dest.read_bytes() != src.read_bytes():
                            dest.parent.mkdir(parents=True, exist_ok=True)
                            shutil.copyfile(src, dest)
                            self.dire(f"button \"{cle}\" now uses {src.name}")
                    elif sauve.exists():
                        shutil.copyfile(sauve, dest)
                        sauve.unlink()
                        self.dire(f"button \"{cle}\" back to the original image")
                except OSError as e:
                    self.dire(f"button \"{cle}\": {e}")

    # --- attack on/off (the Enabled switch of the two built-in attack flows)
    def attaque_active(self, nuit):
        if self.force_attaque:
            return True
        f = self.flux("night-attack" if nuit else "home-attack")
        return f is None or f.get("enabled", True)

    def repos(self, tel):
        """The attack flow is switched off: only the automations run (checks the triggers every 10 s)."""
        if not self.repos_dit:
            self.dire("attack flow is switched off: only the automations run")
            self.repos_dit = True
        self.apres_attaque(tel)
        time.sleep(10)

    # --- triggers
    def village_ok(self, flow):
        v = flow.get("village", "any")
        return v == "any" or (v == "builder") == bool(self.nuit)

    def fermer_panneau(self, tel, h):
        """Waits for a panel left open by an earlier tap to go away by itself (a few seconds); taps the bar once if it stays."""
        img = tel.capture().img
        for _ in range(3):
            if not panneau_ouvert(img, h):
                return img
            time.sleep(1.0)
            img = tel.capture().img
        if panneau_ouvert(img, h):
            tel.toucher((int(h.x - 2.0 * h.w), int(h.y + h.h / 2)))
            time.sleep(0.7)
            img = tel.capture().img
        return img

    def trouver_icone(self, tel, ressource, img=None):
        tpl = cv2.imread(str(self.templates / (SAMPLES[ressource] + ".png")))
        if tpl is None:
            return None, None
        img = tel.capture().img if img is None else img
        hits = find_all(img, tpl, img.shape[0] / 592.0, (50, 0, 100, 30), 0.72)
        return img, (hits[0] if hits else None)

    def stockage(self, tel, ressource):
        """Taps the resource bar and reads what the game shows: (amount in the bar, capacity = the "Max" of the pop-up),
        or None when the bar or the pop-up cannot be read."""
        img, h = self.trouver_icone(tel, ressource)
        if h is None:
            return None
        if panneau_ouvert(img, h):                       # the panel of the other bar still covers the amount
            img = self.fermer_panneau(tel, h)
            img, h = self.trouver_icone(tel, ressource, img)
            if h is None:
                return None
        montant = lire_hud(img, h)
        if montant is None:
            return None
        tel.toucher((int(h.x - 2.0 * h.w), int(h.y + h.h / 2)))        # the bar opens a small panel: Max, production, treasury
        time.sleep(0.9)
        maxi = lire_max(tel.capture().img, h)
        self.fermer_panneau(tel, h)
        if maxi is None or maxi < montant:                              # misread (the amount cannot be above the capacity)
            return None
        return montant, maxi

    def apres_attaque(self, tel):
        """Called between two attacks, in the village. Starts the flows whose trigger is true."""
        maintenant = time.time()
        for f in list(self.flows):
            if not f.get("enabled", True) or not self.village_ok(f):
                continue
            t = f.get("trigger", {})
            kind = t.get("type")
            if kind not in ("storage_full", "interval"):
                continue
            attente = float(f.get("cooldown", 0)) * 60 if kind == "storage_full" else max(60.0, float(t.get("minutes", 30)) * 60)
            dernier = self.dernier.get(f["id"])
            if dernier is not None and maintenant - dernier < attente:
                continue
            raison = None
            if kind == "storage_full":
                for r in t.get("resources", []):
                    if r not in SAMPLES:
                        continue
                    st = self.stockage(tel, r)
                    if st is None or st[1] <= 0:
                        self.dire(f"{r} storage: amount or capacity not readable")
                        continue
                    self.dire(f"{r} storage: {st[0]:,} / {st[1]:,}")
                    if st[0] >= st[1]:
                        raison = f"{r} storage full"
                        break
            else:
                raison = f"every {t.get('minutes', 30)} min"
            if raison:
                self.lancer_et_suites(tel, f, raison)

    def lancer_et_suites(self, tel, f, raison):
        self.lancer(tel, f, raison)
        if self.suite(tel, f, {f["id"]}) == "stop":
            self.stop_demande = True
            self.dire(f"stopping the bot (flow \"{f.get('name')}\" is set to stop when finished)")

    # --- what comes after a flow
    @staticmethod
    def est_attaque(f):
        return f is not None and f.get("id") in ("home-attack", "night-attack")

    def suite(self, tel, f, faits, profondeur=0):
        """Runs what follows a flow that has just ended: the flows set to follow it, then the flow named in
        "When it is finished". Returns "resume" (back to attacking) or "stop" (stop the bot).
        `faits` keeps a flow from running twice when it is both a follower and the named flow."""
        fin = f.get("onFinish") or ("stop" if self.est_attaque(f) else "resume")
        decision = "stop" if fin == "stop" else "resume"
        if profondeur >= 4:
            return decision
        for g in self.flows:
            t = g.get("trigger", {})
            if (g.get("enabled", True) and t.get("type") == "after_flow" and t.get("flow") == f["id"]
                    and self.village_ok(g) and not self.est_attaque(g) and g["id"] not in faits):
                faits.add(g["id"])
                self.lancer(tel, g, f"after {f.get('name')}", profondeur + 1)
                if self.suite(tel, g, faits, profondeur + 1) == "stop":
                    decision = "stop"
        if fin.startswith("flow:"):
            cible = self.flux(fin[5:])
            if cible is not None and not self.est_attaque(cible) and cible["id"] not in faits:
                faits.add(cible["id"])
                self.lancer(tel, cible, f"after {f.get('name')}", profondeur + 1)
                decision = self.suite(tel, cible, faits, profondeur + 1)
        return decision                    # a built-in attack flow as target means "go back to attacking"

    # --- the batches of attacks
    def taille_lot(self, nuit, defaut):
        """How many attacks make one run of the built-in attack flow (0 = no limit): its Repeat setting."""
        f = self.flux("night-attack" if nuit else "home-attack")
        rep = (f or {}).get("repeat", {})
        mode = rep.get("mode", "bot_attacks") if f else "bot_attacks"
        if mode == "once":
            return 1
        if mode == "count":
            return max(1, int(rep.get("count", 1)))
        if mode in ("forever", "until_fail"):
            return 0
        return defaut                      # follow the attack count of the Bot page

    def apres_lot(self, tel, nuit):
        """A batch of attacks is done: runs what follows. True = attack again, False = stop the bot."""
        a = self.flux("night-attack" if nuit else "home-attack")
        if a is None:
            return False
        self.dire(f"end: {a.get('name')} (attacks done)")
        encore = self.suite(tel, a, {a["id"]}) == "resume" and not self.stop_demande
        if encore:
            self.dire("back to attacking")
        return encore

    def ecran_inconnu(self, tel):
        """The screen is not recognised: runs the flows made for that. True if one of them ran."""
        if time.time() - self.t_inconnu < 60:
            return False
        ran = False
        for f in self.flows:
            t = f.get("trigger", {})
            if f.get("enabled", True) and t.get("type") == "unknown_screen" and self.village_ok(f):
                self.t_inconnu = time.time()
                self.lancer(tel, f, "unknown screen")
                ran = True
        return ran

    def seul(self, tel, id_):
        f = self.flux(id_)
        if f is None:
            self.dire(f"no flow with id {id_}")
            return "fail"
        return self.lancer(tel, f, "started by hand")
