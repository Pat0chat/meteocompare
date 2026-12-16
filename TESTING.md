# Stratégie de tests MeteoCompare

Cette base sépare volontairement les tests rapides JVM des tests Android instrumentés.

## Corpus météo et widgets : 74 537 scénarios déterministes

Une bibliothèque de **74 537 cas versionnés** teste les conditions WMO,
le voile et les couches nuageuses, la dominante quotidienne (#40), les consensus
multi-familles, les heures de soleil (#38) et le dimensionnement/refresh des
widgets (#39). Elle passe par `WeatherRegressionCorpusTest` et
`WidgetRegressionCorpusTest` ; les résultats attendus ne sont pas dérivés
du logiciel testé.

```powershell
python scripts/generate_weather_regression_corpus.py --check
python -m unittest scripts.tests.test_weather_regression_corpus -v
.\gradlew.bat :app:testDebugUnitTest :app:testReleaseUnitTest
```

Voir [documentation complète](docs/weather-regression-corpus.md), notamment
pour les limites de couverture et l'ajout de nouveaux scénarios.

**Windows / Python :** si `python` déclenche le raccourci Microsoft Store,
utiliser le lanceur installé (`py -3` ou `py -3.13`) :

```powershell
py -3 -m pip install -r requirements-test.txt
py -3 scripts/generate_weather_regression_corpus.py --check
py -3 -m unittest discover -s scripts/tests -p "test_*.py" -v
```

Sous Windows, `zoneinfo` nécessite généralement le paquet Python `tzdata` (base IANA).
Installer les dépendances avec le même interpréteur que celui des tests ; pour
Python 3.14 : `py -3.14 -m pip install -r requirements-test.txt`. Une absence
de fuseau horaire est une erreur explicite, jamais remplacée par un décalage fixe.
Sous Linux, la base IANA système reste utilisable.

Les fichiers de référence sont conservés avec des fins de ligne LF via
`.gitattributes`. Les tests de SHA-256 et le mode `--check` normalisent uniquement
les fins de ligne Windows CRLF, sans régénérer ni modifier le corpus et sans
masquer une modification du contenu des scénarios. Les quatre générateurs météo
utilisant les fuseaux horaires (v1, v2 et v3) vérifient les fichiers sans les
réécrire. Un écart réel doit être investigué, pas corrigé par une régénération
automatique.

## Pyramide de tests

### Tests JVM (`app/src/test`)

Ils couvrent les règles métier, les agrégations météo, le mapping réseau, les ViewModels, les widgets purs et les schedulers testables sans appareil. Le moteur d’évolution y vérifie notamment la sélection des snapshots locaux ~24/~48/~72 h, l’intersection des modèles comparables, les révisions, la détection des tendances et l’absence d’impact d’une erreur d’historisation sur la prévision principale. Ils ne doivent dépendre ni du réseau réel, ni de l'heure système non contrôlée, ni d'une base Android persistante.

### Tests instrumentés (`app/src/androidTest`)

Ils couvrent ce qui nécessite Android :

- navigation complète de `MainActivity` avec repositories Hilt factices ;
- états et interactions Compose des écrans principaux ;
- accessibilité et sémantique des composants météo ;
- configuration des widgets ;
- DAO Room avec base en mémoire, dont l’invariant « un snapshot cohérent par ville et tranche de 3 h » ;
- persistance DataStore ;
- application de la locale persistée ;
- repli/dépli des cartes d’analyse, dont « Évolution de la prévision », sans perdre leur résumé compact.

Les parcours d'application n'utilisent jamais Open-Meteo. `TestRepositoryModule` remplace les repositories de production par des fakes déterministes. Les dates de fixtures sont calculées relativement au jour d'exécution puis figées pour tout le processus de test.

## Commandes

Sous Windows :

```powershell
.\gradlew.bat testDebugUnitTest
.\gradlew.bat connectedDebugAndroidTest
.\gradlew.bat lintDebug
.\gradlew.bat assembleDebug
```

Validation complète :

```powershell
.\gradlew.bat testDebugUnitTest connectedDebugAndroidTest lintDebug assembleDebug
```

Sous macOS/Linux, remplacer `gradlew.bat` par `./gradlew`.

## Environnement instrumenté recommandé

- API 35 ou 36 ;
- image d'émulateur x86_64 ;
- animations désactivées par la configuration Gradle ;
- locale système quelconque : les assertions utilisent les ressources localisées ou des test tags ;
- réseau non requis pour la suite `androidTest`.

Avant une release, exécuter au minimum la suite sur une locale française et une locale anglaise, ainsi que sur un appareil physique si possible.

## Règles pour les nouveaux tests

1. Un test Compose appelle `setContent` une seule fois.
2. Les interactions ciblent un `testTag`, un rôle sémantique ou une ressource localisée, jamais une chaîne française arbitraire quand elle peut varier.
3. Les tests de ViewModel utilisent un dispatcher principal de test et des flows contrôlés.
4. Les tests instrumentés ne contactent aucun service externe.
5. Toute correction de bug ajoute un test de non-régression au niveau le plus bas possible.
6. Un test ne dépend jamais des données laissées par un autre test.

## Diagnostic en cas d'échec

Pour obtenir davantage de détails :

```powershell
.\gradlew.bat connectedDebugAndroidTest --stacktrace --info
```

Les rapports sont générés dans :

- `app/build/reports/tests/testDebugUnitTest/`
- `app/build/reports/androidTests/connected/`
- `app/build/reports/lint-results-debug.html`


## Diagnostic des notifications météo locales

Le résumé quotidien n'utilise plus `WorkManager.setInitialDelay()` comme
horloge. Une alarme RTC inexacte (`AlarmManager.setAndAllowWhileIdle`) réveille
l'application autour de l'heure choisie puis déclenche un work immédiat portant
le tag `meteocompare_notifications`. Les alertes divergence/révision restent
périodiques, avec un contrôle immédiat lors d'une modification explicite des
réglages.

Logs utiles :

```powershell
adb logcat -s MeteoCompare/Notif WM-WorkerWrapper WM-Processor WM-SystemJobService
adb shell dumpsys alarm | findstr /I "meteocompare WEATHER_NOTIFICATION_DAILY_SUMMARY"
adb shell dumpsys jobscheduler | findstr /I "meteocompare notifications"
```

Recette de non-régression du résumé quotidien :

1. choisir une ville et activer son résumé quotidien ;
2. régler l'heure 3 à 5 minutes dans le futur ;
3. revenir à l'écran d'accueil Android **sans rouvrir MeteoCompare** ;
4. vérifier dans logcat `Daily alarm scheduled for ...`, puis
   `Daily summary alarm fired ...`, `Starting notification cycle: DAILY_SUMMARY`
   et enfin `Posted daily|...` ;
5. modifier uniquement l'heure et refaire le test : aucune désactivation / réactivation
   ne doit être nécessaire ;
6. répéter après un reboot et après un changement de fuseau/heure système.

Test Doze recommandé :

```powershell
adb shell dumpsys deviceidle force-idle
# Laisser passer l'heure choisie, sans ouvrir l'application.
adb shell dumpsys deviceidle unforce
adb shell input keyevent KEYCODE_WAKEUP
```

`setAndAllowWhileIdle()` est volontairement **inexact** : Android ne doit jamais
notifier avant l'heure choisie, mais peut décaler l'alarme selon ses politiques
d'économie d'énergie. Le critère de régression essentiel est que la notification
ne dépende plus de la réouverture de l'application.

Pour les alertes :

- **Divergence des modèles** peut apparaître dès le premier forecast si la
  convergence passe sous le seuil métier ; un contrôle immédiat est lancé à
  l'activation puis le suivi continue périodiquement.
- **Révision des prévisions / À retenir** exige un snapshot historique proche
  de H−24 (tolérance ±8 h) avec au moins deux modèles comparables : son absence
  juste après un wipe / une première installation est donc attendue. En pratique,
  il faut laisser l'historique local se constituer puis disposer d'un nouveau
  forecast environ un jour plus tard avant de valider ce scénario.

## Diagnostic du rafraîchissement des widgets

Le travail périodique porte le tag `meteocompare_widget` et le nom unique
`meteocompare_widget_refresh`. Pour diagnostiquer un téléphone où le launcher
semble conserver une ancienne vue :

```powershell
adb logcat -s MeteoCompare/Widget WM-WorkerWrapper WM-Processor
adb shell dumpsys jobscheduler | findstr /I "meteocompare widget_refresh"
```

Test de reprise après veille profonde :

```powershell
adb shell dumpsys deviceidle force-idle
# Attendre, puis sortir du mode idle
adb shell dumpsys deviceidle unforce
adb shell input keyevent KEYCODE_WAKEUP
```

Points à vérifier :

- le travail unique reste `ENQUEUED` entre deux exécutions ;
- une exécution produit un nouveau rendu Glance pour chaque AppWidgetId vivant ;
- après reboot ou mise à jour de l'APK, le receiver de réparation reprogramme
  le périodique et demande un tick immédiat ;
- un `force-stop` manuel bloque volontairement tous les composants Android
  jusqu'à la prochaine ouverture de l'application : ce cas ne peut pas être
  contourné par WorkManager ou par un receiver.

## Recette de stabilisation R9

Avant toute release construite à partir de l'audit R9 :

```powershell
.\gradlew.bat clean testDebugUnitTest testReleaseUnitTest lintDebug assembleDebug assembleRelease
.\gradlew.bat connectedDebugAndroidTest
```

Points manuels ciblés à vérifier en plus de la suite automatisée :

1. Ajouter une ville côtière et une ville intérieure : la pastille bleue du menu ne doit apparaître que si le mode Mer/côte est disponible ; l'icône 🌊 près du nom ne doit apparaître qu'après activation.
2. Passer hors ligne avec un ancien cache marin : l'état connu peut rester visible, puis doit être revalidé au retour réseau.
3. Changer successivement les quatre moteurs dans Settings : Home, Détails et widgets doivent changer de centrale sans modifier les badges de convergence brute.
4. Ouvrir Engine Comparison : les quatre courbes utilisent les mêmes données brutes ; le changement de moteur actif ne doit pas refetcher la météo.
5. Dans Évolution des prévisions, vérifier que les seuils dessinés correspondent aux seuils métier : T 0,5/1,0 °C ; pluie 1/2 mm ; vent 3/5 km/h.


## JDK 25 et MockK

Les tests JVM utilisent MockK 1.14.11. Son agent déclare Byte Buddy 1.18.2 transitivement ; MeteoCompare force `byte-buddy` et `byte-buddy-agent` en 1.18.9 dans le classpath **test** afin d'utiliser le chemin d'injection compatible JDK 25 et d'éviter l'appel terminalement déprécié à `sun.misc.Unsafe::objectFieldOffset`.

Pour vérifier la résolution réellement utilisée :

```powershell
.\gradlew.bat :app:dependencyInsight --dependency byte-buddy --configuration testReleaseRuntimeClasspath
.\gradlew.bat :app:dependencyInsight --dependency byte-buddy-agent --configuration testReleaseRuntimeClasspath
```

La version sélectionnée doit être `1.18.9`.


## R10 — consensus hybride des conditions météo

Le libellé de condition ne doit plus sur-représenter « Couvert » lorsque les modèles secs sont répartis entre `CLEAR`, `MAINLY_CLEAR`, `PARTLY_CLOUDY` et `OVERCAST`.

Tests automatiques ciblés :

- `WeatherConditionConsensusTest` : regroupement du ciel sec, conservation du vote brut pour la convergence, priorité aux phénomènes significatifs et tie-break prudent sec/pluie ;
- `WeatherConditionTest` : seuils de nébulosité `<20 / <45 / <85 / ≥85 %` ;
- `ForecastAggregatesTest` : propagation du consensus hiérarchique dans le mini-forecast widget 12 h ;
- `WeatherScenarioBuilderTest` : un ciel sec à 82 % reste `VARIABLE_SKY`, pas `OVERCAST`.

Recette manuelle recommandée : choisir une ville où plusieurs modèles oscillent entre codes WMO 1/2/3, comparer le pourcentage de nébulosité et l'icône affichée sur Home, Détails et widgets. Entre 45 et 84 % de nébulosité centrale, un ciel sec doit rester « Partiellement nuageux » ; pluie/neige/brouillard/orage doivent continuer à primer lorsqu'ils gagnent le vote catégoriel familial.


### Scénarios de la Home — audit final v1.26.0

`WeatherScenarioBuilderTest` couvre les familles pluie/bruine, averses, neige, pluie verglaçante et orage sur quatre répartitions temporelles, les épisodes séparés par des traces, les quantités manquantes, les précipitations possibles, le brouillard dominant/secondaire, les ciels voilés et les conditions indéterminées. Le cumul reste celui des 12 intervalles `[H,H+1h)` ; le premier cumul passé est exclu. Les phénomènes neigeux, verglaçants et orageux conservent leur propre répartition horaire, même en présence d'autres précipitations. Les fenêtres publiques `eventWindows` distinguent les événements significatifs ou explicitement possibles des traces ; `wetWindows` conserve les votes techniques. Les unions de créneaux par groupe indiquent des périodes possibles et non une garantie de pluie continue. `fogWindows` indique les créneaux de brouillard classifié ; le brouillard devient le scénario principal seulement s'il occupe plus de six heures sur les douze. Les seules températures disponibles ne suffisent pas à déclarer le temps sec.

`GlobalForecastReplayTest.scenarioPartitionsAndWindowsRemainConsistentAcrossAllRealExports` contrôle les 28 exports à vingt ancres espacées de 12 h (560 fenêtres), les groupes complets et le top 3, les poids familiaux, les parts entières, les quantités H+1 et les fenêtres par membre, sans modifier les références originales. La matrice synthétique complète les phénomènes absents ou rares dans les exports. Ce rejeu vérifie la cohérence interne, non la précision par rapport à des observations.

`HomeScenarioDetailTest` vérifie les titres distincts de toutes les familles humides selon les quatre répartitions temporelles. `TodaySummaryCardTest` cible la valeur de probabilité du dialogue via `summary_rain_consensus_probability`, avec `45%` et `<50%`, et maintient l'explication du consensus sec malgré des modèles humides. Les tests instrumentés doivent être exécutés sur Android.

## R11 — consensus hiérarchique généralisé des conditions météo

R11 remplace le regroupement ponctuel `DRY_SKY` de R10 par un arbre sémantique complet. Le test doit vérifier la décision à chaque niveau, pas seulement le ciel sec.

Arbre de référence :

```text
ROOT
├─ NON_PRECIPITATION
│  ├─ SKY → CLEAR / MAINLY_CLEAR / PARTLY_CLOUDY / OVERCAST
│  └─ FOG
└─ PRECIPITATION
   ├─ LIQUID → DRIZZLE / RAIN_SHOWERS / RAIN
   ├─ FROZEN → SNOW_SHOWERS / SNOW
   ├─ FREEZING_RAIN
   └─ THUNDERSTORM
```

Tests ciblés dans `WeatherConditionConsensusTest` :

- fragmentation du ciel sec conservée comme cas de régression ;
- `DRIZZLE + RAIN_SHOWERS + RAIN` consolidés avant comparaison à `NON_PRECIPITATION` ;
- `SNOW + SNOW_SHOWERS` consolidés avant comparaison à la pluie liquide ;
- `SKY + FOG` consolidés au niveau `NON_PRECIPITATION` ;
- un orage minoritaire ne gagne pas uniquement grâce à son rang de sévérité si la branche `LIQUID` est plus soutenue ;
- égalité `PRECIPITATION / NON_PRECIPITATION` toujours prudente vers la précipitation ;
- toutes les conditions connues sauf `UNKNOWN` sont couvertes par exactement une feuille de l'arbre ;
- la convergence retournée reste le vote brut exact des modèles.

Recette manuelle : vérifier sur Home, Détails, widgets et Engine Comparison qu'une majorité sémantique ne se fragmente plus entre sous-types voisins, tout en contrôlant que le pourcentage de convergence reste inchangé par rapport aux codes WMO bruts.

## Cartes compactes / dépliées sur l'accueil

- **JUnit (sans émulateur)** : `./gradlew :app:testDebugUnitTest --tests 'com.meteocompare.app.ui.citylist.CityCardExpansionTest'`
  - zéro/une/deux localités, dernière favorite, nouvel ajout, rafraîchissement,
    ordre inchangé ou modifié, suppression, premier/deuxième appui.
- **Android Compose (émulateur/appareil)** :
  `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.meteocompare.app.ui.citylist.CityCardExpansionUiTest`
  - résumé météo avec température, pluie, vent et convergence ; carte complète
    préservée ; bascule exclusive ; navigation en deux temps ; ajout/suppression ;
    chargement et erreur.
- **Régression tablette** : `AdaptiveNavigationContentTest` et
  `CityListContentTest` vérifient le focus de la ville récemment ajoutée,
  l'état sélectionné et le volet détails.

À vérifier également manuellement sur un petit écran et en mode sombre :
largeurs très étroites, longues dénominations de villes, lecteur d'écran,
unités impériales et actions contextuelles après dépliage.

## Régression : plages quotidiennes et unités personnalisées

### Plages en mode DAILY

Les présentations **daily timeline (courbes)** et **daily columns (colonnes)**
appellent maintenant `dailyMetricRange()` : elles utilisent exactement les
mêmes bornes et conversions. Les plages sont disponibles pour les valeurs
**Tmax, Tmin, cumul et probabilité de pluie, nuages, pression, humidité, point
de rosée, vitesse du vent et rafales**, uniquement lorsque **deux modèles
au moins** fournissent des échantillons valides pour la variable concernée.
L’ensoleillement et les indices UV n’ont pas de dispersion multi-modèle
suffisante dans ce pipeline : aucune plage artificielle n’est calculée.

Le plot des Tmax quotidiens réserve un espace **au-dessus de la courbe** pour
la plage puis la valeur centrale ; le plot des Tmin réserve l’espace sous
la courbe. La colonne des légendes, le quadrillage et les pistes ont les
mêmes hauteurs en mode daily. Le mode hourly conserve ses tailles.

### Tests ajoutés / étendus

- `DailyTimelineRangesTest` : 10 variables, profils métrique, impérial, UK et
  personnalisé, nœuds, Fahrenheit, inHg, pouces, locale, modèles insuffisants,
  valeurs non finies et source météo inchangée.
- `SimplifiedTimelineTest` : plages calculées depuis les données fournies par
  plusieurs modèles, notamment pression, humidité, point de rosée et nuages
  avec une couverture horaire suffisante.
- `ChronoTimelineTemperatureTest` : positionnement des Tmax au-dessus de
  leur courbe et des Tmin en dessous, avec l'espace pour deux lignes.
- `UnitSystemDisplayTest` (Compose Android) : valeurs et plages dans les deux
  rendus daily lors de changements d'unités, formats de pression, pluie et
  vent, annulation du dialogue Custom sans modifier les écrans ni les
  préférences, réouverture après annulation.
- Tests historiques conservés : conversions d'unités, saisie et lecture
  DataStore, notifications et widgets.

Sur poste Android disposant de Gradle 9.7.1 et d’un SDK compatible :

```bash
./gradlew :app:testDebugUnitTest :app:connectedDebugAndroidTest :app:lintDebug
```

Une validation sans Android des composants Kotlin purs (JUnit + Kotlin/JVM)
a réussi dans l'environnement d'édition : **35 tests exécutés avec succès**.
La chaîne Gradle Android n'y était pas installée et son téléchargement était
bloqué ; **la suite Android (tests Compose et builder Android) reste à
exécuter** avant publication.

## Consolidation v1.25.0 : anomalies thermiques locales et ERA5

Le corpus synthétique de l'issue #60 conserve les 104 scénarios historiques et ajoute
25 localités × 4 dates saisonnières × 13 écarts (1 300 scénarios, Tmax/Tmin et trois
modèles, ordre inversé) ainsi que 125 cas calendaires. Les repères synthétiques
ne sont pas des données climatologiques réelles. Des tests distincts couvrent
les doublons, les limites physiques, les médianes et les caches invalides.

### Corpus ERA5 réel, figé : obligatoire en CI et optionnel en développement local

Sur une machine autorisée à joindre `archive-api.open-meteo.com`, exécuter une fois :

```powershell
python scripts/generate_era5_reference_corpus.py --download
python scripts/generate_era5_reference_corpus.py --check
```

Le script demande explicitement ERA5 (2016–2025, Celsius, fuseau automatique) pour
les 25 localités. Il conserve les réponses JSON brutes, les séries TSV, des moyennes
calculées indépendamment avec `Decimal` et un manifeste SHA-256 avec les URL et la
date de récupération. Il ne remplace jamais un corpus existant et ne crée pas de
corpus partiel en cas d'erreur. Les requêtes décennales sont espacées de quatre
minutes pour limiter la charge (quotas : https://open-meteo.com/en/pricing). Examiner les fichiers, leur licence/attribution
(Open-Meteo / données de réanalyse Copernicus C3S/ECMWF), puis les versionner pour
que les tests restent hors ligne. `--check` refuse un corpus absent ou modifié.

Le test `Era5FrozenReferenceTest` est explicitement ignoré en l'absence de manifeste
pendant le développement. Pour rendre sa présence obligatoire en local :

```powershell
$env:METEOCOMPARE_REQUIRE_ERA5 = '1'
python scripts/generate_era5_reference_corpus.py --check
.\gradlew.bat :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug :app:lintRelease :app:assembleDebug
python scripts/report_test_results.py --require-corpus both --require-era5
```

Le test compare les moyennes calendaires Kotlin à celles du calcul décimal et les
écarts de Tmax/Tmin pour les valeurs journalières archivées de 2025. Les valeurs
archivées servent ici d'entrées de test, pas de prévisions réelles. Les seuils exacts
sont couverts séparément par la matrice synthétique.

### Acquisition via GitHub Actions et publication (P0/P1)

Le workflow manuel **Acquire frozen ERA5 reference corpus** (`era5-reference-corpus.yml`)
peut être lancé depuis Actions > Run workflow sur une branche contenant le générateur,
mais pas encore de corpus. Il télécharge les 25 historiques, vérifie les SHA-256,
exécute `Era5FrozenReferenceTest` en Debug et Release et publie l’artefact
`era5-reference-corpus` uniquement après réception des deux preuves JUnit attendues.
Le workflow est en lecture seule : aucun commit automatique, aucune publication.
Les requêtes sont espacées ; l'acquisition initiale peut occuper environ 100 minutes
avant compilation. En cas de quota ou d’erreur réseau, ne pas fabriquer de données
ni contourner le quota ; relancer après résolution ou utiliser une machine autorisée.

1. Télécharger l’artefact de la **réussite** du workflow. Extraire ses fichiers dans
   `app/src/test/resources/era5_reference/` (le `manifest.json` doit se trouver directement
   dans ce dossier). Attendu : 25 JSON bruts, 25 TSV journaliers, 25 TSV de moyennes et
   un manifeste. Vérifier la provenance et les conditions de réutilisation/attribution
   d’Open-Meteo et Copernicus/ECMWF avant versionnement.
2. Exécuter `python scripts/generate_era5_reference_corpus.py --check` puis committer
   le dossier complet sur la branche de release. Ne pas remplacer un corpus existant
   sans revue. Les attributs Git préservent les octets hachés sur toutes les plateformes.
3. Relancer `quality-checks.yml`. Le job Python vérifie les empreintes du corpus hors ligne ;
   le test ERA5 est obligatoire en Debug et Release. Lint Debug/Release et validation du
   Gradle Wrapper sont obligatoires. Les tests Android tournent sur API 35 **et** 36,
   avec des artefacts distincts `androidTest-reports-api35` et `androidTest-reports-api36`.
4. Ne créer le tag de release qu'après réussite. `release-fdroid.yml` vérifie les preuves
   complètes d'une Quality réussie sur `master`, pour le même SHA et le même dépôt.
   Sans preuve valide, le workflow Quality complet est appelé avec `force_full: true`.
   Le rapport consolidé, les deux appareils et les preuves des corpus sont obligatoires
   avant la compilation/signature de release. Les rapports Android restent dans
   `androidTest-reports-api35` et `androidTest-reports-api36`, y compris pour le fallback.

Les workflows ordinaires ne téléchargent jamais ERA5. Tant que les données réelles
ne sont pas versionnées, **Quality checks et Release échouent volontairement**.
La variable `METEOCOMPARE_REQUIRE_ERA5=1` interdit le skip ; le rapport
`--require-corpus both --require-era5` contrôle également la présence de preuves
exactes des assertions dans les XML Debug et Release : 104 cas géographiques, 1 300
cas thermiques, 125 cas calendaires, 240 cas de convection, 25 localités ERA5 et
91 325 journées historiques d’entrée (pas 91 325 paires valides garanties).
Les états absent, ignoré, échoué et preuve incomplète ne sont jamais validés.
Les résultats instrumentés vides ou entièrement ignorés bloquent aussi les jobs.
Les paramètres de protection de branche sur GitHub doivent inclure les nouveaux jobs
matriciels si le dépôt exige des contrôles de fusion : ils ne sont pas modifiables
par les fichiers YAML seuls.

### Mesure des performances avant/après sur Android

Utiliser le même téléphone physique, même version Android, même compilation et
profil, mêmes préférences et données météo mises en cache, sans changement de
réseau pendant le scénario. Exécuter sur chaque version :

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest
.\gradlew.bat :benchmark:connectedBenchmarkAndroidTest
```

Le macrobenchmark existant mesure le démarrage et le défilement de l'accueil (8
itérations, avec/sans profil). Pour le périmètre de cette consolidation, mesurer
également avec Android Studio Profiler/Perfetto : ouverture du détail d'une même
ville, basculement horaire/journalier, navigation sur les dix jours, et calcul du
repère climatique depuis la même réponse d'archive. Comparer les médianes/p95 des
durées, temps des frames et allocations, et vérifier les valeurs affichées. Ne pas
confondre les gains de complexité théorique avec un gain mesuré sur appareil.

#### Workflow GitHub Actions : Performance checks

**Lancement après validation qualité.** À la fin d'un run Quality checks sur une
branche (`push` ou `workflow_dispatch`), le job `Benchmarks available` publie son lien
uniquement si Python, JVM/Lint, API 35 et 36 et le rapport consolidé ont réussi.
Dans le résumé de ce job, suivre le lien **Open Performance checks / Run workflow**,
attendre la fin du run qualité, sélectionner la même branche puis cliquer sur le
bouton natif **Run workflow**. `quality_run_id` est facultatif : recopier l'ID
proposé permet de cibler une exécution précise ; sans ID, la CI recherche un run
qualité réussi pour le SHA demandé. `baseline_run_id` garde son rôle distinct
(référence de comparaison des performances). Aucun benchmark n'est déclenché
automatiquement. Le workflow doit être disponible sur la branche par défaut et
le déclencheur doit avoir les droits d'écriture sur le dépôt.

Le job `quality-gate` vérifie, via l'API GitHub en lecture seule, l'identité du
workflow qualité, le dépôt, la branche, le SHA, la conclusion et tous les jobs
requis. Un run absent, incomplet, ignoré, annulé, échoué ou concernant un autre
commit ne suffit pas. En cas d'échec, aucun runner de benchmark n'est démarré.
Si la branche a avancé, relancer Quality checks. Les runs de pull request
(y compris les forks) et les tags ne sont pas acceptés comme preuve : utiliser
une validation sur la branche du dépôt pour éviter toute confusion entre SHA de
merge et SHA de branche. Un lien Markdown dans le résumé ne peut pas remplacer
le bouton natif de dispatch GitHub. Aucun secret supplémentaire n'est requis.

Les deux tests UI `eventAssignmentsRefreshAfterDataAndLayoutChanges` et
`accessibilityDescriptionRefreshesWithForecastAndUnits` doivent réussir
exactement une fois sur chacune des API 35 et 36 dans Quality checks et Release.
Un rapport partiel, un test ignoré ou un test manquant ne valide pas ces cas.

Le workflow `.github/workflows/performance-checks.yml` est déclenché manuellement
(Actions → Performance checks (Android Macrobenchmark) → Run workflow). Il est
facultatif et non bloquant pour la publication, mais exige désormais une validation
qualité terminée et réussie pour le **même commit SHA et la même branche**.
Il ne télécharge pas lui-même ERA5 ; le workflow qualité préalable exige le
corpus réel. Il utilise un émulateur Pixel 5 API 35 x86_64, Java 21 et le Gradle Wrapper validé.

Le runner effectue d'abord les calculs JVM sur une fixture déterministe (3 modèles,
10 jours, 241 heures, et 3 653 lignes historiques synthétiques 2016–2025) : CAPE
24 h, convection 10 jours, anomalies 10 jours, agrégation climatique et
construction/enrichissement de la chronologie 10 jours. Les résultats sont
contrôlés même en CI ordinaire ; `METEOCOMPARE_PERFORMANCE=1` active la mesure
(5 lots de chauffe, 12 lots mesurés par calcul, tailles de lots fixes). Le
compteur HotSpot `ThreadMXBean` fournit les octets alloués sur le thread du
test ; ce n'est ni la mémoire résidente ni la mémoire Android. Les temps
incluent les assertions de résultat. Les données ne sont pas des historiques ERA5 réels.

Le module `:benchmark` s'auto-instrumente (`android.experimental.self-instrumenting`)
afin de piloter l'application depuis un processus distinct. Avec AGP 9.4, le
contrôle `:benchmark:checkTestedAppObfuscationBenchmark` peut exiger à tort un
APK de test minifié lorsque l'application cible est minifiée. Le contournement
est limité à cette tâche, conformément à la [discussion AGP, commentaire 43](https://issuetracker.google.com/issues/219002669).
R8, le shrinking des ressources et le mode non debuggable de l'application
Benchmark restent actifs. Aucun autre contrôle de build n'est neutralisé.
Réévaluer ce contournement lors d'une mise à jour d'AGP.
Pour vérifier la compilation des deux APK sans émulateur :

```powershell
.\gradlew.bat :app:assembleBenchmark :benchmark:assembleBenchmark
```

La variante personnalisée `benchmark` du module `:benchmark` utilise explicitement
la signature debug, comme la variante correspondante de `:app`. Elle ne requiert
aucune clé de publication. Après génération du profil, le script assemble les deux
APK et contrôle leur signature avec `apksigner verify --verbose --print-certs`
(Build Tools 36.0.0, déjà installés par le workflow). Un APK absent, non signé ou
invalide bloque l’exécution avant l’installation. Le journal
`performance-signatures.log` est conservé dans l’artefact, même en cas d’échec.
Le contrôle JUnit/JSON reste obligatoire : un `BUILD SUCCESSFUL` de Gradle ne
garantit pas que les tests instrumentés ont réellement démarré.

La campagne est répartie entre runners indépendants, pour limiter la durée de vie
et la pression mémoire de chaque émulateur :

- JVM (sans émulateur) et génération du Baseline Profile sont indépendants.
- Le profil est généré sur un AVD jetable dédié, les deux JUnit doivent réussir.
- Les six groupes Macrobenchmark reçoivent le même fichier de profil validé
  (SHA-256 vérifié à la consolidation). Les APK sont assemblés et signés avant
  de démarrer leur AVD ; les deux modes de démarrage utilisent le même APK.
- Groupes : `startup` (2 tests), `home25` (1), `home50` (1), `detail` (4) et
  `events` (4) et `history` (1). Chaque groupe dispose d'un AVD Pixel 5 API 35 x86_64 neuf,
  sans snapshot ; trois groupes au maximum sont planifiés en parallèle, sur
  des machines distinctes, sans `fail-fast`. Les treize tests gardent leurs
  huit itérations (104 au total). Aucune désactivation des parcours lourds.
- Pour le profil et tous les groupes, la bibliothèque hôte `libpulse.so.0`
  est vérifiée et `libpulse0` installé si nécessaire avant le premier AVD.
  Le rendu utilise `-gpu swiftshader -feature -Vulkan` (rendu logiciel GLES,
  Vulkan désactivé), à la place du mode `swiftshader_indirect` déprécié.
  Cette configuration homogène est une mesure de stabilisation expérimentale
  après des arrêts QEMU répétitifs. KVM reste obligatoire. Les mesures de la
  nouvelle configuration graphique constituent une nouvelle référence : ne
  pas comparer directement leurs temps aux anciennes campagnes.
- Une installation propre est vérifiée avant instrumentation. Pendant la
  présence de l'AVD, Gradle est limité à deux workers, sans build parallèle.
  Un délai maximal borne chaque tentative (25 min de macro, 30 min de profil),
  sans réduire le nombre d'itérations ; un timeout inexpliqué reste un échec.

La relance automatique est limitée à **deux** nouvelles tentatives (trois
au total), chacune sur un AVD neuf, après échec de démarrage/setup avant
le script ou incident ADB démontré
(`device offline`, disparition/rupture de transport). Une erreur JUnit explicite,
un skip, un crash, une erreur de compilation ou un OOM applicatif ne sont
jamais retentés automatiquement. Un échec non classifiable reste rouge.
L'ancien AVD est nettoyé de manière ciblée sur le runner GitHub-hosted et son
serveur ADB redémarré. Aucune fusion des tentatives, aucune sélection au temps
mesuré : seul le premier succès complet est retenu, et chaque tentative
précédente doit avoir un incident récupérable vérifié. Avant toute mesure,
trois contrôles ADB et de démarrage consécutifs doivent réussir, espacés
de cinq secondes, dans une fenêtre bornée. Aucun sondage additionnel
pendant les mesures.

Pour chaque tentative, les journaux ADB avant/après, Logcat crash et système
(si disponibles), configuration AVD, version de l'émulateur et des outils,
échantillons mémoire/espace disque/pression hôte toutes les 30 s, processus
et journal kernel/KVM sont archivés. Les compteurs disque, les PSI mémoire/I/O/CPU
identifiés et l’état des processus QEMU/ADB (dont le canal d’attente) sont
également conservés, même hors des 15 processus les plus gourmands. Les
versions de l’émulateur sont lues directement depuis le SDK si nécessaire,
avec `source.properties` en complément si le binaire ne se charge pas. Le
statut de sortie brut de QEMU est échantillonné lorsqu'il est encore lisible,
ainsi que les compteurs mémoire du cgroup v2 du processus. Un statut nul
avant l'arrêt ne prouve pas une sortie réussie.
Pas de sondage ADB pendant les mesures (lecture continue du buffer crash et
des avertissements des buffers main/system seulement). Ces avertissements
sont des diagnostics, pas des critères automatiques de validation. À la fin
de la tentative, un inventaire des fichiers du rapporteur de crash de
l’émulateur (horodatage, taille et chemin, sans contenu des dumps) est ajouté. Les logs de lancement de
l'émulateur restent également visibles dans le job GitHub. Les rapports et
traces sont copiés avant la fermeture de l'AVD, même en cas d'échec. Si l'hôte
est tué brutalement, les derniers fichiers peuvent être incomplets : le gate
ne les valide pas. Les signatures, SHA-256 des APK et du profil sont conservés.

Dans la seule variante `benchmark`, l'application ne planifie pas les travaux
périodiques au démarrage et le receiver de réparation système est désactivé :
WorkManager ne doit pas réveiller le processus entre deux démarrages à froid.
WorkManager reste initialisé normalement ; les tâches automatiques restent
actives en debug/release et pendant la génération du profil. Les mesures de
démarrage portent donc sur le parcours UI contrôlé, pas sur le coût concurrent
des workers. Les comparaisons avec les anciennes mesures de démarrage (dont
v1.25.0) sont indicatives, car le contexte de planification a changé. Pour
mesurer aussi le coût réel des travaux en arrière-plan, utiliser une build release
sur un appareil de test dédié. Pour un lancement manuel du macrobenchmark,
partir également d'une installation propre sur un appareil de test jetable.
Les deux tests historiques démarrent l'application réelle avec/sans profil ;
les quatre autres parcours historiques ouvrent `PerformanceActivity`, exclusivement dans la variante
benchmark, sans inclure cette activité dans `src/main` : défilement d'une liste de 25 cartes
chargées, ouverture du vrai composant de détail, changement de mode via le
sélecteur de la vraie chronologie, et focus sur le dixième jour via un bouton
de test. Le bouton est placé dans les insets de sécurité et expose une description
d'accessibilité avec la date exacte du jour 10 ; le test vérifie l'absence de
cette date avant la navigation et sa présence après le focus. Pour le détail,
`TraceSectionMetric` (mode Sum) mesure la durée entre le callback du clic et
la fin du premier dessin Compose du détail (`mcDetailOpenToDraw`). Le test
attend aussi le marqueur d'accessibilité publié après ce dessin. Cette mesure
n'inclut ni l'injection du clic ni la présentation GPU ; elle remplace uniquement
la métrique de frames de ce parcours, qui échouait faute de slices FrameTimeline
sur l'émulateur. Chaque itération doit fournir exactement une transition et une
durée positive (`mcDetailOpenToDrawCount` et `mcDetailOpenToDrawSumMs`). Le
workflow utilise API 35 (le marqueur asynchrone Android nécessite API 29+).
Les traces restent obligatoires ; aucun résultat absent n'est accepté. Les parcours dédiés utilisent une prévision synthétique de 3 modèles,
10 jours et 24 h visibles, avec horloge relative au jour du test. Ils n'incluent
pas les ViewModels de production, la base Room, le réseau ou la navigation
NavHost. Les trois autres parcours dédiés mesurent les temps de frames et non la latence
bout-en-bout. Seul l'avertissement `EMULATOR` est neutralisé ; pas de dry run.
Les six nouveaux parcours mesurent le défilement de 25 et 50 cartes hétérogènes,
le changement de plage et le focus à J+9 avec événements, le basculement Colonnes/Chrono
et les plages journalières, ainsi que le changement de plage dans le vrai composant
de détail avec fixture hors ligne (sans ViewModel, Room ni NavHost).
Le workflow exige douze succès JUnit, douze résultats JSON avec huit itérations, 96 fichiers Perfetto non vides avec indices distincts,
les mesures de démarrage historiques, les temps de frames des neuf parcours dédiés,
les huit durées du détail avec une transition chacune et les 60
échantillons JVM complets. Un résultat ignoré, absent ou invalide est un échec.

Le résumé GitHub et l'artefact `performance-api35-<run_id>-<run_attempt>`
contiennent les JSON normalisés `weather-performance.json` et
`macro-performance.json`, les preuves XML/JSON sélectionnées dans `performance-selected/`,
ainsi que `performance-artifact-index.json` (noms des artefacts par groupe, chemins et
SHA-256 des traces). Ces rapports sont conservés 90 jours. Les traces Perfetto, journaux,
profil et tentatives brutes sont conservés 30 jours **uniquement** dans les artefacts
individuels `perf-ci-<run_id>-<run_attempt>-<group>`, sans duplication dans le ZIP consolidé.
Télécharger ces artefacts depuis le même run GitHub pour analyser les traces. Un échec partiel ne supprime plus les résultats des
groupes terminés ; il interdit le JSON macro officiel et la validation globale.
La consolidation exige les succès des jobs producteurs. Avec « Re-run failed
jobs », les artefacts des jobs déjà réussis du même run peuvent être réutilisés ;
le dernier artefact de chaque groupe est sélectionné et les empreintes du profil
et des deux APK communs sont contrôlées. Aucun mélange entre runs distincts.
Si la recompilation lors d'une relance partielle change les APK ou le profil, les
anciens groupes ne peuvent pas être réutilisés ; relancer toute la campagne. Les mesures d'un groupe
sont comparées avec l'environnement de ce groupe ; aucune équivalence matérielle
n'est supposée entre runners. Pour comparer à une autre release ayant
exécuté ce même périmètre, indiquer son identifiant numérique de run dans
`baseline_run_id` lors du déclenchement manuel. Les deux rapports précédents
sont téléchargés du même dépôt. Par défaut, sans identifiant, la référence figée
`/scripts/performance-baselines/v1.25.0/` (run 47083836716) est utilisée, y compris
après expiration des artefacts GitHub. Les nouveaux scénarios n’ont pas de référence
v1.25.0 et ne reçoivent pas de delta. Les deltas sont indicatifs, sans seuil bloquant.
Comparer à matériel, image Android, JDK et conditions identiques. Le détail
utilise une nouvelle métrique non comparable aux anciens temps de frames. Les anciens
runs (avant l'extension) ne possèdent pas ces rapports normalisés. Aucun seuil
chronométrique ne bloque la release et aucun profil n'est automatiquement committé.
Le test JVM peut aussi être lancé localement :

```powershell
$env:METEOCOMPARE_PERFORMANCE = '1'
.\gradlew.bat :app:testReleaseUnitTest --tests com.meteocompare.app.performance.WeatherPerformanceTest
python scripts/report_weather_performance.py
```

Les runners Ubuntu standards sont gratuits pour les dépôts publics (hors
conditions particulières de stockage) ; dans un dépôt privé, le quota du compte
s'applique. Le workflow reste manuel. Les jobs Android sont bornés à 90 minutes chacun (JVM 45 min, consolidation 30 min). Cette isolation consomme davantage de minutes et de stockage, mais réduit le périmètre à rejouer.

Références : [Macrobenchmark en CI](https://developer.android.com/topic/performance/benchmarking/benchmarking-in-ci),
[configuration des Baseline Profiles](https://developer.android.com/topic/performance/baselineprofiles/configure-baselineprofiles).


## Non-régression v1.25.1 : performance P1/P2

Les corpus et contrôles obligatoires historiques sont inchangés. Quatre nouveaux
consommateurs JUnit ajoutent 1 178 scénarios d'équivalence :

| Consommateur | Scénarios | Comparaison |
|---|---:|---|
| `SolarWindowEquivalenceTest` | 600 | Oracle physique indépendant, résultat et provenance |
| `ClimateBoundedEquivalenceTest` | 150 | Ancienne agrégation, ordre exact des additions |
| `TimelineNumericEquivalenceTest` | 128 | Empreintes numériques v1.25.1, quatre moteurs, points horaires et journaliers |
| `TimelineEventAssignmentTest` | 300 | Ancienne affectation, égalités et doublons |

Les empreintes numériques actives `timeline_v1251_numeric_sha256.tsv` ont été calculées avant les corrections du candidat et ne doivent pas être régénérées pour résoudre un échec. Les anciennes empreintes complètes v1.25.0 sont archivées hors du classpath de test dans `docs/weather-reliability/timeline_v1250_sha256.tsv`. Les preuves
`METEOCOMPARE_CONSOLIDATION_V1` ne sont émises qu'après les assertions, et les
rapports Debug/Release exigent les compteurs exacts. Le test ERA5 réel exige en
plus l'égalité exacte avec l'agrégateur v1.25.0 et conserve l'oracle Decimal
indépendant. Les données réelles doivent être acquises et versionnées selon la
procédure précédente ; les fixtures synthétiques ne les remplacent pas.

Les tests instrumentés existants (API 35/36) sont conservés et complétés par la
vérification des changements d'événements et de disposition. Les nouveaux
macrobenchmarks restent manuels et non bloquants pour la publication ; les
mesures de rendu doivent être confirmées sur appareil physique.

### Anomalies thermiques locales dans la chronologie journalière

Les dispositions Colonnes et Timeline (Chrono) utilisent la même carte de dates
civiles → `DailyThermalAnomalies`. Elle est recalculée lorsque les prévisions ou
les références climatiques changent. Elle est indépendante du moteur de
consensus, des points de chronologie, des événements et de la sélection de plages.
Les écarts Tmax/Tmin sont signés, à une décimale, convertis comme **différences**
(°F = °C × 1,8, sans +32). La couleur reprend la convention du résumé climatique
(chaud/froid/neutre), sans constituer un niveau de vigilance. Si aucune référence
n'est disponible, la voie n'est pas affichée ; si une date ou une extrême manque,
les tirets préservent l'alignement. Le mode horaire reste inchangé.

Vérifications : `TimelineThermalDataTest` (dates, 29 février, données invalides,
unités et actualisation), `Issue60GeographicRegressionTest` (1 300 cas, comparaison
exacte avec le calcul existant et libellés français/anglais),
`ChronoTimelineTemperatureTest` (géométrie de la voie), `TimelineThermalRenderTest`
(changement d'unités et disposition, données absentes, alignement, grande police
et thème sombre) et `CityDetailContentTest.dailyTimelineReceivesClimateNormalsAfterLoading`
(chemin de données réel de l'écran). Les cinq nouveaux tests instrumentés sont
obligatoires sur API 35 et 36 via `--require-v1251` dans Quality checks et Release.
Les benchmarks historiques restent inchangés : ils n'injectent pas de référence
climatique dans leurs fixtures, afin de préserver la comparabilité.

### Rejeu des exports réels

Les 28 fixtures réelles sont consommées par `ParisForecastReplayTest`, `CoastalForecastReplayTest` et `GlobalForecastReplayTest`, avec le lecteur commun `RealForecastReplay`. Les 476 000 comparaisons numériques et 20 000 points techniques (exports v4 à v7) sont des références figées, non des observations. Les reçus de rejeu sont obligatoires dans les deux variantes Debug et Release avec `--require-corpus both`. Ne pas supprimer un corpus utilisé ni recalculer les résultats attendus pour faire passer un test.

Les cinq exports v7 du 10/12/2026 conservent leurs sorties publiques originales dans `conditions.tsv` à titre de preuve d'audit. Les tests comparent les valeurs, les votes techniques, les distributions de ciel, les raisons de départage et les durées solaires à ces références figées ; les nouvelles conditions publiques sont vérifiées par des assertions ciblées indépendantes. Les précipitations à cumul central nul restent possibles, le risque brut sous 50 % est affiché « <50% » sur les surfaces textuelles, les rafales centrales inférieures au vent consolidé sont masquées sans modifier les données ni les plages intermodèles, et les parts des scénarios sont arrondies par la méthode des plus forts restes avant limitation du nombre de variantes affichées.


### Optimisation du temps GitHub Actions

- **Quality complète** : le job JVM compile les deux APK Debug/Hilt AndroidTest une seule fois.
  Les deux appareils API 35/36 reçoivent exactement les mêmes binaires, avec un manifeste
  SHA-256 liant le dépôt, le commit et le run. Les tests Android sont exécutés directement
  par `adb shell am instrument -w -r` (runner Hilt inchangé), sans Gradle ni compilation
  sur les appareils. Le convertisseur `instrumentation_report.py` exige le compte `numtests`,
  un résultat terminal réussi, un compte final cohérent, aucune assertion/erreur/skip et des
  cas uniques. Il produit le XML à partir des événements réels ; le journal brut est conservé.
  Les rapports HTML AGP ne sont plus produits par ce chemin. Aucun filtre de tests pour Quality.
- **Quality légère** : uniquement README/CHANGELOG, Markdown `docs/`, badges SVG/JSON et
  notes de release/changelogs précisément autorisés. Les contrôles Python et métadonnées
  restent complets. Un diff inconnu, une suppression, un changement de ressources Android,
  de code, de dépendances ou de scripts impose la Quality complète. `workflow_dispatch`
  et `force_full: true` imposent toujours la validation complète. La conclusion légère
  ne produit aucune preuve réutilisable et n'autorise ni Performance ni Release.
  Configurer la protection de branche sur le check stable `Quality validation status`
  (les anciens checks spécifiques aux jobs peuvent être ignorés par GitHub lorsque le scope
  est léger). Les règles de protection du dépôt doivent être adaptées côté GitHub si nécessaire.
- **Performance** : génération réelle du Baseline Profile sur son AVD dédié, puis une compilation
  unique des APK benchmark, signature vérifiée, et transfert aux six groupes. Ils exécutent
  AndroidJUnitRunner directement avec les filtres historiques. AndroidX Benchmark écrit ses
  propres JSON et traces dans son répertoire média par défaut
  (`/storage/emulated/0/Android/media/com.meteocompare.benchmark` sur les AVD API 35).
  Ne pas transmettre `additionalTestOutputDir` avec un alias de ce répertoire : AndroidX
  pourrait déplacer la trace sur elle-même. Aucune mesure n'est générée par le convertisseur XML. Les 13 parcours, 104 itérations et 104 traces restent exigés.
  Même politique de retry et diagnostics qu'avant. Le mode local Gradle historique reste
  utilisable via `scripts/run_performance_checks.sh all`.
- **Release** : réutilisation facultative d'une preuve Quality complète, réussie, issue du dépôt
  et de `master`, sur le commit exact (pas de pull request). Vérification de l'API GitHub, du
  run et de sa tentative, de tous les jobs obligatoires, des hashes et des preuves XML/JSON
  des tests et corpus. Une preuve absente/expirée/incompatible ou une API indisponible déclenche
  le fallback Quality complet ; l'entrée manuelle `force_full_quality` permet de l'imposer.
  `quality_run_id` permet de désigner une exécution précise. Les preuves sont vérifiées avant
  le build de publication. Les contrôles de version, 16 Kio, packaging, signatures APK/AAB,
  certificat F-Droid et la compilation reproductible sans caches restent obligatoires.
- **Caches** : conserver le cache Gradle existant des seuls jobs de compilation ; installation
  SDK conditionnelle. Cache exact des images système API 35/36 par version de runner, jamais
  d'AVD, de snapshot ou de données applicatives. Les mesures conservent leurs métadonnées Android
  et hôte. Aucun cache de build/configuration sur le build de publication.
- **Rétention et usage** : APK intermédiaires 7 jours, logs de compilation benchmark 14 jours,
  preuves Quality et traces brutes 30 jours, rapports consolidés et usage 90 jours. L'artefact
  `*-usage*.json` rapporte les minutes écoulées cumulées des jobs terminés et celles des jobs
  encore en cours au moment du relevé. Ce n'est pas le temps facturé GitHub ni la durée totale
  du workflow. Sponsors : une fois par jour à 03:17 UTC et déclenchement manuel.
  Le workflow d'acquisition ERA5 reste manuel et inchangé.

Les téléchargements d'APK et de preuves scellées acceptent les deux structures de
`actions/download-artifact@v7` : extraction directe lorsqu'un seul artefact correspond,
ou sous-dossiers nommés pour plusieurs tentatives. Le manifeste, le SHA du commit, le
run, le dépôt et tous les hashes restent obligatoires ; un mélange des structures est rejeté.
Les preuves Android sont téléchargées explicitement dans les dossiers API 35 et 36.
Pour le profil et les groupes de performance, la liste paginée des artefacts du run
permet de télécharger le dernier artefact de chaque groupe par son nom exact, dans un
sous-dossier portant ce nom. Une tentative expirée ou un téléchargement incomplet ne
permet jamais de revenir à une tentative plus ancienne ; les autres groupes disponibles
restent exploitables pour le diagnostic. Aucun contrôle de validation n'est allégé.

### Précontrôle KVM des runners Android

Quality API 35/36 (y compris le fallback de release), le Baseline Profile et les six
groupes de macrobenchmarks exécutent `scripts/ensure_kvm.py` immédiatement après le
checkout. Le script vérifie KVM sous l'identité réelle du runner (ouverture de `/dev/kvm`,
version de l'API et création puis fermeture d'une VM de contrôle). Si nécessaire, il attend
udev, charge les modules correspondant au processeur lorsque le périphérique manque, et
corrige directement les permissions du périphérique existant. Les commandes et sondages
sont bornés ; un runner sans virtualisation utilisable échoue avant les préparations coûteuses.
Il n'y a pas de création artificielle de périphérique ni de bascule vers l'émulation CPU
logicielle (`disable-linux-hw-accel: false`, `-accel on`). La configuration graphique des tests qualité reste inchangée ; celle des
mesures de performance utilise le mode SwiftShader direct décrit plus haut. Aucun contrôle de tests ou de preuve n'est contourné.

Le journal `kvm.log` est conservé dans `androidTest-reports-api35/36` ou dans l'artefact
`perf-ci-<run>-<attempt>-<group>` même si aucun AVD n'a démarré. Si la réparation ne suffit
pas, consulter ce journal et relancer les jobs en échec sur un nouveau runner GitHub ;
le retry interne des macrobenchmarks reste réservé aux incidents de lancement/transport,
et ne peut pas rendre disponible un hyperviseur absent. La réparation des permissions
est prévue uniquement pour les runners Linux GitHub hébergés et jetables.

La première campagne réelle après cette migration doit vérifier le lancement ADB, la remontée
intégrale des preuves et la comparaison de la consommation de runners. Les tests Python de
protocole, de provenance, de scope et de reprise d'incidents ne remplacent pas cette validation
sur les émulateurs Android et GitHub Actions.

### Historique météo (#73)

Voir [la documentation de l’historique](docs/weather-history.md). Le groupe `history` ajoute un macrobenchmark Android (8 itérations) ; `history_accuracy_30d` ajoute une charge JVM (12 échantillons). Les contrôles existants restent obligatoires.

Les tests `HistoricalWeatherUiTest` contrôlent également l’alignement du rail et des métriques entre passé et prévisions, les libellés de période, la capsule Bilan et la présence des événements météo lorsque l’historique est désactivé. Vérifier visuellement les thèmes clair/sombre et la taille de police agrandie sur appareil.

### Local storage maintenance

See `docs/storage-maintenance.md`. Run `StorageRetentionTest` and `StorageWriteGateTest` in both JVM variants, `StorageMaintenanceRoomTest` and the maintenance test in `HistoricalWeatherRepositoryTest` on both Android APIs, and `scripts/tests/test_storage_maintenance.py` in the Python quality suite. On a device, check `adb logcat -s MeteoCompare/Storage` in Debug after an offline maintenance run; verify retained favorites and shared department caches, deletion of expired/orphan data, and conditional idle reclamation of a large database/WAL. Do not equate SQLite logical deletion with immediate file shrinkage.

### Diagnostic indépendant de la Home (25 et 50 villes)

Le workflow manuel **Home diagnostics (on demand)** (`.github/workflows/home-diagnostics.yml`)
sert à distinguer un problème de rendu/interaction de la Home d'un problème lié
à Macrobenchmark, Perfetto ou à l'émulateur. Il ne remplace ni `Quality checks`,
ni `Performance checks`, ni les critères de publication. Il n'est pas lancé sur
les push/PR. Après intégration sur la branche par défaut, ouvrir Actions, choisir
ce workflow et cliquer sur **Run workflow**.

- `group=all` : Home25 et Home50 ; sélection individuelle possible.
- `scenario=all` : `idle`, `install`, `launch`, `detail`, `static`, `scroll` et `macro` pour chaque groupe.
- `scenario=controls` : seulement `idle` et `launch`, soit quatre jobs avec `group=all`.
- `scenario=isolation` : `idle`, `install`, `launch`, `detail`. Choisir `group=home50` pour quatre jobs.
- `benchmark_run_id` : facultatif. Pour reproduire un échec précis, utiliser
  l'identifiant de la campagne Performance checks (par exemple `49499231123`)
  tant que son artefact `benchmark-apks` est disponible. Les deux APK et le
  profil sont vérifiés avec le manifeste et les SHA-256 de la campagne source.
  Sans identifiant, les deux APK benchmark sont reconstruits une seule fois à
  partir du commit sélectionné, sans générer de nouveau Baseline Profile ; ce
  n'est pas une reproduction binaire exacte d'une campagne officielle.

Les jobs sont indépendants (API 35, Pixel 5, KVM obligatoire, SwiftShader
et Vulkan désactivé comme dans le workflow de performance). Chaque job démarre
un AVD neuf et installe les mêmes APK vérifiés (sauf `idle`, sans installation) ; pas de relance automatique ni
annulation des autres scénarios en cas d'échec. `idle` observe le lanceur Android
pendant huit périodes de 15 secondes sans installer ni lancer MeteoCompare.
`launch` ouvre huit fois la vraie Home et vérifie l'activité au premier plan
avant et après 15 secondes, sans dump UI, gestes ni instrumentation. La reprise
de l’activité est vérifiée par plusieurs lectures bornées de `dumpsys activity`,
conservées dans les artefacts ; une absence de confirmation n’est pas un crash QEMU.
`install` installe les deux APK puis observe le lanceur sans ouvrir l’application.
`detail` applique le même protocole que `launch` à l’écran détail de la fixture
existante, sans modifier l’APK. Un job ignoré conserve les résultats des étapes
de préparation dans `setup-outcomes.log`. Le test `launch` ne
prouve pas que toutes les cartes sont rendues. `static` ouvre la vraie
`PerformanceActivity` huit fois, vérifie la première carte et attend 15 secondes
sans défiler. `scroll` reprend les cinq gestes du benchmark sur la vraie Home,
sans Macrobenchmark ni Perfetto ; la durée des gestes ADB et l'attente de repos
ne sont qu'une approximation de UiAutomator. `macro` exécute le test officiel
inchangé avec huit itérations et validation des métriques et des huit traces.

Les résultats figurent dans le résumé Actions et les artefacts
`home-diagnostic-<run>-<attempt>-<group>-<scenario>` (conservés 30 jours).
Les journaux contiennent les étapes des itérations et des gestes, les arbres
UI XML (hors macro), logcat, état ADB, échantillons de l'hôte et diagnostics
QEMU ; les résultats macro natifs sont conservés lorsqu'ils sont récupérables.
Un arrêt de l'émulateur peut empêcher la récupération des dernières données.
Un scénario incomplet n'est jamais présenté comme réussi. Une capture UI XML
manquante ou invalide est retentée au plus trois fois, uniquement avec ADB
connecté, sans relancer l'activité ni les gestes. Le rapport distingue un
échec de capture d'une perte ADB avec statut natif QEMU 11.

Après la campagne 49751024450, utiliser `scenario=isolation` et `group=home50`, avec les
mêmes APK (run 49499231123 si disponible). Si `idle` échoue, investiguer
l'émulateur sans MeteoCompare ; si `idle` réussit et `launch` échoue,
comparer les APK d'une ancienne version et de la 1.27. Si les deux passent
mais `static` échoue, isoler l'interaction avec UiAutomation. Des résultats
sur des hôtes indépendants orientent le diagnostic sans prouver une causalité.

| Statique | Défilement | Macro | Piste à examiner |
| --- | --- | --- | --- |
| Échec | — | — | Initialisation/rendu, état de l'émulateur |
| OK | Échec | — | Défilement, cartes, gestes ou rendu |
| OK | OK | Échec | Macrobenchmark, Perfetto, compilation/setup ou émulateur |
| OK | OK | OK | Échec intermittent ou non reproduit |

Ces comparaisons orientent les investigations, sans prouver une causalité :
les runners sont distincts et les séquences ADB et Macrobenchmark ne sont pas
strictement identiques. Pour comparer une ancienne version de l'application,
relancer le workflow avec l'ID de sa campagne officielle encore disponible.
Pour une comparaison cohérente, lancer une nouvelle campagne complète plutôt
que relancer seulement les jobs en échec.

### Isolation du rendu Home après la campagne 49755982052

Les trois témoins (`idle`, `install`, `detail`) ont réussi 8/8, alors que
`launch` a perdu ADB à la troisième ouverture (QEMU statut 11). Pour isoler
les changements d'interface, choisir `group=home50`, `scenario=ablation` et
**laisser `benchmark_run_id` vide**. Le nouveau fixture benchmark doit être
compilé : les anciens APK ne contiennent pas les variantes. Une seule paire
APK est construite et vérifiée pour les jobs, avec les mêmes données
hétérogènes, paramètres d'émulation, huit ouvertures et attentes de 15 s.
Aucun de ces scénarios n'utilise UiAutomation ou Perfetto.

| Variante | Différence avec la référence |
| --- | --- |
| `reference` | Home normale, première carte dépliée (rendu de production actuel) |
| `compact` | Dernière carte dépliée (hors de la fenêtre initiale) ; premières cartes compactes |
| `no_indicator` | Indicateur de convergence détaillé retiré, le reste de la carte est conservé |
| `no_arc` | Même indicateur, mêmes dimensions et textes, mais aucun Canvas d'arc |
| `fixed_width` | Ancien Canvas Compose, largeur fixe maximale sans `rememberTextMeasurer` (peut modifier l'agencement) |
| `legacy_arc` | Ancien Canvas Compose, largeur dynamique |

Le mode par défaut reste `NORMAL`. Seule `PerformanceActivity` (source set
`benchmark`) fournit la variante à la composition Home, à partir de paramètres
de diagnostic explicites. Le script exige un marqueur `McHomeDiagnostic` de
la composition pour chaque ouverture ; un ancien APK ou une variante non
confirmée n'est jamais un succès. Les marqueurs et réponses ADB sont conservés.
La CI officielle et les scénarios Macrobenchmark ordinaires n'activent aucune
variante. Ce nouvel APK, reconstruit sans nouveau profil, ne doit pas être
confondu avec celui de la campagne 49499231123. Si la référence ne reproduit
pas le SIGSEGV, la comparaison n'est pas concluante. Même si une variante
survit, répéter sur des hôtes comparables et comparer à la 1.26 avant de
modifier les fonctionnalités. Les mesures de performance officielles ne sont
pas remplacées par ces diagnostics.

### Rendu du cercle après la campagne 49758889794

Les variantes `no_indicator` et `no_arc` ont réussi 8/8 ; `reference` et
`fixed_width` ont perdu QEMU (statut 11) au premier cycle. Le contrôle
`compact` n'a pas confirmé l'activité au deuxième lancement. Les deux succès
étaient sur AWS, les deux SIGSEGV sur Azure : l'association avec les arcs est
forte mais ne démontre pas à elle seule une causalité.

Le rendu de production rasterise maintenant le cercle à la densité réelle sur
un Canvas Android logiciel adossé à un bitmap transparent, mémorisé par
composition (taille, couleurs, score). Le texte reste un Text Compose ; les
scores, couleurs, dimensions et sémantiques de clic sont conservés. Le dessin
Canvas Compose antérieur est réservé aux témoins `legacy_arc` et `fixed_width`.

Pour comparer, lancer `group=home50`, `scenario=ring_compare`, sans ID de
campagne source. Les trois jobs reconstruisent et partagent une paire d'APK :

| Variante | Rendu |
| --- | --- |
| `reference` | Nouveau bitmap logiciel, libellé dynamique |
| `legacy_arc` | Ancien Canvas Compose, libellé dynamique |
| `no_arc` | Pas d'arc, libellé dynamique |

Le scénario `ablation` comporte désormais six variantes. Chaque variante
expérimentale effectue huit démarrages à froid (`am force-stop` avant le
lancement), afin d'éviter la course entre la transition vers le launcher et le
redémarrage de l'activité observée dans `compact`. Les mesures officielles ne
changent pas de protocole. Les noyaux des runners sont indiqués dans le résumé ;
les machines restent indépendantes, donc répéter sur des hôtes comparables.
Même si le nouveau rendu réussit, relancer les benchmarks officiels sur le
nouveau commit ; les diagnostics ne remplacent ni les mesures ni les traces
Perfetto exigées. Les mesures du nouveau rendu constituent une nouvelle
référence de performance.

### Netteté du cercle après la campagne 49763263608

`reference` (bitmap logiciel, AWS) et `no_arc` (Azure) ont réussi 8/8.
`legacy_arc` (AWS) a réussi 1/8 puis QEMU a quitté avec le statut 11.
Les APK et la version de l'émulateur étaient identiques. Cela renforce
l'hypothèse du rendu des arcs mais ne remplace pas le benchmark officiel.

Le bitmap de production est maintenant calculé à deux fois la résolution
physique allouée, puis réduit avec filtrage logiciel à la taille exacte de
la jauge. Compose affiche le résultat sans agrandissement ; le pourcentage
reste un texte Compose indépendant. Les tests Android vérifient les dimensions,
la transparence, les pixels de bord anticrénelés et les scores limites.

Pour vérifier la netteté à 100 %, enregistrer un PNG natif plutôt qu'une
capture redimensionnée de la fenêtre de l'émulateur :

```bash
adb shell screencap -p /sdcard/convergence.png
adb pull /sdcard/convergence.png
```

Relancer `ring_compare` puis les performances officielles sur le nouveau
commit, sans réutiliser les anciens APK.
