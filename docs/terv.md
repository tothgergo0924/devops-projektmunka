# Projektterv – Kiadásfigyelő

Repó: <https://github.com/tothgergo0924/devops-projektmunka> · Határidő: 2026. december 13. 23:59

Alapelv: **minél egyszerűbben.** Csak az kerül bele, amit a követelmények kérnek.

## 1. Mit csinál az alkalmazás

Személyes költségkövető. A felhasználó feltölti a bankja CSV-exportját. A rendszer a háttérben
feldolgozza: ellenőrzi a sorokat, kiszűri a duplikátumokat, és szabályok alapján kategorizálja a
tételeket. A végén havi összesítőt mutat kategóriánként.

**Felhasználói folyamatok**

1. **Import:** belépés → CSV feltöltése → a háttérben feldolgozódik → tételek és havi összesítő.
2. **Szabály:** új szabály, például „ha a leírásban LIDL szerepel, akkor Élelmiszer” → a meglévő tételek újrakategorizálódnak. A kézzel beállított kategória nem változik.
3. **Hibás fájl (hibaút):** a hibás sorok kimaradnak, és sorszámmal együtt listázódnak. A javított fájl újrafeltöltése duplikátum nélkül pótolja őket.
4. **Megszakadt import (helyreállítás):** ha a feldolgozó példány import közben leáll, egy másik példány átveszi, és onnan folytatja, ahol abbamaradt. Dupla tétel nem keletkezik.

## 2. Felépítés

```
böngésző (Angular 21) ──► Spring Boot alkalmazás (2 példány) ──► PostgreSQL
```

- **Egyetlen Spring Boot alkalmazás.** A REST API-t és a háttérfeldolgozást is ez végzi. Az Angular felület a `frontend-maven-plugin`-nal ugyanabba a jar-ba fordul.
- **Feltöltés:** a fájl 1000 soros darabokban kerül az adatbázisba. Így nagy fájl is feltölthető, a korlát beállítható (alapból 200 MB).
- **Feldolgozás:** a példányok az adatbázisból veszik ki a következő jobot (`SELECT … FOR UPDATE SKIP LOCKED`), és darabonként, egy-egy tranzakcióban dolgozzák fel. Ha egy példány 60 másodpercig nem jelentkezik (heartbeat), a jobot egy másik példány veszi át.
- **Duplikátum:** minden tétel kap egy ujjlenyomatot, és az adatbázis egyedi kulcsa nem enged kétszer beírni ugyanazt.
- **CSV-formátum:** egyetlen általános formátum, a szabályai a `docs/csv-formatum.md`-ben vannak. A `samples/` mappában 25 mintafájl van, a `samples/manifest.json` pedig mindegyikhez leírja az elvárt eredményt. A tesztek ehhez mérik a rendszert.

**Döntések**

| Döntés | Miért |
|---|---|
| Egy alkalmazás, nem mikroszolgáltatások | Egy embernek ennyi üzemeltethető |
| A job-sor a PostgreSQL-ben, nincs üzenetsor | Eggyel kevesebb komponens |
| A feltöltött fájl darabolva a DB-ben, nincs fájltároló | Eggyel kevesebb komponens, és a példányok így könnyen osztoznak rajta |
| HTTP Basic hitelesítés | A legegyszerűbb működő megoldás egy API-hoz és egy SPA-hoz; a sikeres jelszóellenőrzést 5 percig megjegyzi, mert a bcrypt minden kérésnél lassú lenne |
| JPA (Hibernate) entitásokkal és Spring Data repository-kkal | Megszokott Spring-megoldás; a job lefoglalása `PESSIMISTIC_WRITE` + `SKIP LOCKED`, az átvétel védelme `@Version` |
| A táblákat a Hibernate hozza létre az entitásokból (`ddl-auto=update`) | Nincs külön migrációs eszköz. A Hibernate csak bővít (új tábla, új oszlop), ezért visszaállításkor a régi verzió is működik |
| Az Angular a jar része | Egy build, egy image, nincs CORS |
| Egy kind klaszter, benne `staging` és `prod` namespace | Elfér 16 GB RAM-on |

## 3. Követelmények → megoldás

| Terület (pont) | Megoldás | Bizonyíték |
|---|---|---|
| Rendszer és architektúra (5) | Az 1–2. pont, a `docs/architektura.md`-ben kifejtve | Architektúra-dokumentum |
| Helyi környezet, repó (5) | `docker compose up --build` (alkalmazás + PostgreSQL), README lépésről lépésre, PowerShell-parancsokkal | Tiszta gépen végigfuttatva |
| Tesztek és CI (9) | Egységtesztek; integrációs tesztek Testcontainersszel (mind a 25 minta a manifest alapján, plusz a megszakított import folytatása); Angular-tesztek; e2e-szkript (`tests/e2e.py`) a futó rendszer ellen; GitHub Actions | Zöld CI-futások, tesztriportok |
| Artifact, biztonság, SBOM, titok (7) | Az image a GHCR-be kerül commit-azonosítós taggel, a telepítés digestre hivatkozik; Trivy sérülékenység-vizsgálat (HIGH/CRITICAL esetén bukik) és SBOM; Gitleaks; titok nincs a Gitben | CI-artifactok, scan-riport |
| Telepítés, környezetek, rollback (9) | Helm chart; `staging` és `prod` saját adatbázissal és values-fájllal; fokozatos csere readiness probe-bal; visszaállítás `git revert`-tel | Kipróbált verzióváltás és visszaállítás |
| CD/GitOps (5) | Az Argo CD figyeli a repót. Main ágra push után a CI beírja az új image-digestet a staging values-ba; a prodba egy kézi commit viszi át ugyanazt a digestet. Pull request nincs, a kaput a CI adja | Argo CD history, selfHeal-próba |
| IaC és konfiguráció (5) | OpenTofu: kind klaszter, Argo CD, namespace-ek, titkok. Ansible: a szükséges eszközök telepítése rögzített verzióval | `tofu plan`, második Ansible-futás `changed=0` |
| Megfigyelhetőség (7) | Prometheus-metrikák, Grafana-dashboard, JSON-logok Lokiban; 2 SLO és 2 riasztás | Képernyőképek, `docs/megfigyelhetoseg.md` |
| Megbízhatóság (4) | k6-terhelés; két kipróbált kísérlet: (1) egy példány leállítása import közben, (2) hibás kiadás, majd `git revert` | `docs/helyreallitas.md` mért eredményekkel |
| AI-használat (4) | Mire használtuk, hogyan ellenőriztük, mit utasítottunk el | `docs/ai-hasznalat.md` |

**SLO-k:**
- az API-kérések legalább 99,5%-a nem 5xx;
- a legfeljebb 10 000 soros importok legalább 99%-a 60 másodpercen belül elkészül.

## 4. Kötelező feltételek

| Feltétel | Hogyan teljesül |
|---|---|
| Tiszta környezetben reprodukálható | README, Ansible az eszközökhöz, Compose, OpenTofu; minden verzió rögzítve |
| Nincs valódi titok | Helyben a jelszót te adod meg a git-ignorált `.env` fájlban, a klaszterben az OpenTofu generálja; a CI-ben Gitleaks fut |
| Legalább egy folyamatot automatizált ellenőrzés igazol | A CI-ben az `e2e.py` és az integrációs tesztek |

## 5. Repó

```
frontend/   Angular 21 (Maven-modulként buildelve)
backend/    Spring Boot + tesztek
samples/    CSV-minták + manifest.json
tests/      e2e.py, k6-szkript
deploy/     Helm chart, staging/prod values, Argo CD alkalmazások
infra/      OpenTofu (klaszter), Ansible (eszközök)
tools/      gen_csv.py (mintagenerátor)
docs/       architektura, csv-formatum, megfigyelhetoseg, helyreallitas, ai-hasznalat
compose.yaml  Dockerfile  pom.xml  mvnw  README.md
```

## 6. Ütemterv

| Mikor | Mi |
|---|---|
| nov. 30. – dec. 4. | Backend, tesztek, Compose, Angular felület, e2e, CI (kész) |
| dec. 5–7. | Helm, OpenTofu, Ansible, Argo CD, staging/prod |
| dec. 8–9. | Prometheus, Grafana, Loki, SLO |
| dec. 10–11. | k6, a két kísérlet |
| dec. 12. | Dokumentáció, ellenőrzés tiszta környezetben |
| dec. 13. | Csak tartalék |

Eszközverziók (a c3–c5 challenge-ekből): Java 21, Spring Boot 4, Angular 21, PostgreSQL 17,
kind 0.33 (Kubernetes 1.34), Helm 4.3, Argo CD 3.5, OpenTofu 1.12, ansible-core 2.21.

## 7. Szándékosan kimarad

Mikroszolgáltatások, üzenetsor, fájltároló, image-aláírás, kind a CI-ben, mentés–visszaállítás
CronJob, tracing, költségkeretek, regex-szabályok. A követelmények ezeket nem kérik, és a
fenti megoldás nélkülük is teljesíti mind a tíz területet.
