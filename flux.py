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

import lecture

SCALES = (1.0, 0.93, 1.07, 0.86, 1.15, 0.8, 1.25)
MAX_STEPS = 400            # steps in one run: a flow that loops through its links is stopped
RED_SHARE_MAX = 0.50       # a price whose text is more than half red is "not enough" (white text ~0-35 %, red text 70-100 %)
CAPACITY_MAX_AGE = 3600    # a storage capacity read in the game stays valid this long (seconds)
CAPACITY_SKIP = 0.90       # below this share of the known capacity, the storage cannot be full: no need to tap the bar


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
        self.derniere_ligne = None         # y of the list row tapped last (to continue below it)
        self.flow_actuel = None            # the flow being run (its goldReserve is read by the steps)
        self.prix_courant = None           # price of the list row picked last, read on the screen (None = unknown)
        self.montants_courants = {}        # gold / elixir read on the HUD when that row was picked
        self.capacite = {}                 # resource -> (capacity read in the game, when)
        self.pleins = set()                # the resources found full by the last storage check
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

    # --- numbers read on the screen (amounts, prices)
    def glyphes_dir(self):
        return self.templates / "glyphes"

    def reserve(self):
        """Gold the flow being run must never spend (its \"goldReserve\" setting)."""
        try:
            return max(0, int((self.flow_actuel or {}).get("goldReserve", 0)))
        except (TypeError, ValueError):
            return 0

    def lire_montants(self, img):
        """{'gold': n, 'elixir': n} shown on the HUD of this frame (a resource that cannot be read is missing)."""
        res = {}
        for cle, ic in lecture.icones_ressources(img).items():
            v = lecture.lire_montant(img, ic, self.glyphes_dir())
            if v is not None:
                res[cle] = v
        return res

    @staticmethod
    def peut_payer(prix, montants, reserve):
        """(with gold, with elixir): gold must keep `reserve` after paying, elixir has no reserve."""
        g, e = montants.get("gold"), montants.get("elixir")
        return (g is not None and g - prix >= reserve), (e is not None and e >= prix)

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
        self.derniere_ligne = None
        self.flow_actuel = flow
        self.prix_courant, self.montants_courants = None, {}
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
        infos = {}                                           # row position -> (price, HUD amounts) read for it

        def trouver():
            ecran = tel.capture()
            img = ecran.img
            hits = find_all(img, tpl, self.echelle(info, img), zone, s.get("match", 0.8))
            if s.get("affordableOnly"):
                montants = self.lire_montants(img)
                reserve = self.reserve()
                bons = []
                for hh in hits:
                    prix, _ = lecture.lire_prix_ligne(img, hh, self.glyphes_dir())
                    if prix is not None and prix % 1000:
                        prix = None                          # a misread: prices are round numbers
                    if prix is not None and montants:        # decided on the numbers
                        g_ok, e_ok = self.peut_payer(prix, montants, reserve)
                        ok = g_ok or e_ok
                    else:                                    # numbers unreadable: the colour of the price
                        _, _, part = self.prix_ligne(img, hh, s)
                        ok = part is not None and part <= RED_SHARE_MAX
                    infos[(hh.x, hh.y)] = (prix, montants)
                    if ok:
                        bons.append(hh)
                if hits and not bons and not self.deja_dit:
                    self.dire(f"{entete}: {len(hits)} row(s) seen, none affordable")
                    self.deja_dit = True
                hits = bons
            if s.get("afterLast") and self.derniere_ligne is not None:      # only the rows below the one tried before
                hits = [hh for hh in hits if hh.cy > self.derniere_ligne + 0.4 * hh.h]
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
        self.derniere_ligne = h0.cy
        if s.get("affordableOnly"):
            self.prix_courant, self.montants_courants = infos.get((h0.x, h0.y), (None, {}))
            m = self.montants_courants
            self.dire(f"{entete}: price {self.prix_courant if self.prix_courant is not None else '?'}, "
                      f"gold {m.get('gold', '?')}, elixir {m.get('elixir', '?')}, reserve {self.reserve()} gold")
        if s.get("tapFound"):
            tel.toucher((h0.cx, h0.cy))
            self.dire(f"{entete}: tapped it")
        return True

    def verifier(self, tel, s, entete):
        """check_amount. method "numbers": can the resource pay the price of the row picked (with the gold
        reserve)? "confirm_price": the price written on the Confirm button of the dialog, against the reserve.
        Otherwise the icon next to a price is found and the colour of its text (white / red) tells."""
        if s.get("method") == "numbers":
            return self.verifier_nombres(tel, s, entete)
        if s.get("method") == "confirm_price":
            return self.verifier_confirmation(tel, s, entete)
        return self.verifier_couleur(tel, s, entete)

    def verifier_nombres(self, tel, s, entete):
        nom = s.get("resource", "gold")
        mont = self.lire_montants(tel.capture().img) or self.montants_courants
        self.montants_courants = mont
        prix, reserve = self.prix_courant, (self.reserve() if nom == "gold" else 0)
        if mont.get(nom) is None or (nom == "gold" and reserve and mont.get("gold") is None):
            self.dire(f"{entete}: {nom} amount not readable -> not enough")
            return False
        if prix is None:                                     # price unknown: the colour decides, the dialog checks the reserve
            self.dire(f"{entete}: price not read, using the colour of the button")
            return self.verifier_couleur(tel, s, entete)
        ok = mont[nom] - prix >= reserve
        if nom == "gold" and ok and s.get("preferFull", True):
            e = mont.get("elixir")
            if "elixir" in self.pleins and "gold" not in self.pleins and e is not None and e >= prix:
                self.dire(f"{entete}: elixir is the full storage and can pay: elixir first")
                return False
        self.dire(f"{entete}: {nom} {mont[nom]:,} - price {prix:,} = {mont[nom] - prix:,} "
                  f"(keep {reserve:,}) -> {'enough' if ok else 'not enough'}")
        return ok

    def verifier_confirmation(self, tel, s, entete):
        img, hits = self.attendre(tel, s)
        h = self.choisir(hits, "best")
        if h is None:
            self.dire(f"{entete}: confirm button not found -> not confirmed")
            return False
        prix, monnaie = lecture.lire_prix_dialogue(img, h, self.glyphes_dir())
        if prix is not None and prix % 1000:
            prix = None
        if prix is None:
            prix = self.prix_courant
        reserve = self.reserve()
        if monnaie == "elixir" or reserve <= 0:
            self.dire(f"{entete}: dialog price {prix if prix is not None else '?'} in {monnaie or '?'} -> confirm")
            return True
        gold = self.montants_courants.get("gold")           # the dialog hides the HUD: the amount read before
        ok = prix is not None and gold is not None and gold - prix >= reserve
        self.dire(f"{entete}: dialog price {prix if prix is not None else '?'} in {monnaie or '?'}, gold "
                  f"{gold if gold is not None else '?'}, keep {reserve:,} -> {'confirm' if ok else 'REFUSED'}")
        return ok

    def verifier_couleur(self, tel, s, entete):
        img, hits = self.attendre(tel, s)
        h = self.choisir(hits, s.get("pick", "best"))
        if h is None:
            self.dire(f"{entete}: image not found, taken as not enough")
            return False
        x0, y0 = h.x - s.get("textSpan", 5.2) * h.w, h.y
        nom = s.get("resource", "gold")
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

    def stockage(self, tel, ressource, pourcent):
        """Is the storage of this resource full? The amount on the HUD is compared with the capacity the game
        shows (the "Max." line of the panel that opens when the bar is tapped). True / False, None when
        something could not be read."""
        glyphes = self.glyphes_dir()
        ic = None
        for essai in range(3):                               # the HUD can be hidden for a moment (animation, popup)
            img = tel.capture().img
            ic = lecture.icones_ressources(img).get(ressource)
            if ic is not None:
                break
            time.sleep(0.7)
        if ic is None:
            self.dire(f"{ressource}: resource bar not found on the screen (is the village shown?)")
            return None
        montant = lecture.lire_montant(img, ic, glyphes)
        if montant is None:
            self.dire(f"{ressource}: amount not readable on the bar")
            return None
        connue = self.capacite.get(ressource)
        if connue and time.time() - connue[1] < CAPACITY_MAX_AGE and montant < CAPACITY_SKIP * connue[0]:
            self.dire(f"{ressource}: {montant:,} / {connue[0]:,} ({montant * 100 / connue[0]:.0f}%)")
            return False                                     # a capacity only grows: it cannot be full
        w, h = tel.taille()
        barre = (int(ic.gauche - 2.0 * ic.h), int(ic.cy))
        tel.toucher(barre)                                   # the panel with Max. opens under the bar
        capacite = None
        for essai in range(4):
            time.sleep(0.7)
            img2 = tel.capture().img
            if lecture.popup_present(img2, ic):
                capacite = lecture.lire_capacite(img2, ic, glyphes)
                break
        if capacite is None:
            self.dire(f"{ressource}: capacity not readable (the info panel did not open or is unclear)")
        for essai in range(2):                               # close the panel: tap the bar again, then an empty spot
            if not lecture.popup_present(tel.capture().img, ic):
                break
            tel.toucher(barre if essai == 0 else (int(w * 0.5), int(h * 0.04)))
            time.sleep(0.6)
        if capacite is None:
            return None
        if capacite < montant:
            self.dire(f"{ressource}: capacity {capacite:,} is below the amount {montant:,}: misread, ignored")
            return None
        self.capacite[ressource] = (capacite, time.time())
        plein = montant >= capacite * pourcent / 100.0
        self.dire(f"{ressource}: {montant:,} / {capacite:,} ({montant * 100 / capacite:.0f}%)"
                  f"{' -> FULL' if plein else ''}")
        return plein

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
                pleins = [r for r in t.get("resources", [])
                          if r in ("gold", "elixir") and self.stockage(tel, r, float(t.get("percent", 100))) is True]
                if pleins:
                    self.pleins = set(pleins)
                    raison = f"{' and '.join(pleins)} storage full"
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
