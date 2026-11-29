# CSV-mintafájlok

A fájlokat a `tools/gen_csv.py samples` parancs állítja elő **determinisztikusan**: azonos
seed mellett bájtra azonos kimenetet ad. Kézzel ne szerkeszd őket. Módosítás után futtasd újra
a generátort; a CI a `--check` kapcsolóval ellenőrzi, hogy a repóban lévő fájlok naprakészek.

A formátum leírása: [`docs/csv-formatum.md`](../docs/csv-formatum.md). Az elvárt eredmények
géppel olvasható formában a [`manifest.json`](manifest.json) fájlban vannak; ezekhez mérik
a rendszert a tesztek.

A fájlonkénti elvárás üres felhasználói fiókba történő importot feltételez. Valódi banki adat
nincs a mappában, minden tétel szintetikus.

## Fájlok

| Fájl | Mit tesztel | Várt állapot | Sorok | Importált | Hibás |
|---|---|---|---:|---:|---:|
| `01-minimal.csv` | Öt egyszerű, érvényes tétel (ISO dátum, tizedesvessző). | COMPLETED | 5 | 5 | 0 |
| `02-egy-honap-2026-08.csv` | Egy teljes hónap tipikus forgalommal (2026. augusztus). | COMPLETED | 207 | 207 | 0 |
| `03-negyedev-2026-q2.csv` | Egy negyedév (2026. április–június), havi kimutatás teszteléséhez. | COMPLETED | 616 | 616 | 0 |
| `04-teljes-ev-2025.csv` | Egy teljes év (2025), nagyobb, de még commitolható méret. | COMPLETED | 2414 | 2414 | 0 |
| `05-tobb-penznem-2026-07.csv` | HUF mellett EUR, USD, GBP és CHF tételek; egy kisbetűs (eur) pénznemkód is. | COMPLETED | 131 | 131 | 0 |
| `06-bom-crlf.csv` | UTF-8 BOM és Windows-sorvég (CRLF). | COMPLETED | 58 | 58 | 0 |
| `07-magyar-datum-tizedespont.csv` | Ugyanazok a tételek, mint a 06-ban, de magyar dátummal (2026.03.05.), tizedesponttal és szóköz/NBSP ezreselválasztóval. A 06 után feltöltve minden sor duplikátum. | COMPLETED | 58 | 58 | 0 |
| `08-idezojeles-mezok.csv` | Idézőjeles mezők: pontosvessző és dupla idézőjel a leírásban és a partnerben, illetve teljesen idézőjelezett sorok. | COMPLETED | 37 | 37 | 0 |
| `09-ekezetes-szovegek.csv` | Magyar ékezetek (ő, ű), nagybetűs ékezetek, €, gondolatjel. | COMPLETED | 38 | 38 | 0 |
| `10-felcserelt-oszlopok-ekezetes-fejlec.csv` | Eltérő oszlopsorrend és ékezetes, nagybetűs fejléc (Leírás;Összeg;Dátum;Partner;Pénznem). | COMPLETED | 48 | 48 | 0 |
| `11-azonos-tetelek-egy-napon.csv` | Azonos tételek ugyanazon a napon (3 kávé, 2 jegy): mind külön tétel, nem duplikátum. | COMPLETED | 7 | 7 | 0 |
| `12-ures-partner.csv` | Minden harmadik sorban üres a partner mező (érvényes). | COMPLETED | 36 | 36 | 0 |
| `13-extra-oszlop.csv` | Ismeretlen plusz oszlop (megjegyzes): figyelmen kívül marad. | COMPLETED | 36 | 36 | 0 |
| `14-ures-sorok.csv` | Üres és csak whitespace-t tartalmazó sorok a fájl közepén és végén: kimaradnak, nem számítanak sornak. | COMPLETED | 23 | 23 | 0 |
| `20-atfedes-oktober.csv` | Átfedő exportok, első rész: 2026. október 1–31. | COMPLETED | 205 | 205 | 0 |
| `21-atfedes-okt15-nov15.csv` | Átfedő exportok, második rész: 2026. október 15. – november 15. A 20 után feltöltve az október 15–31. közötti sorok duplikátumok. | COMPLETED | 223 | 223 | 0 |
| `30-hibas-sorok.csv` | Vegyes sorhibák (dátum, összeg, pénznem, leírás, mezőszám, idézőjel): részleges import. | COMPLETED_WITH_ERRORS | 93 | 81 | 12 |
| `31-hibas-sorok-javitott.csv` | A 30 javított változata. A 30 után feltöltve csak a korábban hibás sorok kerülnek be, a többi duplikátum. | COMPLETED | 93 | 93 | 0 |
| `32-hianyzo-oszlop-a-fejlecben.csv` | A fejlécből hiányzik a penznem oszlop. | FAILED (HEADER_INVALID) | – | – | – |
| `33-ures-fajl.csv` | 0 bájtos fájl. | FAILED (EMPTY_FILE) | – | – | – |
| `34-csak-fejlec.csv` | Csak fejléc, adatsor nélkül: sikeres, 0 tétel. | COMPLETED | 0 | 0 | 0 |
| `35-latin2-kodolas.csv` | Windows-1250 (Latin-2) kódolású fájl ékezetekkel: nem UTF-8. | FAILED (ENCODING_INVALID) | – | – | – |
| `36-vesszo-elvalaszto.csv` | Vessző az elválasztó pontosvessző helyett. | FAILED (HEADER_INVALID) | – | – | – |
| `37-hatarertekek.csv` | Határértékek: szökőnap, dátumtartomány, maximális/minimális összeg, előjel, ezreselválasztó, kisbetűs pénznem, 500/200 karakteres mezők, szóközök a mezők körül. | COMPLETED_WITH_ERRORS | 22 | 11 | 11 |
| `38-hibas-sorszerkezet.csv` | Sorszerkezeti hibák: kevés/sok mező, lezáratlan idézőjel, szemét a záró idézőjel után, 10 000 karakternél hosszabb sor, csak szóközből álló leírás. | COMPLETED_WITH_ERRORS | 38 | 32 | 6 |

## Forgatókönyvek (egymás utáni feltöltések)

**ujrafeltoltes-ugyanaz-a-fajl** – Ugyanazt a fájlt kétszer tölti fel ugyanaz a felhasználó: a második importban minden sor duplikátum.

1. `anna` feltölti: `02-egy-honap-2026-08.csv` → importált: 207, duplikátum: 0, hibás: 0
2. `anna` feltölti: `02-egy-honap-2026-08.csv` → importált: 0, duplikátum: 207, hibás: 0

**atfedo-exportok** – Két, időben átfedő export: a második importban csak az átfedés nélküli napok tételei újak.

1. `anna` feltölti: `20-atfedes-oktober.csv` → importált: 205, duplikátum: 0, hibás: 0
2. `anna` feltölti: `21-atfedes-okt15-nov15.csv` → importált: 105, duplikátum: 118, hibás: 0

**hibas-majd-javitott** – Hibás fájl, majd a javított változata: másodszorra csak a korábban hibás sorok kerülnek be.

1. `anna` feltölti: `30-hibas-sorok.csv` → importált: 81, duplikátum: 0, hibás: 12
2. `anna` feltölti: `31-hibas-sorok-javitott.csv` → importált: 12, duplikátum: 81, hibás: 0

**mas-formatum-ugyanazok-a-tetelek** – Ugyanazok a tételek más formázással (dátum, tizedesjel, ezreselválasztó, BOM, sorvég): a normalizálás miatt mind duplikátum.

1. `anna` feltölti: `06-bom-crlf.csv` → importált: 58, duplikátum: 0, hibás: 0
2. `anna` feltölti: `07-magyar-datum-tizedespont.csv` → importált: 0, duplikátum: 58, hibás: 0

**ket-felhasznalo-ugyanaz-a-fajl** – Két különböző felhasználó ugyanazt a fájlt tölti fel: felhasználók között nincs duplikátumszűrés.

1. `anna` feltölti: `02-egy-honap-2026-08.csv` → importált: 207, duplikátum: 0, hibás: 0
2. `bela` feltölti: `02-egy-honap-2026-08.csv` → importált: 207, duplikátum: 0, hibás: 0

## Nagy fájlok terheléses és helyreállítási próbákhoz

A nagy fájlok nincsenek a repóban (a `perf/` mappa gitignore-olt); igény szerint generáld őket:

```bash
python3 tools/gen_csv.py perf --rows 100000  --out samples/perf/perf-100k.csv
python3 tools/gen_csv.py perf --rows 1000000 --out samples/perf/perf-1m.csv     # kb. 48 MB
python3 tools/gen_csv.py perf --rows 2000000 --out samples/perf/perf-2m.csv     # kb. 95 MB
python3 tools/gen_csv.py perf --rows 200000  --error-rate 0.001 --out samples/perf/perf-200k-hibas.csv
```

Minden nagy fájl mellé `.expected.json` is készül a várt sorszámokkal, így egy megszakított,
majd folytatott import eredménye (összes = importált + duplikátum + hibás) ellenőrizhető.
