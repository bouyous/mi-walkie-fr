# Mi Walkie FR

Application Android **en français et 100 % hors ligne** pour piloter et programmer un **Xiaomi Walkie-Talkie 1re génération (Dolphin `DPH01` / `MJDJJ01FY`, firmware `1.8.8`)** sans compte Xiaomi et sans connexion Internet.

## Fonctionnalités

- **Connexion Bluetooth Low Energy (BLE) hors ligne** : détection automatique par service GATT `0xAEE7` (`AEC7` écriture / `AEC8` indications) et handshake officiel **Dolphin (`MitalkProtos`, `0x2719`)**, avec mémorisation locale du `deviceId` après confirmation sur l’écran du talkie.
- **Lecture complète des 4 banques de canaux** :
  - **Perso (`C1–C20`)** : lecture, ajout, modification, suppression, sélection active ;
  - **Relais (`R1–R20`)** : affichage RX / TX et sous-tons CTCSS/DCS, sélection active ;
  - **Amateurs usine (`A1–A20`)** et **Publics usine (`P1–P20`)** : lecture et sélection active en un clic.
- **Scanner Radioamateur intégré (onglet `Scan`, 0 usure Flash)** :
  - Balayage des canaux **Amateurs `A1–A20` (430–440 MHz)**, des canaux **Perso `C` radioamateurs (VHF 144–148 MHz + UHF 430–440 MHz)** ou des deux combinés ;
  - Vitesse réglable (`0,8 s`, `1,5 s`, `3 s`), contrôles **Démarrer / Pause / Reprendre / ◀ Précédent / Suivant ▶ / Arrêter**, affichage grand format de la fréquence en cours ;
  - Raccourci **20 fréquences Radioamateur EU (`C1–C20`)** (10 VHF 2 m + 10 UHF 70 cm IARU Région 1) et bascule **Veille simple / Double veille** (`STATEMODE`).
- **Raccourcis européens intégrés (avec confirmation avant écriture)** :
  - **Canal 7/7 (`R1` — `PMR 7/7`)** : `446,08125 MHz` (repli auto `446,0825 MHz` si requis) avec **CTCSS 7 (`85,4 Hz`) en RX et TX** ;
  - **Profil Radioamateur EU (IARU Région 1)** : 12 canaux UHF 70 cm (`430–440 MHz`) et VHF 2 m (`144–146 MHz`) ;
  - **Profil PMR446 EU** : 16 canaux `446,00625 → 446,19375 MHz`.
- **Sauvegarde et restauration JSON** : export local (`backup_dolphin.json`) avant toute modification et restauration des canaux `C`.
- **Sécurité matérielle** : aucune mise à jour OTA, aucune réinitialisation d’usine, uniquement des commandes officielles vérifiées.

## Notes matérielles (`DPH01` / `MJDJJ01FY`)

- **Puissance d’émission** : le protocole BLE officiel `MitalkProtos` ne comporte pas de commande de réglage de puissance RF ; celle-ci est gérée directement par le firmware du poste (**2 W max** sur canaux `C`/`R`/`A`, **0,5 W** sur canaux `P`).
- **Pas de fréquence** : le firmware `1.8.8` stocke la fréquence exacte en Hz, mais son afficheur/synthétiseur travaille au pas de `2,5 kHz` (`446,08125 MHz` peut s’afficher arrondi à `446,0825 MHz`).
- **Rappel réglementaire (Europe / France)** : l’émission sur les bandes radioamateurs (`144–146 MHz`, `430–440 MHz`) requiert une licence radioamateur. L’émission PMR446 sans licence est limitée à `0,5 W` avec matériel homologué.

## Compilation (Windows / PowerShell, sans Gradle)

Prérequis : Android SDK (`build-tools 36.0.0`, `platforms/android-36`) et JDK 11+.

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
# Pour installer directement sur un téléphone connecté en ADB :
powershell -ExecutionPolicy Bypass -File .\build.ps1 -Install
```

## Structure du dépôt

- `AndroidManifest.xml` — manifeste Android (API 33–36, permissions BLE uniquement, aucune permission réseau)
- `src/fr/seal1s/offline/SealProtocol.java` — encodage/décodage Protobuf minimal + trames `0x2719` (Dolphin) et `0x4E21` (Seal)
- `src/fr/seal1s/offline/MainActivity.java` — interface Android française, gestion BLE, sauvegarde JSON et profils
- `build.ps1` — script de compilation et signature locale
