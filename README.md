# Kiadásfigyelő

Személyes költségkövető: a bankszámla CSV-exportjának feltöltése után a rendszer a háttérben
feldolgozza a tételeket, kiszűri a duplikátumokat, szabályok alapján kategorizál, és havi
összesítőt mutat. DevOps projektmunka.

**Dokumentáció:** [architektúra és döntések](docs/architektura.md) ·
[megfigyelhetőség](docs/megfigyelhetoseg.md) · [megbízhatóság és helyreállítás](docs/helyreallitas.md) ·
[AI-használat](docs/ai-hasznalat.md) · [bizonyítékok](docs/bizonyitekok/README.md) ·
[CSV-formátum](docs/csv-formatum.md)

## Futtatás helyben

Előfeltétel: Docker Desktop.

```powershell
Copy-Item .env.example .env     # utána írj be egy tetszőleges jelszót a .env-be
docker compose up --build
```

Ezután a felület a <http://localhost:8080> címen érhető el: regisztrálj, majd tölts fel
egy fájlt a `samples/` mappából (például `02-egy-honap-2026-08.csv`).

A futó rendszer végponttól végpontig tartó ellenőrzése (Python 3, külső csomag nélkül):

```powershell
python tests/e2e.py                       # a teljes készlet a http://localhost:8080 ellen
python tests/e2e.py --smoke               # rövid ellenőrzés telepítés után
python tests/e2e.py --base-url http://...  # másik környezet ellen
```

## Build és tesztek

Előfeltétel: JDK 21 és futó Docker (az integrációs tesztek Testcontainersszel indítanak
PostgreSQL-t). Node nem kell: a Maven letölti a rögzített verziót.

```powershell
.\mvnw.cmd verify      # Linuxon / WSL-ben: ./mvnw verify
```

A frontend önálló fejlesztéséhez (`frontend` mappában): `npm install --legacy-peer-deps`, majd
`npm start`; a <http://localhost:4200> címen futó felület az `/api` hívásokat a 8080-as
portra továbbítja (`proxy.conf.json`). A kapcsolóra az npm 10 egy peer-függőség-feloldási
hibája miatt van szükség.

## CI (GitHub Actions)

A `.github/workflows/ci.yml` minden push és pull request után lefut:

| Job | Mit csinál |
|---|---|
| `test` | `mvnw verify` (frontend + backend, egység- és Testcontainers-tesztek), mintafájlok ellenőrzése, a Helm chart ellenőrzése mindkét környezetre |
| `security` | Gitleaks a teljes Git-történetre; Trivy a függőségekre (Maven, npm) és a konfigurációra (Dockerfile, Helm chart, OpenTofu), HIGH/CRITICAL esetén bukik; SBOM a forrásról |
| `image` | Image build; Trivy-kapu az image-re; SBOM az image-ről; e2e-teszt a kész image ellen (Compose); main ágon push a GHCR-be `sha-<commit>` taggel |
| `deploy-staging` | Csak main ágon: az új image tagjét és digestjét beírja a `deploy/kiadasfigyelo/values-staging.yaml`-ba, és commitolja (GitOps) |

Az SBOM-ok (CycloneDX) és a tesztriportok a futás artifactjai között tölthetők le. A `docs/`
mappa, a README és a környezetek values-fájljainak változása nem indít új buildet.

## Kubernetes: staging és prod

Egy helyi kind klaszterben két namespace fut (`staging`, `prod`), mindkettőben az alkalmazás
két példányban és saját PostgreSQL. A kívánt állapot a Gitben van, az Argo CD tartja vele
szinkronban a klasztert.

| Mit | Hol | Mivel |
|---|---|---|
| Eszközök: kind, kubectl, Helm, OpenTofu, k6 | `infra/ansible/` | Ansible |
| Klaszter, namespace-ek, adatbázisjelszavak, Argo CD | `infra/tofu/` | OpenTofu |
| Alkalmazás és adatbázis | `deploy/kiadasfigyelo/` | Helm chart, környezetenként egy values-fájl |
| A két Argo CD alkalmazás | `deploy/argocd/` | Argo CD |

**Indítás.** Előfeltétel: WSL 2 (Ubuntu 24.04), Docker Desktop WSL-integrációval, a Dockernek
legalább 8 GB memória. Az Ansible csak Linuxon fut, ezért ezt a részt a WSL-terminálban kell
futtatni, a repó mappájában (például `cd /mnt/c/Users/<név>/Desktop/DEVOPS/devops-projektmunka`):

```bash
# 1. Ansible (egyszer), utána nyiss új terminált
sudo apt update && sudo apt install -y pipx
pipx install ansible-core==2.21.4 && pipx ensurepath

# 2. Az eszközök rögzített verzióval; az ismételt futás nem változtat semmit (changed=0)
ansible-playbook -i infra/ansible/inventory.ini infra/ansible/playbook.yml -K

# 3. Klaszter, namespace-ek, generált adatbázisjelszavak, Argo CD és a két alkalmazás
cd infra/tofu && tofu init && tofu apply
```

| Cím | Mi |
|---|---|
| <http://localhost:8081> | staging |
| <http://localhost:8082> | prod |
| <http://localhost:8090> | Argo CD, felhasználó: `admin`, jelszó: lásd lent |

Ellenőrzés telepítés után: `python3 tests/e2e.py --base-url http://localhost:8081 --smoke`.

**Kiadás.**

- *Staging, automatikusan:* main-push után, ha a CI zöld, a `deploy-staging` job commitolja az
  új image-et a `values-staging.yaml`-ba. Az Argo CD egy percen belül észreveszi, és
  fokozatosan lecseréli a podokat: az új pod csak akkor kap forgalmat, ha kész, a régi csak
  utána áll le.
- *Prod, kézzel:* a staging-en bevált `tag` és `digest` értéket átmásolod a
  `values-prod.yaml`-ba, majd commit és push. Ez a commit nem indít CI-t.
- Mivel a CI is commitol a main ágra, push előtt: `git pull --rebase`.

**Visszaállítás.** A hibás kiadást hozó commitot visszavonod (`git revert <commit>`, majd push):
stagingnél ez a CI `deploy(staging): sha-…` commitja, prodnál a saját kiadási commitod. Az
Argo CD visszaállítja az előző image-et, új build nélkül.

**Titkok.** Az adatbázisjelszavakat az OpenTofu generálja; csak a klaszterben (Secret) és a
helyi, git-ignorált state-fájlban vannak meg. Az Argo CD admin-jelszavát az Argo CD generálja:
`kubectl -n argocd get secret argocd-initial-admin-secret -o jsonpath='{.data.password}' | base64 -d`

**Lebontás.** `cd infra/tofu && tofu destroy`

## Megfigyelhetőség

A klaszterben fut a Prometheus (metrikák, riasztások), a Grafana (dashboard), a Loki (logok)
és a Grafana Alloy, amely a podok logjait a Lokiba küldi. A beállításaik a `deploy/monitoring/`
mappában vannak, a telepítést az OpenTofu végzi (`infra/tofu/monitoring.tf`).

| Cím | Mi |
|---|---|
| <http://localhost:3000> | Grafana, felhasználó: `admin`, jelszó: `tofu output -raw grafana_admin_password` (az `infra/tofu` mappában) |
| <http://localhost:9090> | Prometheus: célpontok, szabályok, riasztások |

A „Kiadásfigyelő” dashboard környezetenként (staging, prod) mutatja a két SLO-t, a maradék
hibakeretet, a forgalmat, a válaszidőt, az importok idejét, valamint a log figyelmeztetéseit és
hibáit.

| SLO | SLI | Riasztás |
|---|---|---|
| Az API-kérések legalább 99,5%-a nem 5xx | `http_server_requests_seconds_count` | `ApiErrorRateHigh`: 2 percig 5% fölötti hibaarány |
| A legfeljebb 10 000 soros importok legalább 99%-a 60 s-on belül elkészül | `expense_import_duration_seconds` (a feltöltéstől a feldolgozás végéig) | `ImportsTooSlow`: az elmúlt 30 percben 1%-nál több lassú kis import |

A klaszterben az alkalmazás JSON-formátumban (ECS) logol, így a Lokiban mezők szerint lehet
szűrni, például: `{namespace="staging", container="app"} | json | log_level="ERROR"`.

## Terheléses teszt és kísérletek

A parancsok WSL-ben, a repó gyökeréből futnak, miközben a klaszter fut.

**Terhelés (k6).** Másodpercenként 5 oldalletöltés és 2 másodpercenként egy kis import (207 sor).
A k6-ot az Ansible telepíti. A végén ellenőrzi, hogy a hibás kérések aránya 0,5% alatt maradt
(1. SLO), és hogy a kérések 95%-a 1 s-on belül válaszolt.

```bash
k6 run -q -e DURATION=5m tests/load/load.js     # prodra: -e BASE_URL=http://localhost:8082
```

**1. kísérlet: összeomlás import közben.** A szkript feltölt egy 1 milliós fájlt, és amikor
az import fut, SIGKILL-lel leállítja annak a podnak a Java-folyamatát, amelyik feldolgozza. Méri,
mikor veszi át egy másik példány, és a végén összeveti a tárolt sorokat a várt számokkal.

```bash
python3 tools/gen_csv.py perf --rows 1000000 --out samples/perf/perf-1m.csv
python3 tests/experiments/pod_crash.py samples/perf/perf-1m.csv
```

**2. kísérlet: hibás kiadás és visszaállítás.** A stagingre egy hibás konfiguráció kerül
(csak olvasható adatbázis-kapcsolat), a riasztás tüzel, majd `git revert` állítja helyre. Az
idővonalat a `tests/experiments/watch.py` írja ki 10 másodpercenként.

A kísérletek menete és eredménye: [docs/helyreallitas.md](docs/helyreallitas.md).

## Szerkezet

| Mappa | Tartalom |
|---|---|
| `frontend/` | Angular 21 felület (Maven-modulként buildelve) |
| `backend/` | Spring Boot alkalmazás és tesztjei |
| `samples/` | CSV-mintafájlok és az elvárt eredmények (`manifest.json`) |
| `tests/` | `e2e.py` (végponttól végpontig), `load/` (k6-terhelés), `experiments/` (a két kísérlet) |
| `tools/` | `gen_csv.py`: a mintafájlok generátora |
| `deploy/` | Helm chart a környezetek values-fájljaival; Argo CD alkalmazások; monitoring-beállítások és dashboard |
| `infra/` | OpenTofu (klaszter, Argo CD, monitoring, titkok), Ansible (eszközök) |
| `docs/` | Architektúra, megfigyelhetőség, helyreállítás, AI-használat, CSV-formátum, bizonyítékok |
