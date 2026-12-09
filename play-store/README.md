# Play Store assets

Tout ce qu'il faut pour soumettre l'app à Play Console.

## Structure

```
play-store/
├── assets/
│   ├── icon-512.png                  ← Icône hi-res Play Store (obligatoire)
│   ├── feature-graphic.png           ← Bandeau 1024×500 (obligatoire)
│   └── icon-monochrome-preview.png   ← Aperçu monochrome themed (info)
├── descriptions/
│   ├── short-fr.txt / full-fr.txt    ← Français
│   ├── short-en.txt / full-en.txt    ← Anglais
│   ├── short-es.txt / full-es.txt    ← Espagnol (traduction automatique signalée)
│   ├── short-de.txt / full-de.txt    ← Allemand (traduction automatique signalée)
│   └── short-it.txt / full-it.txt    ← Italien (traduction automatique signalée)
└── screenshots-placeholders/         ← Sources de captures non publiées (voir ci-dessous)
```


## Localisations Play Store

Les fiches FR et EN sont les fiches de référence. Les fiches ES, DE et IT sont fournies pour la publication locale et commencent par une mention explicite indiquant qu'elles ont été **traduites automatiquement**. Les mêmes textes sont synchronisés dans `fastlane/metadata/android/{fr-FR,en-US,es-ES,de-DE,it-IT}`.

Les notes de version sont stockées dans chaque langue sous `fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt` (v1.26.0 : `61.txt` dans les sept langues, dont `ru-RU` et `tr-TR`, maintenues directement dans Fastlane).

## Screenshots — publication et sources

Les captures de téléphone publiées sont stockées dans `fastlane/metadata/android/*/images/phoneScreenshots` ; on ne conserve pas une deuxième copie identique dans `screenshots-placeholders/`. Les sources de tablette encore non publiées restent dans ce dossier. Play Store exige minimum 2 screenshots par form factor. Recommandations :

### Téléphone (obligatoire — au moins 2)
- Format JPG ou PNG 24 bits
- Ratio entre 16:9 et 9:16
- Côté le plus long ≤ 3840 px, côté le plus court ≥ 320 px

### Captures à faire dans l'app

1. **Écran d'accueil** avec 3-4 villes en favoris, valeurs chargées avec des
   confidences variées ; inclure si possible une ville côtière avec la **pastille bleue Mer / côte** active.
2. **Détail d'une ville — résumé jour** : montrer la TodaySummaryCard avec
   toutes les valeurs (T max, T min, pluie, vent) et les badges de confiance.
3. **Détail d'une ville — bande de confiance** : c'est LE shot signature.
   Choisir une ville où on voit la bande s'élargir nettement.
4. **Détail d'une ville — comparaison des modèles** : les courbes superposées.
5. **Chart View** : afficher la timeline heure par heure sur **10 jours / 240 h**.
6. **Comparaison des moteurs V3** : graphique + frise de divergence + tableau quotidien.
7. **Notifications** : réglages des notifications locales (résumé quotidien, divergence, Révision des prévisions / « À retenir »).
8. **Mode tablette / écran large** : capture paysage montrant la liste des villes et le détail côte à côte.
9. **Mer / côte** : vagues, houle et marées sur une ville côtière.
10. **Écran Settings** : sélecteur du moteur V3 et liste des **21 modèles**, en montrant si possible **CHMI ALADIN**, **NOAA AIGFS** et **JMA GSM**.

### Mode opératoire

Avec un device branché en USB en mode debug :

```bash
# Liste les devices
adb devices

# Capture
adb shell screencap /sdcard/screenshot1.png
adb pull /sdcard/screenshot1.png ./play-store/screenshots-placeholders/01-home.png
```

Ou via Android Studio : *View → Tool Windows → Logcat → Screenshot icon*.

## Checklist Play Console

Au moment du soumission :

- [ ] AAB release signé généré avec `./gradlew :app:bundleRelease` et uploadé sur Google Play
- [ ] Catégorie : Météo
- [ ] Contenu : Tous publics
- [ ] Politique de confidentialité : URL pointant vers `PRIVACY.md` (héberger sur GitHub Pages par exemple)
- [ ] Permissions : `POST_NOTIFICATIONS` uniquement lors de l’activation volontaire des notifications ; `ACCESS_COARSE_LOCATION` / `ACCESS_FINE_LOCATION` uniquement pour « Ma position » après consentement et au premier plan ; aucune permission de localisation en arrière-plan
- [ ] Annonces : Non (aucune publicité)
- [ ] Contenu UGC : Non (pas de contenu utilisateur)
- [ ] Formulaire **Sécurité des données** revu et soumis — voir `play-store/DATA_SAFETY.md` (obligatoire même si aucune donnée n’est collectée au sens affiché par Play)
- [ ] Compatibilité pages mémoire **16 Ko** vérifiée sur l'artefact release (`python3 scripts/verify-16kb-page-size.py --apk <fichier.apk> --aab <fichier.aab>`)
- [ ] Conditions RainViewer + politique de tuiles OSM revérifiées — voir `THIRD_PARTY_SERVICES.md`
- [ ] Test interne avant production : recommandé (test track avec 1-3 testeurs)

## Hébergement de la politique de confidentialité

Play Console exige une URL publique. Options :

1. **GitHub Pages** (gratuit) — activer Pages sur le repo, la PRIVACY.md
   apparaît à `https://pat0chat.github.io/meteocompare/PRIVACY.html` après
   conversion automatique.
2. **Gist** : créer un gist public avec le contenu de PRIVACY.md → URL "raw".

## Conformité Open-Meteo

L'usage gratuit d'Open-Meteo est limité à 10 000 requêtes / jour pour usage
non commercial. Le cache local de l'app divise drastiquement le nombre de
requêtes par utilisateur (typiquement 5-10 par jour par utilisateur actif).

Si l'app devient un succès et dépasse les limites de l'offre gratuite,
souscrire à l'offre commerciale Open-Meteo (à partir de 29 €/mois) ou
héberger soi-même via leur image Docker open-source.
