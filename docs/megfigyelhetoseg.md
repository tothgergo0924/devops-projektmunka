# Megfigyelhetőség

## Mit gyűjtünk

| Jel | Honnan | Hová |
|---|---|---|
| Metrikák | Spring Boot Actuator (`/actuator/prometheus`), 15 s-onként | Prometheus |
| Saját metrika | `expense_import_duration_seconds`: egy import ideje a feltöltéstől a feldolgozás végéig | Prometheus |
| Pod-állapot, újraindulások | kube-state-metrics | Prometheus |
| Logok | JSON (ECS formátum) a konténer kimenetén, a Grafana Alloy gyűjti | Loki |

Minden a Grafanában látszik (<http://localhost:3000>), a „Kiadásfigyelő” dashboardon,
környezetenként. A beállítások a `deploy/monitoring/` mappában vannak.

## SLO-k és riasztások

| | SLO | SLI (mit mérünk) | Riasztás |
|---|---|---|---|
| 1 | Az API-kérések legalább **99,5%-a** nem 5xx | 5xx kérések / összes `/api` kérés | `ApiErrorRateHigh`: 5 perces átlagban 5% fölött, 2 percig |
| 2 | A legfeljebb 10 000 soros importok legalább **99%-a** 60 s-on belül elkészül | 60 s alatt kész kis importok / összes kis import | `ImportsTooSlow`: 30 perc alatt 1%-nál több lassú |

- **Hibakeret:** a 99,5% azt jelenti, hogy a kérések 0,5%-a hibázhat. A dashboard „Hibakeret maradék” panelje mutatja, mennyi maradt belőle.
- **Miért 5%:** ennyi hiba tízszer gyorsabban fogyasztja a hibakeretet a megengedettnél, és ez már beavatkozást igényel. A 2 perces várakozás kiszűri a pillanatnyi kiugrásokat.
- **Hol látszik a riasztás:** a Prometheusban (<http://localhost:9090>) és a Grafanában. Helyi környezetben értesítést (e-mail, chat) nem küldünk.

## Dashboard

| Hol | Panelek |
|---|---|
| Felül | A két SLO, a maradék hibakeret, az újraindulások száma |
| Középen | Kérések/s státusz szerint, 5xx-arány a 0,5%-os határral, p95 válaszidő, importidő a 60 s-os határral, befejezett importok, JVM heap |
| Alul | A log figyelmeztetései és hibái, import-események (Loki) |

## Mért eredmények (k6)

Terhelés a stagingen: másodpercenként 5 oldalletöltés és 2 másodpercenként egy kis import.

| Futás | Kérések | Hibás | p95 |
|---|---|---|---|
| Alapterhelés, 5 perc | 1655 | 0% | 23 ms |
| 1. kísérlet alatt, 10 perc (összeomlás és egy 1 milliós import) | 3260 | 0,15% (5 db) | 404 ms |

Mindkettő teljesíti az 1. SLO-t. A kis importok a kísérlet alatt is 30 s alatt maradtak (2. SLO: 100%).
Képek: `bizonyitekok/dashboard-k6-alap.png`, `dashboard-kiserlet1.png`.

## Korlátok

- A riasztás 5 perces átlagot néz, ezért egy hirtelen hiba kb. 5 perc múlva tüzel (lásd a 2. kísérletet).
- A Loki egy példányban fut, a logok a Loki újraindulásakor elvesznek. A metrikák 7 napig maradnak meg.
- Kis forgalomnál egyetlen hiba is nagy arányt jelent, ezért a küszöbök szándékosan nem túl érzékenyek.
