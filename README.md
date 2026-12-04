# Kiadásfigyelő

Személyes költségkövető: a bankszámla CSV-exportjának feltöltése után a rendszer a háttérben
feldolgozza a tételeket, kiszűri a duplikátumokat, szabályok alapján kategorizál, és havi
összesítőt mutat. DevOps projektmunka; a terv a [`docs/terv.md`](docs/terv.md) fájlban van.

> Készül. A README a projekt előrehaladtával bővül (klaszter, CI, megfigyelhetőség).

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

## Szerkezet

| Mappa | Tartalom |
|---|---|
| `frontend/` | Angular 21 felület (Maven-modulként buildelve) |
| `backend/` | Spring Boot alkalmazás és tesztjei |
| `samples/` | CSV-mintafájlok és az elvárt eredmények (`manifest.json`) |
| `tests/` | `e2e.py`: végponttól végpontig tartó ellenőrzés a futó rendszer ellen |
| `tools/` | `gen_csv.py`: a mintafájlok generátora |
| `docs/` | Terv, CSV-formátum |
