# Bizonyítékok

| Fájl | Mit mutat |
|---|---|
| `ci-zold.png` | Mind a 7 CI-futás zöld a main ágon (tesztek, Trivy, Gitleaks, image, e2e, deploy-staging) |
| `ansible-masodik-futas.txt` | Az Ansible második futása: `changed=0` |
| `tofu-plan.txt` | `tofu plan`: a klaszter egyezik a kóddal (`No changes`) |
| `selfheal.txt` | Kézi átskálázás után az Argo CD visszaállítja a 2 példányt |
| `argocd-kiserlet2-history.png` | Argo CD-előzmények: a hibás kiadás és a revert |
| `prometheus-celpontok.png` | A Prometheus mind a 4 alkalmazáspodot gyűjti |
| `loki-import-esemenyek.png` | JSON-logok a Lokiban |
| `k6-alap.txt`, `dashboard-k6-alap*.png` | Alapterhelés: 0% hiba, p95 23 ms |
| `kiserlet1.txt`, `k6-kiserlet1.txt`, `dashboard-kiserlet1.png`, `loki-kiserlet1-importok.png` | 1. kísérlet: összeomlás import közben |
| `kiserlet2-idovonal.txt`, `riasztas-kiserlet2-*.png`, `dashboard-kiserlet2-*.png`, `loki-kiserlet2-hibak.png` | 2. kísérlet: hibás kiadás és revert |

A kísérletek leírása és eredménye: [../helyreallitas.md](../helyreallitas.md).
