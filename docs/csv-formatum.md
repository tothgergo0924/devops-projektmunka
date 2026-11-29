# CSV-formátum (`generic`, 1. verzió)

Ez a Kiadásfigyelő egyetlen támogatott importformátuma. Általános, bankfüggetlen leírás:
egy tetszőleges banki export néhány oszlop átnevezésével erre hozható. A szabályok
pontosan meghatározzák, mikor érvényes egy sor; a backend parsere és a
`samples/manifest.json` elvárt eredményei ugyanezekre épülnek.

## Fájlszint

| Szabály | Részlet | Hiba esetén |
|---|---|---|
| Kódolás | UTF-8; a fájl elején álló BOM (`EF BB BF`) megengedett és figyelmen kívül marad | `ENCODING_INVALID` → a job `FAILED` |
| Üres fájl | 0 bájt, vagy csak whitespace | `EMPTY_FILE` → `FAILED` |
| Sorvég | `LF` vagy `CRLF`; a sor végi `CR` levágódik | – |
| Elválasztó | pontosvessző (`;`) | – |
| Fejléc | az **első sor** a fejléc | `HEADER_INVALID` → `FAILED` |
| Méret | nincs rögzített 5 MB-os korlát; a felső határt a `expense.import.max-file-size` beállítás adja (alapértelmezés: 200 MB) | HTTP 413 |

Fájlszintű hibánál egyetlen tétel sem kerül be, a job `FAILED` állapotú, az ok a
`failure` mezőben olvasható.

## Fejléc

- Kötelező oszlopok: `datum`, `osszeg`, `penznem`, `leiras`, `partner`.
- Az oszlopok sorrendje tetszőleges.
- Az oszlopnevek összevetése kis- és nagybetűtől, a körülöttük lévő szóközöktől és az
  ékezetektől függetlenül történik (Unicode NFD-bontás után az ékezetjelek elhagyásával).
  A `Dátum;Összeg;Pénznem;Leírás;Partner` fejléc tehát érvényes.
- Ismeretlen további oszlopok megengedettek, és figyelmen kívül maradnak.
- Hiányzó kötelező oszlop vagy egy oszlopnév kétszeri előfordulása: `HEADER_INVALID`.

## Sorok tagolása

- Az üres vagy csak whitespace-t tartalmazó sorokat a feldolgozó **kihagyja**; ezek nem
  számítanak bele a sorok számába. A sorszámozás viszont fizikai: a fejléc az 1. sor.
- Mezőhatároló a `;`. Egy mező idézőjelbe tehető (`"…"`); idézőjelen belül a `;`
  közönséges karakter, a `""` egy `"` karaktert jelöl.
- A záró idézőjel után csak whitespace állhat a következő `;`-ig vagy a sor végéig.
- Idézőjelen belüli sortörés **nem támogatott**: a soronkénti darabolás miatt egy
  lezáratlan idézőjel hibás sort jelent.
- Idézőjel nélküli mezőben a `"` közönséges karakter.
- Minden mező értékéről a feldolgozó levágja a kezdő és záró whitespace-t.

## Mezők

| Mező | Érvényes érték | Hibakód |
|---|---|---|
| `datum` | `ÉÉÉÉ-HH-NN` vagy `ÉÉÉÉ.HH.NN.` (a záró pont elhagyható); létező naptári nap 1900-01-01 és 2100-12-31 között | `DATE_INVALID` |
| `osszeg` | Opcionális `+` vagy `-` előjel, számjegyek, legfeljebb egy tizedesjel (`,` vagy `.`), utána 1–2 tizedesjegy. A whitespace (szóköz, `U+00A0`, `U+202F`) ezreselválasztóként megengedett, és elhagyódik. Más ezreselválasztó (például `1.234,56`) nem megengedett. | `AMOUNT_INVALID` |
| `osszeg` | 0 < \|összeg\| ≤ 999 999 999,99. A negatív összeg kiadás, a pozitív bevétel. | `AMOUNT_OUT_OF_RANGE` |
| `penznem` | Háromjegyű ISO 4217 kód, kis- és nagybetűtől függetlenül (a tárolt alak nagybetűs) | `CURRENCY_INVALID` |
| `leiras` | Nem üres, legfeljebb 500 karakter | `DESCRIPTION_MISSING`, `DESCRIPTION_TOO_LONG` |
| `partner` | Üres is lehet, legfeljebb 200 karakter | `PARTNER_TOO_LONG` |

A karakterszám Unicode-kódpontban értendő.

## Sorhibák sorrendje

Egy sorhoz egyetlen hibakód tartozik, az első teljesülő szabály szerint:

1. `ROW_MALFORMED`: hibás idézőjelezés, vagy 10 000 karakternél hosszabb sor;
2. `FIELD_COUNT`: a mezők száma eltér a fejlécétől;
3. `DATE_INVALID`;
4. `AMOUNT_INVALID`, majd `AMOUNT_OUT_OF_RANGE`;
5. `CURRENCY_INVALID`;
6. `DESCRIPTION_MISSING`, majd `DESCRIPTION_TOO_LONG`;
7. `PARTNER_TOO_LONG`.

A hibás sor nem kerül be; a sorszáma és a hibakódja letölthető hibalistába kerül. Ha van
hibás sor, a job állapota `COMPLETED_WITH_ERRORS`, egyébként `COMPLETED`.

## Duplikátumszűrés (ujjlenyomat)

Minden érvényes sorból kanonikus kulcs készül:

- dátum ISO alakban (`2026-10-05`);
- összeg két tizedesre (`-12345.00`);
- pénznem nagybetűvel;
- normalizált leírás és normalizált partner. A normalizálás lépései: Unicode NFC, a szélek
  levágása, minden whitespace-sorozat cseréje egy szóközre, kisbetűsítés.

A fájlon belüli **előfordulási index** az azonos kanonikus kulcsú érvényes sorokat
számozza 0-tól, a fájlbeli sorrendben.

`fingerprint = SHA-256(felhasználó | kanonikus kulcs | előfordulási index)`

Az adatbázis `UNIQUE (user_id, fingerprint)` kulcsa miatt:

- ugyanaz a fájl újrafeltöltve csak duplikátumot ad;
- két azonos tétel egy fájlon belül (két egyforma kávé ugyanazon a napon) két külön tétel marad;
- ugyanazok a tételek más formázással (más dátumformátum, tizedesjel vagy ezreselválasztó)
  szintén duplikátumnak számítanak;
- különböző felhasználók adatai között nincs duplikátumszűrés.

Minden importra teljesül az invariáns: **összes sor = importált + duplikátum + hibás**.

## Példa

```csv
datum;osszeg;penznem;leiras;partner
2026-10-01;-8950;HUF;BKK HAVI BERLET;BKK
2026-10-02;-4590;HUF;LIDL ARUHAZ 0012 BUDAPEST;Lidl
2026-10-10;650000;HUF;MUNKABER - PELDA KFT.;Példa Kft.
2026-10-12;-11,99;EUR;"STEAM PURCHASE; ""ajándék""";Valve
```

A mintafájlok és az elvárt eredményeik a `samples/` mappában vannak; lásd a
`samples/README.md` fájlt.
