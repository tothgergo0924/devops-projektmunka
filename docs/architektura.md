# Architektúra és döntések

## Az alkalmazás

Személyes költségkövető. A felhasználó feltölti a bankja CSV-exportját, a rendszer a háttérben
feldolgozza, kiszűri a duplikátumokat, szabályok alapján kategorizál, és havi összesítőt mutat.

**Felhasználói folyamatok**

1. **Import:** CSV feltöltése → háttérfeldolgozás → tételek és havi összesítő.
2. **Szabály:** „ha a leírásban LIDL szerepel → Élelmiszer” → a tételek újrakategorizálódnak. A kézzel beállított kategória nem változik.
3. **Hibás fájl:** a hibás sorok sorszámmal listázódnak. A javított fájl újrafeltöltése duplikátum nélkül pótolja őket.
4. **Megszakadt import:** ha a feldolgozó példány leáll, egy másik átveszi, és ott folytatja, ahol abbamaradt.

## Felépítés

```mermaid
flowchart LR
  B[Böngésző<br/>Angular 21] -->|REST, HTTP Basic| A[Spring Boot<br/>API + import-feldolgozó<br/>2 példány]
  A -->|JPA| D[(PostgreSQL 17)]
```

- Egyetlen Spring Boot alkalmazás végzi a REST API-t és a háttérfeldolgozást. Az Angular felület ugyanabba a jar-ba fordul.
- A feltöltött fájl 1000 soros darabokban kerül az adatbázisba, a példányok innen veszik ki a munkát.
- Egy importot egyszerre csak egy példány dolgoz fel (`SELECT … FOR UPDATE SKIP LOCKED`). Ha a példány 60 s-ig nem jelentkezik, egy másik átveszi. A régi példány késői írását a `@Version` megakadályozza.
- Minden tétel ujjlenyomatot kap, és az adatbázis egyedi kulcsa nem enged duplikátumot.
- A CSV-formátum szabályai: [csv-formatum.md](csv-formatum.md).

## Kiadás és üzemeltetés

```mermaid
flowchart LR
  P[git push] --> CI[GitHub Actions<br/>tesztek, Trivy, Gitleaks,<br/>image, e2e]
  CI -->|image| R[(GHCR)]
  CI -->|új digest commit| V[Git: values-staging.yaml]
  V --> AC[Argo CD]
  AC --> S[staging]
  AC --> PR[prod]
  R -.->|letöltés| S
  R -.->|letöltés| PR
```

- **Klaszter:** egy kind klaszter a saját gépen, benne `staging` és `prod` namespace. Mindkettőben az alkalmazás 2 példányban és saját PostgreSQL fut.
- **Kiadás:** a staging automatikus, mert a CI commitolja az új image digestjét. A prod egy kézi commit: ugyanaz a digest, átmásolva.
- **Infrastruktúra:** az eszközöket az Ansible telepíti. A klasztert, az Argo CD-t, a monitoringot és a jelszavakat az OpenTofu hozza létre.

Verziók: Java 21, Spring Boot 4.2, Angular 21, PostgreSQL 17, Kubernetes 1.34 (kind 0.33), Helm 4.3,
Argo CD 3.5, OpenTofu 1.12, ansible-core 2.21, kube-prometheus-stack 94, Loki 3.7, k6 1.8.

## Döntések

| Döntés | Miért | Ára |
|---|---|---|
| Egy alkalmazás, nem mikroszolgáltatások | Egy embernek ennyi üzemeltethető | Az API és a feldolgozás együtt skálázódik |
| Job-sor a PostgreSQL-ben, nincs üzenetsor | Eggyel kevesebb komponens | Nagy terhelésnél az adatbázis a szűk keresztmetszet |
| A fájl darabolva az adatbázisban | Nincs külön fájltároló, a példányok könnyen osztoznak rajta | Feldolgozás közben nő az adatbázis (a darabok a végén törlődnek) |
| HTTP Basic, a sikeres jelszóellenőrzés 5 percig megjegyezve | A legegyszerűbb működő megoldás; a bcrypt minden kérésnél lassú lenne | A jelszó minden kérésben utazik |
| JPA, a táblákat a Hibernate hozza létre | Nincs külön migrációs eszköz | Csak bővítő sémaváltozás biztonságos; ettől működik a visszaállítás régi verzióra |
| Angular a jar-ban | Egy build, egy image, nincs CORS | — |
| kind, két namespace | Elfér egy gépen | A két környezet ugyanazon a node-on fut |
| Argo CD, pull request nélkül | Egyfős projekt; a kaput a CI adja: csak tesztelt image kerül a registrybe | Nincs kötelező review |
| Image digestre hivatkozunk | Pontosan a tesztelt image fut | — |
| A jelszavakat az OpenTofu generálja | Nincs titok a Gitben | A helyi, git-ignorált state-fájlt védeni kell |
| Loki saját kis charttal | A hivatalos chart nagy, elosztott telepítésre készült | Egy példány; a logok a pod újraindulásakor elvesznek |

## Hol mit talál az értékelő

| Terület | Megoldás | Bizonyíték |
|---|---|---|
| Rendszer és architektúra | Ez a dokumentum | — |
| Helyi környezet, repó | `compose.yaml`, README: „Futtatás helyben” | README |
| Tesztek és CI | Egység- és integrációs tesztek (Testcontainers, 25 mintafájl, megszakított import), Angular-tesztek, `tests/e2e.py`, `.github/workflows/ci.yml` | [Actions-futások](https://github.com/tothgergo0924/devops-projektmunka/actions), `bizonyitekok/ci-zold.png` |
| Artifact, scan, SBOM, titok | GHCR, Trivy-kapu, CycloneDX SBOM, Gitleaks, generált jelszavak | A CI-futások artifactjai |
| Telepítés, környezetek, rollback | `deploy/kiadasfigyelo` (Helm), staging/prod values, `git revert` | [helyreallitas.md](helyreallitas.md), 2. kísérlet |
| CD/GitOps | `deploy/argocd`, `deploy-staging` CI-job | `bizonyitekok/argocd-kiserlet2-history.png`, `selfheal.txt` |
| IaC, konfiguráció | `infra/tofu`, `infra/ansible` | `bizonyitekok/tofu-plan.txt`, `ansible-masodik-futas.txt` |
| Megfigyelhetőség, SLO | `deploy/monitoring` | [megfigyelhetoseg.md](megfigyelhetoseg.md) |
| Megbízhatóság | `tests/experiments`, `tests/load` | [helyreallitas.md](helyreallitas.md) |
| AI-használat | — | [ai-hasznalat.md](ai-hasznalat.md) |

A bizonyítékok listája: [bizonyitekok/README.md](bizonyitekok/README.md).

## Szándékosan kimaradt

Mikroszolgáltatások, üzenetsor, fájltároló, adatbázis-mentés, image-aláírás, tracing, pull
requestek. A követelmények nem kérik őket, és a megoldás nélkülük is teljesíti mind a tíz területet.
