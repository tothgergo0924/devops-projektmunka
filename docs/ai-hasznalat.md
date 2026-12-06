# AI-használat

**Eszköz:** Claude (Anthropic).

## Munkamegosztás

| AI | Én |
|---|---|
| Tervjavaslat, kód, konfiguráció, dokumentáció | Az ötlet kiválasztása, a követelmények és a döntések |
| A hibák okának keresése a logokból | A változások átnézése, futtatás a saját gépemen |
| A kísérletek szkriptjei | A kísérletek végrehajtása, commit és push |

## Hogyan ellenőriztem

Semmit nem fogadtam el futtatás nélkül:
- a kódot a CI tesztjei (egység, integráció, e2e), a Trivy és a Gitleaks ellenőrizte;
- a telepítést a saját klaszteremen próbáltam ki;
- a megbízhatósági állításokat mért kísérletek igazolják ([helyreallitas.md](helyreallitas.md)).

## Ahol javítani vagy elvetni kellett

| Mi történt | Mit tettem                                                                                                                                             |
|---|--------------------------------------------------------------------------------------------------------------------------------------------------------|
| Az első terv túl összetett volt (e-mail, QR-kód, sok komponens) | Egyszerűbb ötletet és megoldást kértem                                                                                                                 |
| A kód JdbcClientet használt | JPA-t kértem mindenhol, a táblák létrehozására is                                                                                                      |
| Az OpenTofu `kubectl` providere a klaszter létrejötte előtt hibát adott | Helyette egy kis Helm chart telepíti az Argo CD alkalmazásokat                                                                                         |
| Az Ansible nem tudta felülírni a Docker Desktop `kubectl`-linkjét | Verziós mappák és linkek a `/usr/local/bin`-ben                                                                                                        |
| A monitoring telepítése túllépte az időkorlátot (lassú image-letöltés) | Hosszabb időkorlát; a félkész release-eket kézzel töröltem                                                                                             |
| A k6 image nem jött le a Docker Hubról | A k6-ot is az Ansible telepíti                                                                                                                         |
| Félrevezető dashboard-panel (10 000%-os tengely) és újraindulás-számláló a kísérletszkriptben | Javítva                                                                                                                                                |
| A kind provider a repó mappájába írta a klaszter kubeconfigját, és ez a kliens-kulccsal együtt bekerült egy commitba. A Gitleaks nem ismerte fel, mert a kulcs base64-kódolású | A fájl git-ignorált lett és kikerült a repóból. A klaszter azóta újraépült, így a régi kulcs érvénytelen; csak a helyi `127.0.0.1` címen volt elérhető |

## Szabályok

- Valódi titkot nem adtam meg az AI-nak; a jelszavakat a klaszterben az OpenTofu generálja.
- Minden változást commit előtt átnéztem.
- A megoldást el tudom magyarázni.
