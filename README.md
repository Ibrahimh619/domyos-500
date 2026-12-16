# Domyos 500 – logiciel Windows + appli Android

Le vélo (`Domyos-Bike-0972`) utilise le protocole Bluetooth propre à Decathlon (service `4953…`, trames `F0 … somme`).
Le protocole est codé deux fois, à l'identique : `windows/domyos_protocol.py` et `android/src/fr/domyos/test/Protocol.java`.

## 1. Appli Android

Même interface que le logiciel Windows, plus les programmes d'entraînement (voir `programmes/README.md`).

- **Connecter** : cherche le vélo et s'y connecte (fermer E Connected avant).
- **Détails** : outils de test (balayage 1→15, init, partage du journal), version, **Mettre à jour**.
- Le journal complet est enregistré sur le téléphone (`Android/data/fr.domyos.test/files/`).

### Mises à jour

L'appli vérifie au démarrage la dernière version publiée sur GitHub : le bouton **⟳ Mise à jour** en haut devient bleu
(« ⬇ Version N ») quand une nouvelle version existe. Appuyer dessus pour vérifier et installer.
Pour publier une nouvelle version depuis le PC :

```powershell
.\android\publier.ps1 "Ce qui a changé"
```

⚠️ Garder **`android/debug.keystore`** (jamais publié, à sauvegarder) : sans la même clé, le téléphone refuse les mises à jour.

Compiler sans publier : `android\build.ps1` (SDK Android + JDK 17 requis).

## 2. Logiciel Windows

⚠️ Au 15/12/2026, Windows ne voit **aucun adaptateur Bluetooth** (le Realtek 5.3 est absent/désactivé) : l'activer avant d'utiliser le vrai vélo.

- `windows\dist\Domyos500.exe` : vrai vélo (Bluetooth du PC activé, vélo à portée).
- `windows\dist\Domyos500.exe --fake` : faux vélo, pour essayer l'interface sans matériel.
- Depuis les sources : `pip install -r windows\requirements.txt` puis `python windows\app.py [--fake]`.
- Tests : `python windows\test_protocol.py`.

---

Projet personnel, **non affilié à Decathlon / Domyos**. Le protocole Bluetooth et l'estimation de puissance s'appuient
sur le travail du projet libre [qdomyos-zwift](https://github.com/cagnulein/qdomyos-zwift) (GPL-3), code réécrit.

La puissance (W) est celle envoyée par la console, sinon une estimation. Résistance : niveaux 1 à 15.
