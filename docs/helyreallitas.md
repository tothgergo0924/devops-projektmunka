# Megbízhatóság és helyreállítás

## Ami automatikusan véd

| Hiba | Mi véd |
|---|---|
| Egy pod leáll | 2 példány fut; a Kubernetes újraindítja a podot; a Service csak a kész podokra küld forgalmat |
| A feldolgozó pod import közben leáll | 60 s után egy másik példány átveszi az importot, és onnan folytatja; duplikátum nem keletkezik |
| Az új verzió nem indul el | Fokozatos csere: az új pod csak akkor kap forgalmat, ha kész, a régi addig fut |
| Valaki kézzel átír valamit a klaszterben | Az Argo CD visszaállítja a Gitben leírt állapotot (`bizonyitekok/selfheal.txt`) |
| Tervezett leállítás (új verzió, skálázás) | A pod visszaadja a futó importot, és egy másik azonnal folytatja |

## 1. kísérlet: összeomlás import közben

**Kérdés:** ha a feldolgozó pod összeomlik egy nagy import közben, elkészül-e az import hiány és duplikátum nélkül?

**Menete:** a `tests/experiments/pod_crash.py` feltölt egy 1 000 000 soros fájlt (1000 rész), majd a
feldolgozó pod Java-folyamatát SIGKILL-lel leállítja, így a pod nem tudja visszaadni a munkát.
Közben a k6 terhelést ad.

| Mit mértünk | Eredmény (`bizonyitekok/kiserlet1.txt`) |
|---|---|
| Átvétel az összeomlás után | 61 s (60 s-os határ és egy lekérdezési kör) |
| Folytatás | A 119. résztől, ameddig a leállt pod eljutott |
| Tárolt sorok | 1 000 000, mind különböző, egyezik a várttal |
| Sikertelen kérés a k6 szerint | 5 / 3260 (0,15%), az összeomlás pillanatában a leállt podra küldött kérések |

**Tanulság:** az átvétel ideje a `stale-after` beállítás (60 s). Rövidebb érték gyorsabb átvételt
adna, de egy lassú, de még működő példánytól is elvehetné a munkát.

## 2. kísérlet: hibás kiadás és visszaállítás

**Kérdés:** ha hibás kiadás kerül ki, észreveszi-e a monitoring, és mennyi idő alatt áll helyre `git revert`-tel?

**Menete:** k6-terhelés mellett egy commit csak olvashatóra állította az adatbázis-kapcsolatot a
stagingen (`SPRING_DATASOURCE_HIKARI_READONLY=true`). Az alkalmazás elindul, a readiness rendben van,
de minden írás 500-as hibát ad. A riasztás után `git revert` következett. Az idővonalat a
`tests/experiments/watch.py` írta.

| Idő | Esemény (`bizonyitekok/kiserlet2-idovonal.txt`) |
|---|---|
| 18:55 | Az Argo CD kiteszi a hibás commitot (`f7e8d48`) |
| 18:56 | Az 5xx-arány kb. 9%: minden feltöltés hibás |
| 18:59 | Riasztás: `pending` |
| 19:01 | Riasztás: `firing` → `git revert`, push |
| 19:02 | Az Argo CD kiteszi a revertet (`43fcc46`), az 5xx-arány 0% |
| 19:05 | A riasztás megszűnik |

| Mérőszám | Érték |
|---|---|
| A hiba kezdetétől az észlelésig (`firing`) | kb. 5 perc |
| A reverttől a helyreállásig | kb. 1 perc |
| Hibás időszak összesen | kb. 6 perc |

Képek: `argocd-kiserlet2-history.png`, `riasztas-kiserlet2-*.png`, `dashboard-kiserlet2-*.png`, `loki-kiserlet2-hibak.png`.

**Tanulságok**

- A readiness nem fogta meg a hibát, mert az olvasás működött. Egy telepítés utáni gyors teszt (`tests/e2e.py --smoke`) azonnal jelezte volna.
- Az észlelés lassabb volt, mint a javítás: a riasztás 5 perces átlagot néz és 2 percig vár. Rövidebb ablakkal gyorsabb, de zajosabb lenne.
- A 6 perces hiba a 3 órás ablakban elfogyasztotta a hibakeretet (`dashboard-kiserlet2-utana.png`).

## Helyreállítási eljárások

| Helyzet | Teendő | Ellenőrzés |
|---|---|---|
| Hibás kiadás | `git revert <commit>`, majd push. Stagingnél a CI `deploy(staging): …` commitja, prodnál a saját kiadási commit | Argo CD: `Synced`, `Healthy`; dashboard: 0% 5xx |
| Pod vagy import elakadt | Automatikus. Ha mégis kell: `kubectl -n <namespace> rollout restart deployment/kiadasfigyelo` | `kubectl get pods`, import-események a dashboardon |
| Kézi eltérés a klaszterben | Automatikus, az Argo CD visszaállítja | Argo CD: `Synced` |
| A teljes környezet elveszett | `cd infra/tofu && tofu apply`. Az adatok elvesznek, mert mentés nincs | A README „Kubernetes” lépései |
