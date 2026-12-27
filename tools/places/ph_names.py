"""
Python twin of PhAddress.normalize / PhAddress.adminKey (navcore commonMain search/PhAddress.kt), so the admin pack can
carry precomputed name keys (computing ~65 000 keys in JavaScriptCore on the phone would take seconds).

The abbreviation and alias tables are read from PhAddress.kt itself (single source of truth). Parity with the Kotlin
code is checked by tools/places/admin_key_parity.js over every name in a built pack.
"""
import os, re

_KT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "navcore", "src", "commonMain", "kotlin",
                   "app", "pillion", "nav", "search", "PhAddress.kt")


def _table(src, start):
    i = src.index(start)
    j = src.index("\n    )", i)
    return dict(re.findall(r'"([^"]+)" to "([^"]*)"', src[i:j]))


with open(_KT, encoding="utf-8") as _f:
    _SRC = _f.read()
ABBR = _table(_SRC, "private val ABBR = mapOf(")
ALIASES = _table(_SRC, "val ALIASES: Map<String, String> = mapOf(")
ROMAN = {"i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x", "xi", "xii"}
_ACC = {**{c: "a" for c in "àáâãäå"}, "ç": "c", **{c: "e" for c in "èéêë"}, **{c: "i" for c in "ìíîï"}, "ñ": "n",
        **{c: "o" for c in "òóôõöø"}, **{c: "u" for c in "ùúûü"}, "ý": "y", "ÿ": "y"}


def _fold_char(c):
    if "a" <= c <= "z" or "0" <= c <= "9":
        return c
    if "A" <= c <= "Z":
        return chr(ord(c) + 32)
    if ord(c) < 0xC0:
        return c
    lc = c.lower() if len(c.lower()) == 1 else c
    return _ACC.get(lc, lc)


def normalize(s):
    out, ws, w = [], [], []

    def flush():
        for i, x in enumerate(ws):
            nxt = ws[i + 1] if i + 1 < len(ws) else None
            if x == "st":
                t = "street" if (nxt is None or nxt in ("cor", "corner") or i == len(ws) - 1) else ("saint" if i == 0 else "street")
            elif x == "dr":
                t = "drive" if (nxt is None or nxt in ("cor", "corner")) else "doctor"
            elif x in ("ph", "phs"):
                t = "phase" if (nxt is not None and (nxt[0].isdigit() or nxt in ROMAN)) else ABBR.get(x, x)
            elif x in ("govs", "governors"):
                t = "governor"
            else:
                t = ABBR.get(x, x)
            out.append(t)
        ws.clear()

    for c0 in s:
        c = _fold_char(c0)
        if "a" <= c <= "z" or "0" <= c <= "9":
            w.append(c)
        elif c in ("'", "’"):
            pass
        else:
            if w:
                ws.append("".join(w)); w.clear()
            if c in (",", ";", "\n"):
                flush()
    if w:
        ws.append("".join(w))
    flush()
    return " ".join(out)


_PARENS = re.compile(r"\([^)]*\)")
_NUMBERED = re.compile(r"^barangay \d+[a-z]?$")


def admin_key(s):
    t = normalize(_PARENS.sub(" ", s) if "(" in s else s)
    if t in ALIASES:
        return ALIASES[t]
    if t in ("quezon city", "bonifacio global city"):
        return t
    if t.startswith("the "):
        t = t[4:]
    for p in ("city of ", "municipality of ", "province of ", "town of "):
        if t.startswith(p):
            t = t[len(p):]
    if t.startswith("barangay ") and not _NUMBERED.match(t):
        t = t[len("barangay "):]
    if t.endswith(" city") and t != "quezon city":
        t = t[:-len(" city")]
    for p in (" province", " municipality"):
        if t.endswith(p):
            t = t[:-len(p)]
    return ALIASES.get(t, t.strip())


def name_keys(name, alts):
    """Keys AdminAreas indexes a name under: adminKey(name), normalize(name), adminKey(alt)... (deduplicated)."""
    out = []
    for k in [admin_key(name), normalize(name)] + [admin_key(a) for a in alts]:
        if k and k not in out:
            out.append(k)
    return out
