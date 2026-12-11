"""Reading the numbers the game draws on screen: resource amounts, storage capacity, prices.

No template of a bar or of an icon is needed: the gold coin and the elixir drop are found by their colour,
and the digits are recognised with the glyphs of templates/glyphes/ (the attack loop reads the loot with
the same ones). The text of the game is light with a dark outline, so the background does not matter.
Used by flux.py (storage full? wall prices?).
"""
from pathlib import Path

import cv2
import numpy as np

_modeles = {}


def modeles(dossier):
    """{character: [float image]} of every glyph file of the folder (cached)."""
    dossier = Path(dossier)
    if dossier not in _modeles:
        m = {}
        for f in sorted(dossier.glob("*.png")):
            img = cv2.imread(str(f), cv2.IMREAD_GRAYSCALE)
            if img is not None:
                m.setdefault(f.stem.split("_")[0], []).append(img.astype(np.float32) / 255)
        _modeles[dossier] = m
    return _modeles[dossier]


# --------------------------------------------------------------------------- text masks
def masque_texte(roi, mode):
    """Pixels of the light text. hud: digits of a resource bar; strict: digits on the pale popup panel;
    white: the loot reader's mask;
    price: white or red text (a price the player cannot pay is red)."""
    hsv = cv2.cvtColor(roi, cv2.COLOR_BGR2HSV)
    h, s, v = hsv[..., 0], hsv[..., 1], hsv[..., 2]
    if mode == "strict":                                 # the pale panel of the popup is nearly white too
        return ((v >= 238) & (s <= 40)).astype(np.uint8)
    if mode == "hud":                                    # the digits are pure white; the glare of a bar is greyer
        return ((v >= 222) & (s <= 52)).astype(np.uint8)
    if mode == "price":                                  # white text, or red when the player cannot pay
        b, g, r = (roi[..., k].astype(np.int16) for k in range(3))
        rouge = (r >= 190) & (r - np.maximum(g, b) >= 80)
        return ((v >= 222) & (s <= 52) | rouge).astype(np.uint8)
    return ((v > 165) & (s < 90)).astype(np.uint8)


# --------------------------------------------------------------------------- glyphs (as in bot_coc.py)
MODE_HUD = "hud"
GAP = 1.0            # a gap wider than this (in digit widths) ends a number; a thousands space is ~0.6


def glyphes(roi, h_ref, mode="white", lecteur=None, droite=True):
    """Characters of one line of text, from left to right, split when they touch. The numbers of the
    bars and of the panel are right-aligned against their icon: with droite=True the line is read from
    its right end and stops at the first big gap, so what lies further left (a label, the shine of the
    bar) is ignored."""
    m = masque_texte(roi, mode)
    n, lab, st, _ = cv2.connectedComponentsWithStats(m, 8)
    cands = [(i, st[i]) for i in range(1, n)
             if 0.4 * h_ref <= st[i][3] <= 0.85 * h_ref and st[i][4] >= 0.035 * h_ref * h_ref]
    if not cands:
        return []
    haut = np.median([s[1] for _, s in cands])
    hh = np.median([s[3] for _, s in cands])
    cands = sorted([(i, s) for i, s in cands
                    if abs(s[1] - haut) < 0.3 * hh and abs(s[3] - hh) < 0.3 * hh], key=lambda c: c[1][0])
    larges = [s[2] for _, s in cands if s[2] > 0.45 * hh]
    lt = float(np.median(larges)) if larges else 0.75 * hh
    ordre = list(reversed(cands)) if droite else cands
    sortie, bord = [], None
    for i, (x, y, w, h, _) in ordre:
        if bord is not None and ((bord - (x + w)) if droite else (x - bord)) > GAP * lt:
            break                                        # big gap: end of the number
        mk = (lab[y:y + h, x:x + w] == i).astype(np.uint8)
        k = int(round(w / lt)) if w > 1.45 * lt else 1
        if k == 1:
            parts = [mk]
        else:
            essais = [_couper(mk, n_, lt) for n_ in (k - 1, k, k + 1) if n_ >= 2]
            parts = max(essais, key=lambda p: min((_reconnaitre(m_, lecteur)[1] for m_ in p), default=-1.0))
        sortie = (parts + sortie) if droite else (sortie + parts)
        bord = x if droite else x + w
    return sortie


def _couper(mk, k, lt):
    w = mk.shape[1]
    cols = mk.sum(axis=0).astype(float)
    coupes = [0]
    for j in range(1, k):
        c = int(w * j / k)
        a, b = max(1, c - int(0.25 * lt)), min(w - 1, c + int(0.25 * lt))
        coupes.append(a + int(np.argmin(cols[a:b])) if b > a else c)
    coupes.append(w)
    parts = []
    for a, b in zip(coupes, coupes[1:]):
        part = mk[:, a:b]
        lignes = np.flatnonzero(part.any(axis=1))
        if len(lignes):
            parts.append(part[lignes[0]:lignes[-1] + 1])
    return parts


def _normaliser(mk):
    h, w = mk.shape
    largeur = max(w, int(round(0.9 * h)))
    boite = np.zeros((h, largeur), np.float32)
    boite[:, (largeur - w) // 2:(largeur - w) // 2 + w] = mk
    return cv2.resize(boite, (24, 28), interpolation=cv2.INTER_AREA)


def _reconnaitre(mk, lecteur, alphabet="0123456789"):
    v = _normaliser(mk).ravel()
    v = v - v.mean()
    nv = np.sqrt((v * v).sum())
    meilleur = (None, -1.0)
    for c, liste in lecteur.items():
        if alphabet and c not in alphabet:
            continue
        for t in liste:
            t = t.ravel() - t.mean()
            d = nv * np.sqrt((t * t).sum())
            s = float((v * t).sum() / d) if d else 0.0
            if s > meilleur[1]:
                meilleur = (c, s)
    return meilleur


def _rogner(mk):
    lignes, colonnes = np.flatnonzero(mk.any(axis=1)), np.flatnonzero(mk.any(axis=0))
    if not len(lignes) or not len(colonnes):
        return mk
    return mk[lignes[0]:lignes[-1] + 1, colonnes[0]:colonnes[-1] + 1]


def _chiffres(masques, lecteur):
    sortie = []
    for m in masques:
        lu = _reconnaitre(m, lecteur)
        h, w = m.shape
        if lu[1] < 0.65 and w > 1.25 * h:                # two glued digits (a zero is nearly square, so not before 1.25)
            meilleure = None
            for x in range(int(0.2 * w), int(0.8 * w) + 1):
                g, d = _rogner(m[:, :x]), _rogner(m[:, x:])
                if g.size and d.size:
                    paire = [_reconnaitre(g, lecteur), _reconnaitre(d, lecteur)]
                    if meilleure is None or min(sc for _, sc in paire) > min(sc for _, sc in meilleure):
                        meilleure = paire
            if meilleure and min(sc for _, sc in meilleure) >= 0.65:
                sortie += meilleure
                continue
        sortie.append(lu)
    return sortie


def lire_nombre(roi, h_icone, dossier_glyphes, mode="white", facteurs=(0.6, 0.5, 0.7, 0.8), mini=0.5, chiffres_min=1):
    """(value, score) of the whole number found in roi, or (None, 0). The height of the digits is not
    known exactly, so a few are tried: the reading whose weakest digit is the best wins."""
    lecteur = modeles(dossier_glyphes)
    if not lecteur or roi.size == 0:
        return None, 0.0
    if roi.shape[0] < 60:                                # small digits read better enlarged
        k = 3.0 if roi.shape[0] < 40 else 2.0
        roi = cv2.resize(roi, None, fx=k, fy=k, interpolation=cv2.INTER_CUBIC)
        h_icone = h_icone * k
    meilleur, n_max = (None, 0.0), 0
    for f in facteurs:
        lus = _chiffres(glyphes(roi, f * h_icone, mode, lecteur), lecteur)
        if len(lus) < chiffres_min:
            continue
        sc = min(s for _, s in lus)
        if sc >= mini and (len(lus) > n_max or (len(lus) == n_max and sc > meilleur[1])):
            meilleur, n_max = (int("".join(c for c, _ in lus)), sc), len(lus)
    return meilleur


# --------------------------------------------------------------------------- the resource bars
class Icone:
    """The coin / drop of a resource bar: box in screen pixels."""

    def __init__(self, cle, x0, y0, x1, y1):
        self.cle, self.x0, self.y0, self.x1, self.y1 = cle, x0, y0, x1, y1

    @property
    def h(self):
        return self.y1 - self.y0

    @property
    def cy(self):
        return (self.y0 + self.y1) / 2.0

    @property
    def gauche(self):
        """Left edge of the icon itself (the bar fill, merged with it, is on its left)."""
        return self.x1 - 0.92 * self.h

    def __repr__(self):
        return f"Icone({self.cle} x={self.x0}-{self.x1} y={self.y0}-{self.y1})"


def _blobs(masque, hmin, hmax):
    n, _, st, _ = cv2.connectedComponentsWithStats(masque.astype(np.uint8), 8)
    return [tuple(int(v) for v in st[i]) for i in range(1, n)
            if hmin <= st[i][3] <= hmax and st[i][2] >= 0.6 * st[i][3] and st[i][4] >= 0.3 * st[i][2] * st[i][3]]


def icones_ressources(img):
    """{'gold': Icone, 'elixir': Icone} of the village HUD, found by colour (what is not seen is missing)."""
    H, W = img.shape[:2]
    ox, oy = int(0.45 * W), 0
    zone = img[oy:int(0.40 * H), ox:]
    hsv = cv2.cvtColor(zone, cv2.COLOR_BGR2HSV)
    t, s, v = (hsv[..., k].astype(np.int16) for k in range(3))
    hmin, hmax = 0.042 * H, 0.085 * H
    or_ = _blobs((t >= 15) & (t <= 35) & (s > 140) & (v > 170), hmin, hmax)
    el = _blobs((t >= 135) & (t <= 170) & (s > 110) & (v > 120), hmin, hmax)
    res = {}

    def icone(cle, b):
        return Icone(cle, ox + b[0], oy + b[1], ox + b[0] + b[2], oy + b[1] + b[3])

    # 1. a gold and an elixir icon that sit on the same column, one bar apart (the normal case)
    paire = None
    for g in sorted(or_, key=lambda b: (b[1], -b[0])):
        for e in sorted(el, key=lambda b: b[1]):
            dy = (e[1] + e[3] / 2.0) - (g[1] + g[3] / 2.0)
            if abs((g[0] + g[2]) - (e[0] + e[2])) <= 0.4 * g[3] and 1.1 * g[3] <= dy <= 1.7 * g[3]:
                paire = (g, e)
                break
        if paire:
            break
    if paire:
        res["gold"], res["elixir"] = icone("gold", paire[0]), icone("elixir", paire[1])
        return res
    # 2. only one of them was seen by colour (the other is blurred, hidden by a popup...): the icons are in the
    #    right-most column of the screen, so the right-most blob is the icon and the other bar is one line away
    ancres = [("gold", b) for b in or_ if ox + b[0] + b[2] >= 0.88 * W] + \
             [("elixir", b) for b in el if ox + b[0] + b[2] >= 0.88 * W]
    if not ancres:
        return res
    cle, b = max(ancres, key=lambda a: (a[1][0] + a[1][2], -a[1][1]))
    ic = icone(cle, b)
    res[cle] = ic
    h = ic.h
    if cle == "elixir":
        hg = int(round(0.93 * h))
        cy = ic.cy - 1.26 * h
        res["gold"] = Icone("gold", ic.x1 - hg, int(round(cy - hg / 2.0)), ic.x1, int(round(cy - hg / 2.0)) + hg)
    else:
        he = int(round(1.08 * h))
        cy = ic.cy + 1.36 * h
        res["elixir"] = Icone("elixir", ic.x1 - he, int(round(cy - he / 2.0)), ic.x1, int(round(cy - he / 2.0)) + he)
    return res


def _roi_nombre(img, ic, dy=0.0):
    """Where the number of a bar is: left of the icon, on the line of the icon (dy: lines further down)."""
    h = ic.h
    cy = ic.cy + dy * h
    x1 = int(ic.gauche - 0.1 * h)
    x0 = int(ic.gauche - 6.4 * h)
    return img[max(0, int(cy - 0.5 * h)):int(cy + 0.5 * h), max(0, x0):max(0, x1)]


def lire_montant(img, ic, dossier_glyphes):
    """Amount shown on the bar of this icon, or None."""
    v, sc = lire_nombre(_roi_nombre(img, ic), ic.h, dossier_glyphes, MODE_HUD, chiffres_min=1)
    return v


def popup_present(img, ic):
    """Is the pale information panel shown under the bar of this icon?"""
    h = ic.h
    x0, x1 = int(ic.gauche - 5.5 * h), int(ic.gauche - 1.0 * h)
    y0, y1 = int(ic.cy + 0.75 * h), int(ic.cy + 1.3 * h)
    r = img[max(0, y0):y1, max(0, x0):max(0, x1)]
    if r.size == 0:
        return False
    hsv = cv2.cvtColor(r, cv2.COLOR_BGR2HSV)
    pale = ((hsv[..., 2] > 190) & (hsv[..., 1] < 75)).mean()
    return bool(pale > 0.30)


def lire_capacite(img, ic, dossier_glyphes):
    """The 'Max.' line of the panel shown when the bar of this icon was tapped, or None."""
    meilleur = (None, 0.0)
    for dy in (1.0, 0.9, 1.1, 0.8, 1.2):
        v, sc = lire_nombre(_roi_nombre(img, ic, dy), ic.h, dossier_glyphes, "strict",
                            facteurs=(0.7, 0.6, 0.8, 0.5), chiffres_min=4)
        if v is not None and sc > meilleur[1]:
            meilleur = (v, sc)
        if sc >= 0.8:
            break
    return meilleur[0]


# --------------------------------------------------------------------------- prices of the build list
def lire_prix_ligne(img, hit, dossier_glyphes):
    """(price, red) of a row of the Build list, found from the box `hit` of its label (the name of the row).
    The price is on the line under the name, right-aligned; it is red when it cannot be paid.
    price is None when unreadable; red is None when no text colour could be told."""
    h = hit.h
    x0, x1 = int(hit.x + 0.8 * hit.w), int(hit.x + 2.9 * hit.w)
    y0, y1 = int(hit.cy + 0.3 * h), int(hit.cy + 1.9 * h)
    roi = img[max(0, y0):y1, max(0, x0):x1]
    if roi.size == 0:
        return None, None
    v, _ = lire_nombre(roi, 1.7 * h, dossier_glyphes, "price", chiffres_min=3)
    b, g, r = (roi[..., k].astype(np.int16) for k in range(3))
    rouge = int(((r >= 190) & (r - np.maximum(g, b) >= 80)).sum())
    blanc = int(((r >= 222) & (g >= 222) & (b >= 222)).sum())
    if rouge + blanc < 12:
        return v, None
    return v, rouge > blanc


def lire_prix_dialogue(img, hit, dossier_glyphes):
    """(price, 'gold' | 'elixir' | None) written on the Confirm button of the upgrade dialog, found from
    the box `hit` of the word on the button: the price is on the line under it, then the coin or the drop."""
    h = hit.h
    y0, y1 = int(hit.cy + 0.8 * h), int(hit.cy + 2.7 * h)
    roi = img[max(0, y0):y1, max(0, int(hit.x - 0.32 * hit.w)):int(hit.x + 0.88 * hit.w)]
    v, _ = lire_nombre(roi, 2.0 * h, dossier_glyphes, "hud", chiffres_min=3)
    icone = img[max(0, y0):y1, int(hit.x + 0.88 * hit.w):int(hit.x + 1.4 * hit.w)]
    monnaie = None
    if icone.size:
        hsv = cv2.cvtColor(icone, cv2.COLOR_BGR2HSV)
        t, s, val = (hsv[..., k].astype(np.int16) for k in range(3))
        jaune = int(((t >= 15) & (t <= 35) & (s > 120) & (val > 150)).sum())
        rose = int(((t >= 135) & (t <= 170) & (s > 90) & (val > 100)).sum())
        if max(jaune, rose) >= 15:
            monnaie = "gold" if jaune > rose else "elixir"
    return v, monnaie
