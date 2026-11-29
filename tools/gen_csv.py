#!/usr/bin/env python3
"""Deterministic synthetic bank-statement CSV generator for the Kiadásfigyelő project.

The files follow docs/csv-formatum.md. The same command with the same seed always
produces byte-identical output, so the committed samples and the expected results in
samples/manifest.json are reproducible and can be checked in CI (``samples --check``).

Standard library only, Python >= 3.10.

Usage:
  python3 tools/gen_csv.py samples [--dir samples] [--check]
  python3 tools/gen_csv.py perf --rows 100000 --out samples/perf/perf-100k.csv \
      [--seed 7] [--error-rate 0.001]
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import io
import json
import random
import sys
import unicodedata
from collections import Counter, defaultdict
from dataclasses import dataclass, field
from datetime import date, timedelta
from decimal import Decimal
from pathlib import Path
from typing import Iterator

SEED = 20261129
FORMAT_VERSION = 1
HEADER = ("datum", "osszeg", "penznem", "leiras", "partner")
CENT = Decimal("0.01")


# --------------------------------------------------------------------------- model


@dataclass(frozen=True)
class Tx:
    day: date
    amount: Decimal  # negative = expense, positive = income
    currency: str
    description: str
    partner: str


@dataclass(frozen=True)
class Merchant:
    description: str  # may contain "{n:..}" for a store number
    partner: str
    low: int  # HUF: whole forints; other currencies: cents
    high: int
    weight: int
    currency: str = "HUF"
    step: int = 10  # HUF rounding step


@dataclass(frozen=True)
class Recurring:
    day: int  # day of month (clamped to the month length)
    description: str  # may contain "{ym}"
    partner: str
    low: int  # signed HUF amount range
    high: int


@dataclass(frozen=True)
class Style:
    date: str = "iso"  # "iso" -> 2026-10-05, "hu" -> 2026.10.05.
    decimal: str = ","
    thousands: tuple[str, ...] = ()  # separators cycled per row; empty = none
    always_decimals: bool = False


@dataclass
class Entry:
    kind: str  # "row" | "error" | "blank"
    text: str
    tx: Tx | None = None
    code: str | None = None


@dataclass
class Sample:
    name: str
    description: str
    header: str | None = "datum;osszeg;penznem;leiras;partner"
    entries: list[Entry] = field(default_factory=list)
    newline: str = "\n"
    bom: bool = False
    encoding: str = "utf-8"
    raw: bytes | None = None  # exact content, bypasses rendering
    failure: str | None = None  # expected file-level failure code

    def content(self) -> bytes:
        if self.raw is not None:
            return self.raw
        lines = [self.header or ""] + [e.text for e in self.entries]
        text = self.newline.join(lines) + self.newline
        data = text.encode(self.encoding)
        return (b"\xef\xbb\xbf" + data) if self.bom else data


# ---------------------------------------------------------------------- catalogues

DAILY = (
    Merchant("LIDL ARUHAZ {n:04d} BUDAPEST", "Lidl", 1500, 28000, 20),
    Merchant("SPAR MARKET {n:03d}", "Spar", 900, 18000, 14),
    Merchant("TESCO ARUHAZ {n:02d}", "Tesco", 2500, 42000, 10),
    Merchant("ALDI {n:03d}. SZ. ARUHAZ", "Aldi", 1200, 22000, 9),
    Merchant("MOL TOLTOALLOMAS {n:05d}", "MOL", 8000, 32000, 6),
    Merchant("OMV {n:04d} BUDAPEST", "OMV", 8000, 30000, 3),
    Merchant("DM DROGERIE MARKT {n:03d}", "dm", 1500, 14000, 6),
    Merchant("ROSSMANN {n:03d}", "Rossmann", 1200, 12000, 4),
    Merchant("PATIKA PLUSZ GYOGYSZERTAR", "Patika Plusz", 900, 16000, 3),
    Merchant("KAVEZO - PELDA KFT.", "Példa Kávézó", 650, 1890, 9),
    Merchant("ETTEREM - MINTA BT.", "Minta Étterem", 3200, 16500, 6),
    Merchant("WOLT", "Wolt", 3500, 12500, 5),
    Merchant("FOODORA", "Foodora", 3200, 11000, 3),
    Merchant("EMAG.HU", "eMAG", 4000, 89000, 2),
    Merchant("ALZA.HU", "Alza", 5000, 120000, 1),
    Merchant("BKK AUTOMATA JEGY", "BKK", 450, 450, 2),
    Merchant("MAV START JEGYPENZTAR", "MÁV", 1500, 9500, 2),
    Merchant("ATM KESZPENZFELVET {n:04d}", "Minta Bank", 10000, 60000, 2, step=5000),
)
COFFEE = DAILY[9]

FOREIGN = (
    Merchant("AMAZON.DE MARKETPLACE", "Amazon EU", 1299, 8990, 3, "EUR"),
    Merchant("AIRBNB * HM{n:04d}", "Airbnb", 4500, 32000, 1, "EUR"),
    Merchant("STEAM PURCHASE", "Valve", 499, 5999, 2, "EUR"),
    Merchant("UBER *TRIP", "Uber", 850, 3500, 2, "USD"),
    Merchant("APPLE.COM/BILL", "Apple", 99, 999, 2, "USD"),
)

MONTHLY = (
    Recurring(1, "BKK HAVI BERLET", "BKK", -8950, -8950),
    Recurring(3, "LAKBER {ym}", "Kovács Anna", -220000, -220000),
    Recurring(5, "NETFLIX.COM", "Netflix", -4490, -4490),
    Recurring(8, "TELEFON SZAMLA {ym}", "Minta Telekom", -7990, -7990),
    Recurring(10, "MUNKABER - PELDA KFT.", "Példa Kft.", 650000, 650000),
    Recurring(12, "SPOTIFY", "Spotify", -2490, -2490),
    Recurring(15, "KOZOS KOLTSEG {ym}", "Minta Társasház", -28000, -28000),
    Recurring(18, "ARAMSZAMLA {ym}", "Minta Energia", -21000, -9000),
    Recurring(25, "MEGTAKARITAS ATUTALAS", "Saját megtakarítási számla", -50000, -50000),
)

ACCENTED = (
    ("ÁRVÍZTŰRŐ TÜKÖRFÚRÓGÉP SZAKÜZLET", "Tükörfúró Kft."),
    ("Őrségi Sajtműhely – Szalafő", "Őrségi Sajtműhely"),
    ("Kürtőskalács – Szentendre", "Édes Kürtős Bt."),
    ("FŐVÁROSI ÁLLAT- ÉS NÖVÉNYKERT", "Fővárosi Állatkert"),
    ("Ajándék 20 €-ért", "Gyűrű és Társa"),
    ("Könyvesbolt „Betűvetés”", "Betűvetés Kft."),
    ("Ügyfélszolgálati díj – őszi akció", "Űrhajó Ügynökség"),
)


# ------------------------------------------------------------------------ helpers


def rng_for(name: str, seed: int = SEED) -> random.Random:
    """Independent, stable random stream per sample, so editing one sample does not
    shift the content of the others."""
    digest = hashlib.sha256(f"{seed}:{name}".encode()).digest()
    return random.Random(int.from_bytes(digest[:8], "big"))


def days(start: date, end: date) -> Iterator[date]:
    d = start
    while d <= end:
        yield d
        d += timedelta(days=1)


def month_length(d: date) -> int:
    nxt = date(d.year + (d.month == 12), d.month % 12 + 1, 1)
    return (nxt - date(d.year, d.month, 1)).days


def make_tx(rng: random.Random, day: date, m: Merchant) -> Tx:
    desc = m.description.format(n=rng.randint(1, 40)) if "{n" in m.description else m.description
    value = rng.randint(m.low, m.high)
    if m.currency == "HUF":
        value = max(m.step, (value // m.step) * m.step)
        amount = -Decimal(value)
    else:
        amount = (-Decimal(value) / 100).quantize(CENT)
    return Tx(day, amount, m.currency, desc, m.partner)


def recurring(rng: random.Random, day: date) -> list[Tx]:
    out = []
    for r in MONTHLY:
        if day.day == min(r.day, month_length(day)):
            value = rng.randint(r.low, r.high)
            value = (abs(value) // 10 * 10) * (1 if value > 0 else -1)
            desc = r.description.format(ym=f"{day.year}/{day.month:02d}")
            out.append(Tx(day, Decimal(value), "HUF", desc, r.partner))
    return out


def daily_count(rng: random.Random, mean: float) -> int:
    return max(0, int(round(rng.gauss(mean, mean * 0.45))))


def generate(
    rng: random.Random,
    start: date,
    end: date,
    per_day: float,
    *,
    foreign_rate: float = 0.0,
    coffee_twin: float = 0.06,
    with_recurring: bool = True,
) -> list[Tx]:
    weights = [m.weight for m in DAILY]
    fweights = [m.weight for m in FOREIGN]
    txs: list[Tx] = []
    for d in days(start, end):
        if with_recurring:
            txs.extend(recurring(rng, d))
        for _ in range(daily_count(rng, per_day)):
            if foreign_rate and rng.random() < foreign_rate:
                m = rng.choices(FOREIGN, weights=fweights)[0]
            else:
                m = rng.choices(DAILY, weights=weights)[0]
            tx = make_tx(rng, d, m)
            txs.append(tx)
            if m is COFFEE and rng.random() < coffee_twin:
                txs.append(tx)  # identical purchase on the same day
    return txs


def group_thousands(digits: str, sep: str) -> str:
    parts = []
    while len(digits) > 3:
        parts.insert(0, digits[-3:])
        digits = digits[:-3]
    parts.insert(0, digits)
    return sep.join(parts)


def fmt_amount(a: Decimal, currency: str, style: Style, idx: int = 0) -> str:
    integral = currency == "HUF" and a == a.to_integral_value() and not style.always_decimals
    body = f"{abs(a):.0f}" if integral else f"{abs(a):.2f}"
    int_part, _, frac = body.partition(".")
    if style.thousands:
        int_part = group_thousands(int_part, style.thousands[idx % len(style.thousands)])
    sign = "-" if a < 0 else ""
    return sign + int_part + (style.decimal + frac if frac else "")


def fmt_date(d: date, style: Style) -> str:
    if style.date == "hu":
        return f"{d.year}.{d.month:02d}.{d.day:02d}."
    return d.isoformat()


def fields_for(tx: Tx, style: Style = Style(), idx: int = 0) -> dict[str, str]:
    return {
        "datum": fmt_date(tx.day, style),
        "osszeg": fmt_amount(tx.amount, tx.currency, style, idx),
        "penznem": tx.currency,
        "leiras": tx.description,
        "partner": tx.partner,
    }


def render(values: list[str]) -> str:
    buf = io.StringIO()
    csv.writer(buf, delimiter=";", quotechar='"', quoting=csv.QUOTE_MINIMAL,
               lineterminator="").writerow(values)
    return buf.getvalue()


def quote_all(values: list[str]) -> str:
    return ";".join('"' + v.replace('"', '""') + '"' for v in values)


def row(tx: Tx, style: Style = Style(), idx: int = 0, order: tuple[str, ...] = HEADER,
        override: dict[str, str] | None = None) -> Entry:
    f = fields_for(tx, style, idx)
    if override:
        f.update(override)
    return Entry("row", render([f[c] for c in order]), tx)


def rows(txs: list[Tx], style: Style = Style(), order: tuple[str, ...] = HEADER) -> list[Entry]:
    return [row(tx, style, i, order) for i, tx in enumerate(txs)]


def norm_text(s: str) -> str:
    s = unicodedata.normalize("NFC", s).strip()
    return " ".join(s.split()).lower()


def canonical(tx: Tx) -> str:
    return "|".join((
        tx.day.isoformat(),
        str(tx.amount.quantize(CENT)),
        tx.currency.upper(),
        norm_text(tx.description),
        norm_text(tx.partner),
    ))


# ------------------------------------------------------------------ broken rows

LONG_501 = ("HOSSZU-LEIRAS-" * 40)[:501]
LONG_500 = ("HATARERTEK-" * 50)[:500]
PARTNER_201 = ("PARTNER-" * 30)[:201]
PARTNER_200 = ("PARTNER-" * 30)[:200]


def broken(tx: Tx, code: str, variant: str, style: Style = Style()) -> Entry:
    f = fields_for(tx, style)
    d = tx.day
    if code == "DATE_INVALID":
        f["datum"] = {
            "month13": f"{d.year}-13-{d.day:02d}",
            "slash": f"{d.day:02d}/{d.month:02d}/{d.year}",
            "feb30": f"{d.year}-02-30",
            "empty": "",
        }[variant]
    elif code == "AMOUNT_INVALID":
        f["osszeg"] = {
            "empty": "",
            "text": "abc",
            "double_minus": "--" + f["osszeg"].lstrip("-"),
            "both_separators": "1.234,56",
            "three_decimals": "-12,345",
        }[variant]
    elif code == "AMOUNT_OUT_OF_RANGE":
        f["osszeg"] = {"zero": "0", "too_big": "-1000000000"}[variant]
    elif code == "CURRENCY_INVALID":
        f["penznem"] = {"ft": "FT", "abc": "ABC", "empty": ""}[variant]
    elif code == "DESCRIPTION_MISSING":
        f["leiras"] = {"empty": "", "spaces": "   "}[variant]
    elif code == "DESCRIPTION_TOO_LONG":
        f["leiras"] = LONG_501
    elif code == "PARTNER_TOO_LONG":
        f["partner"] = PARTNER_201
    elif code == "FIELD_COUNT":
        values = [f[c] for c in HEADER]
        values = values[:4] if variant == "missing" else values + ["felesleges"]
        return Entry("error", render(values), tx, code)
    elif code == "ROW_MALFORMED":
        a, b, c, desc, partner = (f[x] for x in HEADER)
        text = {
            "unterminated": f'{a};{b};{c};"{desc};{partner}',
            "junk_after_quote": f'{a};{b};{c};"{desc}"X;{partner}',
            "too_long": f"{a};{b};{c};{'X' * 10001};{partner}",
        }[variant]
        return Entry("error", text, tx, code)
    else:  # pragma: no cover - programming error
        raise ValueError(code)
    return Entry("error", render([f[c] for c in HEADER]), tx, code)


def inject_errors(rng: random.Random, txs: list[Tx], recipes: list[tuple[str, str]],
                  style: Style = Style()) -> list[Entry]:
    """Replace randomly chosen rows with broken variants. Only rows whose canonical key is
    unique in the file are chosen, so a fixed re-upload maps 1:1 onto the original rows."""
    counts = Counter(canonical(t) for t in txs)
    candidates = [i for i, t in enumerate(txs) if counts[canonical(t)] == 1]
    chosen = sorted(rng.sample(candidates, len(recipes)))
    entries = rows(txs, style)
    for i, (code, variant) in zip(chosen, recipes):
        entries[i] = broken(txs[i], code, variant, style)
    return entries


# ----------------------------------------------------------------------- samples

def build_samples() -> list[Sample]:
    s: list[Sample] = []

    s.append(Sample("01-minimal.csv", "Öt egyszerű, érvényes tétel (ISO dátum, tizedesvessző).", entries=rows([
        Tx(date(2024, 11, 4), Decimal("-4590"), "HUF", "LIDL ARUHAZ 0012 BUDAPEST", "Lidl"),
        Tx(date(2024, 11, 5), Decimal("-450"), "HUF", "BKK AUTOMATA JEGY", "BKK"),
        Tx(date(2024, 11, 6), Decimal("-4490"), "HUF", "NETFLIX.COM", "Netflix"),
        Tx(date(2024, 11, 11), Decimal("650000"), "HUF", "MUNKABER - PELDA KFT.", "Példa Kft."),
        Tx(date(2024, 11, 14), Decimal("-18990"), "HUF", "MOL TOLTOALLOMAS 00007", "MOL"),
    ])))

    s.append(Sample("02-egy-honap-2026-08.csv", "Egy teljes hónap tipikus forgalommal (2026. augusztus).",
                    entries=rows(generate(rng_for("02"), date(2026, 8, 1), date(2026, 8, 31), 6))))

    s.append(Sample("03-negyedev-2026-q2.csv", "Egy negyedév (2026. április–június), havi kimutatás teszteléséhez.",
                    entries=rows(generate(rng_for("03"), date(2026, 4, 1), date(2026, 6, 30), 6))))

    s.append(Sample("04-teljes-ev-2025.csv", "Egy teljes év (2025), nagyobb, de még commitolható méret.",
                    entries=rows(generate(rng_for("04"), date(2025, 1, 1), date(2025, 12, 31), 6))))

    r05 = rng_for("05")
    txs05 = generate(r05, date(2026, 7, 1), date(2026, 7, 31), 4, foreign_rate=0.25)
    e05 = rows(txs05)
    lower = Tx(date(2026, 7, 20), Decimal("-15.90"), "EUR", "BOOKING.COM SZALLAS ELOLEG", "Booking")
    e05.append(row(lower, override={"penznem": "eur"}))  # lowercase code is valid
    e05.append(row(Tx(date(2026, 7, 22), Decimal("-42.50"), "GBP", "LONDON UNDERGROUND", "TfL")))
    e05.append(row(Tx(date(2026, 7, 23), Decimal("-18.00"), "CHF", "SBB CFF FFS", "SBB")))
    s.append(Sample("05-tobb-penznem-2026-07.csv",
                    "HUF mellett EUR, USD, GBP és CHF tételek; egy kisbetűs (eur) pénznemkód is.",
                    entries=e05))

    txs06 = generate(rng_for("06"), date(2026, 3, 1), date(2026, 3, 15), 3.5)
    s.append(Sample("06-bom-crlf.csv", "UTF-8 BOM és Windows-sorvég (CRLF).",
                    entries=rows(txs06), newline="\r\n", bom=True))

    style07 = Style(date="hu", decimal=".", thousands=(" ", " "), always_decimals=True)
    s.append(Sample("07-magyar-datum-tizedespont.csv",
                    "Ugyanazok a tételek, mint a 06-ban, de magyar dátummal (2026.03.05.), tizedesponttal "
                    "és szóköz/NBSP ezreselválasztóval. A 06 után feltöltve minden sor duplikátum.",
                    entries=rows(txs06, style07)))

    r08 = rng_for("08")
    txs08 = generate(r08, date(2026, 2, 1), date(2026, 2, 14), 2.5)
    e08: list[Entry] = []
    for i, tx in enumerate(txs08):
        if i % 4 == 1:
            tx = Tx(tx.day, tx.amount, tx.currency, tx.description + '; "AKCIO"', tx.partner)
            e08.append(row(tx))  # csv quoting doubles the quotes and protects the ';'
        elif i % 4 == 2:
            tx = Tx(tx.day, tx.amount, tx.currency, tx.description, "Kovács; Társa Bt.")
            e08.append(row(tx))
        elif i % 4 == 3:
            f = fields_for(tx, Style(), i)
            e08.append(Entry("row", quote_all([f[c] for c in HEADER]), tx))
        else:
            e08.append(row(tx))
    s.append(Sample("08-idezojeles-mezok.csv",
                    "Idézőjeles mezők: pontosvessző és dupla idézőjel a leírásban és a partnerben, "
                    "illetve teljesen idézőjelezett sorok.", entries=e08))

    r09 = rng_for("09")
    txs09 = []
    for i, tx in enumerate(generate(r09, date(2026, 2, 15), date(2026, 2, 28), 2.5, with_recurring=False)):
        desc, partner = ACCENTED[i % len(ACCENTED)]
        txs09.append(Tx(tx.day, tx.amount, tx.currency, desc, partner))
    s.append(Sample("09-ekezetes-szovegek.csv", "Magyar ékezetek (ő, ű), nagybetűs ékezetek, €, gondolatjel.",
                    entries=rows(txs09)))

    order10 = ("leiras", "osszeg", "datum", "partner", "penznem")
    txs10 = generate(rng_for("10"), date(2026, 1, 1), date(2026, 1, 15), 3)
    s.append(Sample("10-felcserelt-oszlopok-ekezetes-fejlec.csv",
                    "Eltérő oszlopsorrend és ékezetes, nagybetűs fejléc (Leírás;Összeg;Dátum;Partner;Pénznem).",
                    header="Leírás;Összeg;Dátum;Partner;Pénznem", entries=rows(txs10, order=order10)))

    d11 = date(2026, 1, 16)
    coffee = Tx(d11, Decimal("-650"), "HUF", "KAVEZO - PELDA KFT.", "Példa Kávézó")
    ticket = Tx(d11, Decimal("-450"), "HUF", "BKK AUTOMATA JEGY", "BKK")
    s.append(Sample("11-azonos-tetelek-egy-napon.csv",
                    "Azonos tételek ugyanazon a napon (3 kávé, 2 jegy): mind külön tétel, nem duplikátum.",
                    entries=rows([coffee, ticket, coffee,
                                  Tx(d11, Decimal("-3490"), "HUF", "SPAR MARKET 017", "Spar"),
                                  coffee, ticket,
                                  Tx(d11, Decimal("-12990"), "HUF", "DM DROGERIE MARKT 004", "dm")])))

    r12 = rng_for("12")
    txs12 = [Tx(t.day, t.amount, t.currency, t.description, "" if i % 3 == 0 else t.partner)
             for i, t in enumerate(generate(r12, date(2026, 1, 17), date(2026, 1, 31), 2))]
    s.append(Sample("12-ures-partner.csv", "Minden harmadik sorban üres a partner mező (érvényes).",
                    entries=rows(txs12)))

    order13 = HEADER + ("megjegyzes",)
    txs13 = generate(rng_for("13"), date(2024, 12, 1), date(2024, 12, 10), 3)
    e13 = []
    for i, tx in enumerate(txs13):
        f = fields_for(tx, Style(), i)
        f["megjegyzes"] = "" if i % 2 else f"saját megjegyzés {i}"
        e13.append(Entry("row", render([f[c] for c in order13]), tx))
    s.append(Sample("13-extra-oszlop.csv", "Ismeretlen plusz oszlop (megjegyzes): figyelmen kívül marad.",
                    header="datum;osszeg;penznem;leiras;partner;megjegyzes", entries=e13))

    txs14 = generate(rng_for("14"), date(2024, 12, 11), date(2024, 12, 20), 2.5)
    e14: list[Entry] = []
    blanks = ("", "   ", "\t")
    for i, entry in enumerate(rows(txs14)):
        e14.append(entry)
        if i % 5 == 2:
            e14.append(Entry("blank", blanks[i % 3]))
    e14 += [Entry("blank", ""), Entry("blank", "")]
    s.append(Sample("14-ures-sorok.csv",
                    "Üres és csak whitespace-t tartalmazó sorok a fájl közepén és végén: kimaradnak, "
                    "nem számítanak sornak.", entries=e14))

    txs2021 = generate(rng_for("20-21"), date(2026, 10, 1), date(2026, 11, 15), 6)
    s.append(Sample("20-atfedes-oktober.csv", "Átfedő exportok, első rész: 2026. október 1–31.",
                    entries=rows([t for t in txs2021 if t.day <= date(2026, 10, 31)])))
    s.append(Sample("21-atfedes-okt15-nov15.csv",
                    "Átfedő exportok, második rész: 2026. október 15. – november 15. A 20 után feltöltve "
                    "az október 15–31. közötti sorok duplikátumok.",
                    entries=rows([t for t in txs2021 if t.day >= date(2026, 10, 15)])))

    r30 = rng_for("30")
    txs30 = generate(r30, date(2026, 9, 1), date(2026, 9, 20), 5)
    recipes30 = [
        ("DATE_INVALID", "month13"), ("DATE_INVALID", "slash"), ("DATE_INVALID", "feb30"),
        ("AMOUNT_INVALID", "empty"), ("AMOUNT_INVALID", "text"), ("AMOUNT_INVALID", "double_minus"),
        ("AMOUNT_OUT_OF_RANGE", "zero"), ("CURRENCY_INVALID", "ft"), ("CURRENCY_INVALID", "empty"),
        ("DESCRIPTION_MISSING", "empty"), ("FIELD_COUNT", "missing"), ("ROW_MALFORMED", "unterminated"),
    ]
    s.append(Sample("30-hibas-sorok.csv",
                    "Vegyes sorhibák (dátum, összeg, pénznem, leírás, mezőszám, idézőjel): részleges import.",
                    entries=inject_errors(r30, txs30, recipes30)))
    s.append(Sample("31-hibas-sorok-javitott.csv",
                    "A 30 javított változata. A 30 után feltöltve csak a korábban hibás sorok kerülnek be, "
                    "a többi duplikátum.", entries=rows(txs30)))

    txs32 = generate(rng_for("32"), date(2024, 9, 1), date(2024, 9, 5), 2)
    e32 = [Entry("row", render([fields_for(t)[c] for c in ("datum", "osszeg", "leiras", "partner")]), t)
           for t in txs32]
    s.append(Sample("32-hianyzo-oszlop-a-fejlecben.csv", "A fejlécből hiányzik a penznem oszlop.",
                    header="datum;osszeg;leiras;partner", entries=e32, failure="HEADER_INVALID"))

    s.append(Sample("33-ures-fajl.csv", "0 bájtos fájl.", raw=b"", failure="EMPTY_FILE"))

    s.append(Sample("34-csak-fejlec.csv", "Csak fejléc, adatsor nélkül: sikeres, 0 tétel.", entries=[]))

    txs35 = [Tx(t.day, t.amount, t.currency, ACCENTED[i % 3][0], ACCENTED[i % 3][1])
             for i, t in enumerate(generate(rng_for("35"), date(2024, 9, 6), date(2024, 9, 10), 2,
                                            with_recurring=False))]
    s.append(Sample("35-latin2-kodolas.csv", "Windows-1250 (Latin-2) kódolású fájl ékezetekkel: nem UTF-8.",
                    entries=rows(txs35), encoding="cp1250", failure="ENCODING_INVALID"))

    txs36 = generate(rng_for("36"), date(2024, 9, 11), date(2024, 9, 14), 2)
    e36 = [Entry("row", ",".join(fields_for(t)[c] for c in HEADER), t) for t in txs36]
    s.append(Sample("36-vesszo-elvalaszto.csv", "Vessző az elválasztó pontosvessző helyett.",
                    header="datum,osszeg,penznem,leiras,partner", entries=e36, failure="HEADER_INVALID"))

    e37 = [
        row(Tx(date(2028, 2, 29), Decimal("-12990"), "HUF", "SZOKONAPI VASARLAS", "Lidl")),
        Entry("error", "2026-02-29;-12990;HUF;NEM LETEZO NAP;Lidl", code="DATE_INVALID"),
        row(Tx(date(1900, 1, 1), Decimal("-100"), "HUF", "LEGKORABBI DATUM", "Teszt")),
        Entry("error", "1899-12-31;-100;HUF;TUL KORAI DATUM;Teszt", code="DATE_INVALID"),
        row(Tx(date(2100, 12, 31), Decimal("-100"), "HUF", "LEGKESOBBI DATUM", "Teszt")),
        Entry("error", "2101-01-01;-100;HUF;TUL KESOI DATUM;Teszt", code="DATE_INVALID"),
        row(Tx(date(2026, 6, 1), Decimal("-999999999.99"), "HUF", "MAXIMALIS OSSZEG", "Teszt")),
        Entry("error", "2026-06-01;-1000000000;HUF;TUL NAGY OSSZEG;Teszt", code="AMOUNT_OUT_OF_RANGE"),
        row(Tx(date(2026, 6, 2), Decimal("-0.01"), "EUR", "MINIMALIS OSSZEG", "Teszt")),
        Entry("error", "2026-06-02;0;HUF;NULLA OSSZEG;Teszt", code="AMOUNT_OUT_OF_RANGE"),
        Entry("error", "2026-06-02;0,00;HUF;NULLA OSSZEG TIZEDESSEL;Teszt", code="AMOUNT_OUT_OF_RANGE"),
        row(Tx(date(2026, 6, 3), Decimal("500"), "HUF", "PLUSZ ELOJEL", "Teszt"), override={"osszeg": "+500"}),
        row(Tx(date(2026, 6, 3), Decimal("-1234567"), "HUF", "SZOKOZ EZRESELVALASZTO", "Teszt"),
            override={"osszeg": "-1 234 567"}),
        Entry("error", "2026-06-04;-12,345;HUF;HAROM TIZEDESJEGY;Teszt", code="AMOUNT_INVALID"),
        Entry("error", "2026-06-04;1.234,56;HUF;KETFELE ELVALASZTO;Teszt", code="AMOUNT_INVALID"),
        row(Tx(date(2026, 6, 5), Decimal("-990"), "HUF", "KISBETUS PENZNEM", "Teszt"), override={"penznem": "huf"}),
        Entry("error", "2026-06-05;-990;abc;NEM ISO PENZNEM;Teszt", code="CURRENCY_INVALID"),
        row(Tx(date(2026, 6, 6), Decimal("-100"), "HUF", LONG_500, "Teszt")),
        Entry("error", f"2026-06-06;-100;HUF;{LONG_501};Teszt", code="DESCRIPTION_TOO_LONG"),
        row(Tx(date(2026, 6, 7), Decimal("-100"), "HUF", "LEGHOSSZABB PARTNER", PARTNER_200)),
        Entry("error", f"2026-06-07;-100;HUF;TUL HOSSZU PARTNER;{PARTNER_201}", code="PARTNER_TOO_LONG"),
        row(Tx(date(2026, 6, 8), Decimal("-250"), "HUF", "SZOKOZOK A MEZOK KORUL", "Teszt"),
            override={"datum": " 2026-06-08 ", "osszeg": " -250 ", "leiras": "  SZOKOZOK A MEZOK KORUL "}),
    ]
    s.append(Sample("37-hatarertekek.csv",
                    "Határértékek: szökőnap, dátumtartomány, maximális/minimális összeg, előjel, "
                    "ezreselválasztó, kisbetűs pénznem, 500/200 karakteres mezők, szóközök a mezők körül.",
                    entries=e37))

    r38 = rng_for("38")
    txs38 = generate(r38, date(2024, 10, 1), date(2024, 10, 10), 3)
    e38 = inject_errors(r38, txs38, [
        ("FIELD_COUNT", "missing"), ("FIELD_COUNT", "extra"),
        ("ROW_MALFORMED", "unterminated"), ("ROW_MALFORMED", "junk_after_quote"),
        ("ROW_MALFORMED", "too_long"), ("DESCRIPTION_MISSING", "spaces"),
    ])
    quoted_empty = Tx(date(2024, 10, 10), Decimal("-1990"), "HUF", "IDEZOJELES URES PARTNER", "")
    e38.append(Entry("row", '2024-10-10;-1990;HUF;"IDEZOJELES URES PARTNER";""', quoted_empty))
    s.append(Sample("38-hibas-sorszerkezet.csv",
                    "Sorszerkezeti hibák: kevés/sok mező, lezáratlan idézőjel, szemét a záró idézőjel után, "
                    "10 000 karakternél hosszabb sor, csak szóközből álló leírás.", entries=e38))
    return s


# ---------------------------------------------------------------------- expected

def money(d: Decimal) -> str:
    return str(d.quantize(CENT))


def monthly_totals(txs: list[Tx]) -> dict:
    acc: dict[str, dict[str, dict]] = defaultdict(dict)
    for tx in txs:
        month = f"{tx.day.year}-{tx.day.month:02d}"
        cur = tx.currency.upper()
        slot = acc[month].setdefault(cur, {"count": 0, "income": Decimal(0), "expense": Decimal(0)})
        slot["count"] += 1
        slot["income" if tx.amount > 0 else "expense"] += tx.amount
    out = {}
    for month in sorted(acc):
        out[month] = {}
        for cur in sorted(acc[month]):
            v = acc[month][cur]
            out[month][cur] = {"count": v["count"], "income": money(v["income"]),
                               "expense": money(v["expense"]), "net": money(v["income"] + v["expense"])}
    return out


def expected_for(sample: Sample) -> dict:
    if sample.failure:
        return {"status": "FAILED", "failure": sample.failure}
    line = 1  # header
    valid: list[Tx] = []
    errors = []
    for e in sample.entries:
        line += 1
        if e.kind == "row":
            valid.append(e.tx)
        elif e.kind == "error":
            errors.append({"line": line, "code": e.code})
    total = len(valid) + len(errors)
    return {
        "status": "COMPLETED_WITH_ERRORS" if errors else "COMPLETED",
        "total_rows": total,
        "imported": len(valid),
        "duplicates": 0,
        "errors": len(errors),
        "error_lines": errors,
        "monthly_totals": monthly_totals(valid),
    }


SCENARIOS = (
    ("ujrafeltoltes-ugyanaz-a-fajl",
     "Ugyanazt a fájlt kétszer tölti fel ugyanaz a felhasználó: a második importban minden sor duplikátum.",
     (("anna", "02-egy-honap-2026-08.csv"), ("anna", "02-egy-honap-2026-08.csv"))),
    ("atfedo-exportok",
     "Két, időben átfedő export: a második importban csak az átfedés nélküli napok tételei újak.",
     (("anna", "20-atfedes-oktober.csv"), ("anna", "21-atfedes-okt15-nov15.csv"))),
    ("hibas-majd-javitott",
     "Hibás fájl, majd a javított változata: másodszorra csak a korábban hibás sorok kerülnek be.",
     (("anna", "30-hibas-sorok.csv"), ("anna", "31-hibas-sorok-javitott.csv"))),
    ("mas-formatum-ugyanazok-a-tetelek",
     "Ugyanazok a tételek más formázással (dátum, tizedesjel, ezreselválasztó, BOM, sorvég): "
     "a normalizálás miatt mind duplikátum.",
     (("anna", "06-bom-crlf.csv"), ("anna", "07-magyar-datum-tizedespont.csv"))),
    ("ket-felhasznalo-ugyanaz-a-fajl",
     "Két különböző felhasználó ugyanazt a fájlt tölti fel: felhasználók között nincs duplikátumszűrés.",
     (("anna", "02-egy-honap-2026-08.csv"), ("bela", "02-egy-honap-2026-08.csv"))),
)


def simulate(samples: dict[str, Sample]) -> list[dict]:
    out = []
    for name, description, steps in SCENARIOS:
        accounts: dict[str, set[str]] = defaultdict(set)
        rendered_steps = []
        for user, file in steps:
            sample = samples[file]
            seen_in_file: Counter = Counter()
            imported = duplicates = 0
            for e in sample.entries:
                if e.kind != "row":
                    continue
                key = canonical(e.tx)
                fp = f"{key}#{seen_in_file[key]}"
                seen_in_file[key] += 1
                if fp in accounts[user]:
                    duplicates += 1
                else:
                    accounts[user].add(fp)
                    imported += 1
            exp = expected_for(sample)
            rendered_steps.append({
                "user": user,
                "file": file,
                "expected": {"status": exp["status"], "total_rows": exp["total_rows"],
                             "imported": imported, "duplicates": duplicates, "errors": exp["errors"]},
            })
        out.append({"name": name, "description": description, "steps": rendered_steps})
    return out


def build_manifest(samples: list[Sample]) -> dict:
    by_name = {s.name: s for s in samples}
    return {
        "format_version": FORMAT_VERSION,
        "spec": "docs/csv-formatum.md",
        "generator": "tools/gen_csv.py samples",
        "seed": SEED,
        "note": "A fájlonkénti 'expected' üres felhasználói fiókba történő importot feltételez.",
        "files": {s.name: {"description": s.description, "size_bytes": len(s.content()),
                           "expected": expected_for(s)} for s in samples},
        "scenarios": simulate(by_name),
    }


def build_readme(manifest: dict) -> str:
    lines = [
        "# CSV-mintafájlok",
        "",
        "A fájlokat a `tools/gen_csv.py samples` parancs állítja elő **determinisztikusan**: azonos",
        "seed mellett bájtra azonos kimenetet ad. Kézzel ne szerkeszd őket. Módosítás után futtasd újra",
        "a generátort; a CI a `--check` kapcsolóval ellenőrzi, hogy a repóban lévő fájlok naprakészek.",
        "",
        "A formátum leírása: [`docs/csv-formatum.md`](../docs/csv-formatum.md). Az elvárt eredmények",
        "géppel olvasható formában a [`manifest.json`](manifest.json) fájlban vannak; ezekhez mérik",
        "a rendszert a tesztek.",
        "",
        "A fájlonkénti elvárás üres felhasználói fiókba történő importot feltételez. Valódi banki adat",
        "nincs a mappában, minden tétel szintetikus.",
        "",
        "## Fájlok",
        "",
        "| Fájl | Mit tesztel | Várt állapot | Sorok | Importált | Hibás |",
        "|---|---|---|---:|---:|---:|",
    ]
    for name, f in manifest["files"].items():
        e = f["expected"]
        status = e["status"] + (f" ({e['failure']})" if "failure" in e else "")
        lines.append(f"| `{name}` | {f['description']} | {status} | {e.get('total_rows', '–')} | "
                     f"{e.get('imported', '–')} | {e.get('errors', '–')} |")
    lines += ["", "## Forgatókönyvek (egymás utáni feltöltések)", ""]
    for sc in manifest["scenarios"]:
        lines.append(f"**{sc['name']}** – {sc['description']}")
        lines.append("")
        for i, st in enumerate(sc["steps"], 1):
            e = st["expected"]
            lines.append(f"{i}. `{st['user']}` feltölti: `{st['file']}` → importált: {e['imported']}, "
                         f"duplikátum: {e['duplicates']}, hibás: {e['errors']}")
        lines.append("")
    lines += [
        "## Nagy fájlok terheléses és helyreállítási próbákhoz",
        "",
        "A nagy fájlok nincsenek a repóban (a `perf/` mappa gitignore-olt); igény szerint generáld őket:",
        "",
        "```bash",
        "python3 tools/gen_csv.py perf --rows 100000  --out samples/perf/perf-100k.csv",
        "python3 tools/gen_csv.py perf --rows 1000000 --out samples/perf/perf-1m.csv     # kb. 48 MB",
        "python3 tools/gen_csv.py perf --rows 2000000 --out samples/perf/perf-2m.csv     # kb. 95 MB",
        "python3 tools/gen_csv.py perf --rows 200000  --error-rate 0.001 --out samples/perf/perf-200k-hibas.csv",
        "```",
        "",
        "Minden nagy fájl mellé `.expected.json` is készül a várt sorszámokkal, így egy megszakított,",
        "majd folytatott import eredménye (összes = importált + duplikátum + hibás) ellenőrizhető.",
        "",
    ]
    return "\n".join(lines)


def manifest_bytes(manifest: dict) -> bytes:
    return (json.dumps(manifest, ensure_ascii=False, indent=2) + "\n").encode("utf-8")


def cmd_samples(directory: Path, check: bool) -> int:
    samples = build_samples()
    manifest = build_manifest(samples)
    outputs = {s.name: s.content() for s in samples}
    outputs["manifest.json"] = manifest_bytes(manifest)
    outputs["README.md"] = build_readme(manifest).encode("utf-8")
    if check:
        stale = [n for n, data in outputs.items()
                 if not (directory / n).is_file() or (directory / n).read_bytes() != data]
        extra = sorted(p.name for p in directory.glob("*.csv") if p.name not in outputs)
        for n in stale:
            print(f"STALE   {directory / n}")
        for n in extra:
            print(f"UNKNOWN {directory / n} (not produced by the generator)")
        if stale or extra:
            print("Samples are out of date: run `python3 tools/gen_csv.py samples`.")
            return 1
        print(f"OK: {len(outputs)} files in {directory} are up to date.")
        return 0
    directory.mkdir(parents=True, exist_ok=True)
    for n, data in outputs.items():
        (directory / n).write_bytes(data)
    print(f"Wrote {len(samples)} samples, manifest.json and README.md to {directory}")
    return 0


# -------------------------------------------------------------------------- perf

PERF_ERRORS = (("AMOUNT_INVALID", "text"), ("DATE_INVALID", "month13"), ("CURRENCY_INVALID", "ft"),
               ("FIELD_COUNT", "missing"))


def cmd_perf(rows_wanted: int, out: Path, seed: int, error_rate: float,
             start: date, end: date) -> int:
    rng = rng_for(f"perf:{rows_wanted}:{error_rate}", seed)
    span = (end - start).days + 1
    base, extra = divmod(rows_wanted, span)
    weights = [m.weight for m in DAILY]
    out.parent.mkdir(parents=True, exist_ok=True)
    written = valid = 0
    errors: Counter = Counter()
    with out.open("w", encoding="utf-8", newline="") as fh:
        fh.write(";".join(HEADER) + "\n")
        for i, d in enumerate(days(start, end)):
            target = base + (1 if i < extra else 0)
            todays = recurring(rng, d)[:target]
            while len(todays) < target:
                todays.append(make_tx(rng, d, rng.choices(DAILY, weights=weights)[0]))
            for tx in todays:
                if error_rate and rng.random() < error_rate:
                    code, variant = PERF_ERRORS[rng.randrange(len(PERF_ERRORS))]
                    fh.write(broken(tx, code, variant).text + "\n")
                    errors[code] += 1
                else:
                    fh.write(render([fields_for(tx)[c] for c in HEADER]) + "\n")
                    valid += 1
                written += 1
    expected = {
        "file": out.name,
        "generator": f"tools/gen_csv.py perf --rows {rows_wanted} --seed {seed} --error-rate {error_rate}",
        "expected": {"status": "COMPLETED_WITH_ERRORS" if errors else "COMPLETED", "total_rows": written,
                     "imported": valid, "duplicates": 0, "errors": sum(errors.values()),
                     "errors_by_code": dict(sorted(errors.items()))},
        "size_bytes": out.stat().st_size,
    }
    out.with_suffix(".expected.json").write_text(json.dumps(expected, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote {written} rows ({out.stat().st_size / 1e6:.1f} MB) to {out}")
    return 0


# --------------------------------------------------------------------------- cli

def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = p.add_subparsers(dest="cmd", required=True)
    ps = sub.add_parser("samples", help="(re)generate the committed sample files and manifest")
    ps.add_argument("--dir", type=Path, default=Path(__file__).resolve().parent.parent / "samples")
    ps.add_argument("--check", action="store_true", help="only verify that the files are up to date")
    pp = sub.add_parser("perf", help="generate a large valid file for load and recovery tests")
    pp.add_argument("--rows", type=int, required=True)
    pp.add_argument("--out", type=Path, required=True)
    pp.add_argument("--seed", type=int, default=SEED)
    pp.add_argument("--error-rate", type=float, default=0.0)
    pp.add_argument("--start", type=date.fromisoformat, default=date(2021, 1, 1))
    pp.add_argument("--end", type=date.fromisoformat, default=date(2022, 12, 31))
    a = p.parse_args(argv)
    if a.cmd == "samples":
        return cmd_samples(a.dir, a.check)
    if a.rows <= 0 or not 0 <= a.error_rate < 1 or a.end < a.start:
        p.error("invalid --rows/--error-rate/--start/--end")
    return cmd_perf(a.rows, a.out, a.seed, a.error_rate, a.start, a.end)


if __name__ == "__main__":
    sys.exit(main())
