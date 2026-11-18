# Politique de confidentialité — MeteoCompare

*Dernière mise à jour : 22 décembre 2026*

**Langues / Languages / Sprachen / Idiomas / Lingue :** [Français](PRIVACY.md) · [English](PRIVACY.en.md) · [Deutsch](PRIVACY.de.md) · [Español](PRIVACY.es.md) · [Italiano](PRIVACY.it.md)

## TL;DR

**MeteoCompare n'utilise pas vos données à des fins de profilage, de publicité ou
d'analytics.** L'application ne contient ni SDK publicitaire, ni analytics, ni
crash reporting, ni système de compte.

Les favoris, préférences et caches applicatifs sont stockés localement. Certaines
informations nécessaires au fonctionnement météo quittent toutefois l'appareil :
une recherche de ville est envoyée au service de géocodage Open-Meteo, et les
coordonnées des lieux consultés sont envoyées aux API météo Open-Meteo. Pour la
Vigilance française, un code de département peut être envoyé au Worker public
MeteoCompare. Lorsque l’utilisateur ouvre explicitement le radar pluie, les
coordonnées de la localité sont également utilisées pour charger les images
RainViewer et les tuiles cartographiques OpenStreetMap. Pour calibrer les
modèles sur des mesures réelles, seul l'identifiant d'une station d'aéroport
proche est envoyé à l'Iowa Environmental Mesonet.

---

## 1. Données traitées par MeteoCompare

MeteoCompare ne constitue pas de fichier d'utilisateurs et n'utilise aucune donnée
à des fins de profilage, analyse d'audience, publicité ou suivi inter-applications.

Concrètement :

- ❌ Pas de Google Analytics, Firebase Analytics ou SDK équivalent
- ❌ Pas de Crashlytics ou autre crash reporting distant
- ❌ Pas de publicité ni réseau publicitaire
- ❌ Pas d'Advertising ID (`AD_ID`)
- ❌ Pas de compte MeteoCompare
- ❌ Pas de cookies ou WebView de suivi
- ❌ Pas de fingerprinting volontaire de l'appareil
- ❌ Pas de suivi inter-applications

Les seules transmissions réseau effectuées par l'application sont celles nécessaires
aux fonctions décrites dans les sections 2, 3, 4 et 12.

## 2. Open-Meteo

MeteoCompare utilise les API publiques d'[Open-Meteo](https://open-meteo.com/)
pour la recherche de lieux, les prévisions météo, certaines données historiques
et les données marines.

### Informations envoyées à Open-Meteo

Selon l'action effectuée dans l'application :

- **Recherche d'une ville** : la chaîne de recherche saisie est envoyée à l'API
  de géocodage Open-Meteo.
- **Chargement ou actualisation d'un lieu** : les coordonnées du lieu consulté
  (latitude et longitude), les variables météo demandées, les modèles choisis et
  les paramètres techniques nécessaires à la requête sont envoyés aux API
  Open-Meteo.
- **Chargements automatiques ou widgets** : les coordonnées d'une ville favorite
  peuvent être réutilisées pour actualiser ses données météo sans que l'utilisateur
  ressaisisse la ville à chaque fois.

Comme pour toute connexion Internet, Open-Meteo reçoit également l'adresse IP
source et des informations HTTP techniques nécessaires à l'acheminement de la
requête.

MeteoCompare n'envoie pas à Open-Meteo de compte Google, d'identifiant publicitaire,
d'identifiant Android propre à l'application, de nom, d'adresse e-mail ou de liste
complète de favoris.

### Conservation côté Open-Meteo

La politique actuelle d'Open-Meteo indique que le service API gratuit peut conserver
des **journaux de serveur pendant 90 jours** à des fins de diagnostic, maintenance
et prévention des abus. Ces journaux peuvent notamment contenir des informations
sensibles présentes dans les requêtes, par exemple des **coordonnées géographiques**.
Open-Meteo indique que ces journaux sont supprimés après 90 jours et ne sont pas
partagés avec des tiers.

Cette conservation est effectuée par Open-Meteo selon ses propres conditions et
sa propre politique de confidentialité :
[open-meteo.com/en/terms](https://open-meteo.com/en/terms).

Les données obtenues via Open-Meteo sont fournies sous licence **CC BY 4.0**.
MeteoCompare les agrège, les compare et les transforme avant affichage. Attribution
et licence : [open-meteo.com/en/license](https://open-meteo.com/en/license).

## 3. Vigilance Météo-France via le Worker MeteoCompare

Pour les villes françaises, l'application peut interroger le Worker public
`https://meteocompare.app/_mcx/vigilance` afin d'afficher la Vigilance officielle
Météo-France.

L'application envoie uniquement les paramètres fonctionnels suivants :

- le **code du département** (par exemple `91`) ;
- `coast=1` lorsque la localité est identifiée comme côtière, afin d'inclure la
  vigilance littorale.

Le Worker gère côté serveur l'authentification Météo-France et le cache. Aucun
identifiant, mot de passe ou token Météo-France n'est embarqué dans l'application.

Comme pour toute requête HTTPS, l'infrastructure réseau qui héberge ou protège le
Worker reçoit l'adresse IP source et les paramètres de la requête. MeteoCompare
n'utilise pas volontairement ces informations pour profiler, suivre ou identifier
les utilisateurs.

Les villes hors France ne déclenchent aucun appel Vigilance. Lorsqu'une ville est
supprimée des favoris, son état Vigilance en mémoire est supprimé et le cache
persistant correspondant est purgé conformément au fonctionnement de l'application.

## 4. Radar pluie : RainViewer et OpenStreetMap

La vue radar est optionnelle et ne contacte ces services qu'après son ouverture
explicite depuis la fiche d'une ville.

- **RainViewer** fournit les métadonnées et images des observations radar. Les
  coordonnées (latitude et longitude) de la localité consultée sont incluses dans
  la requête d'image afin de centrer la carte radar.
- **OpenStreetMap** fournit uniquement les tuiles du fond cartographique nécessaires
  à la zone affichée. Les tuiles déjà consultées sont conservées dans un cache HTTP
  local afin d'éviter de les télécharger inutilement à chaque ouverture. Ce cache
  respecte les directives HTTP du serveur et peut être purgé par Android.

Comme pour toute requête HTTPS, ces services reçoivent aussi l'adresse IP source
et les informations HTTP techniques nécessaires à l'acheminement. MeteoCompare
n'envoie ni compte, ni identifiant publicitaire, ni liste de favoris à ces services.

La projection à +15, +30, +45 ou +60 minutes est calculée **localement sur
l'appareil** à partir des dernières images RainViewer : segmentation des zones de
pluie, estimation de leur déplacement et extrapolation avec incertitude croissante.
Aucune donnée future supplémentaire n'est demandée à RainViewer pour produire ce
nowcast.

## 5. Stockage local sur l'appareil

Les données suivantes sont conservées localement par MeteoCompare :

| Donnée | Stockage local | Utilité | Transmission réseau |
|---|---|---|---|
| Villes favorites et leurs coordonnées | DataStore Preferences | Retrouver la sélection de lieux | Les coordonnées du lieu sont envoyées à Open-Meteo lorsqu'une prévision est chargée |
| Modèles météo activés | DataStore Preferences | Respecter la configuration | Les modèles demandés font partie des paramètres des requêtes météo |
| Thème, fréquence de rafraîchissement, affichage du détail et autres préférences | DataStore Preferences | Personnaliser l'application | Non, sauf lorsqu'une préférence modifie directement les paramètres d'une requête météo |
| Langue de l'application | SharedPreferences interne | Choisir la langue de l'interface et des recherches | Le code de langue peut être envoyé au géocodage pour localiser les résultats |
| Cache de prévisions et historiques de calcul | Room SQLite | Démarrage rapide, mode hors-ligne, comparaisons | Le contenu du cache n'est pas téléversé comme tel |
| Cache Vigilance | DataStore Preferences | Limiter les appels réseau et fournir un fallback court | Non comme cache ; de nouvelles requêtes peuvent être faites au Worker |
| Cache HTTP radar/cartographie | `cacheDir` Android (OkHttp, 64 MiB max) | Réutiliser les réponses HTTP et les tuiles OSM selon leurs en-têtes de cache | Non comme cache ; seules les requêtes manquantes ou expirées repartent vers RainViewer / OpenStreetMap |
| Préférences des widgets | DataStore Glance | Conserver ville, couleurs et options du widget | La ville configurée peut déclencher les mêmes requêtes météo qu'à l'intérieur de l'app |

La phrase « stocké localement » signifie que MeteoCompare ne synchronise pas ces
bases ou fichiers vers un serveur MeteoCompare. Elle ne signifie pas que toutes
les informations qu'ils contiennent ne sont jamais utilisées dans une requête
réseau : les coordonnées d'un lieu favori doivent par exemple être envoyées au
service météo pour obtenir ses prévisions.

### Sauvegarde Android

La sauvegarde automatique Android est activée de manière **sélective**. Les règles
de sauvegarde de MeteoCompare autorisent uniquement :

- les préférences générales de l'application ;
- la liste des villes favorites ;
- la préférence de langue.

Ces éléments peuvent être sauvegardés ou transférés par Android vers le compte ou
l'appareil de l'utilisateur selon ses réglages système. MeteoCompare n'a pas accès
à ces sauvegardes.

Les bases Room de cache météo, le cache HTTP situé dans `cacheDir` et les autres
fichiers non explicitement inclus dans les règles de sauvegarde ne font pas partie de
cette sauvegarde applicative sélective.

La désinstallation supprime les données locales de l'application présentes sur
l'appareil. Une sauvegarde Android déjà créée reste gérée par Android et par les
réglages du compte de l'utilisateur.

### Historique des prévisions et diagnostic réseau (v1.28.0)

L'archive des consensus de prévisions passées est un fichier privé sur
l'appareil (hors sauvegarde Android), contenant l'identité et les coordonnées
du favori ainsi que ses prévisions et leurs dates de capture. Elle est bornée à
cinq jours passés et cinq jours futurs, plus aujourd'hui, et à 32 fichiers de
128 Kio au maximum. Elle est nettoyée lors de la suppression d'une ville et
n'est pas alimentée pour « Ma position » ou une localité uniquement configurée
dans un widget. La consultation de cette archive ne déclenche pas de requête
ni de transfert.

Le diagnostic réseau conserve en mémoire au maximum 60 entrées pendant la
session du processus de l'application. Le rapport technique ne contient pas les
noms recherchés, coordonnées, URL, IP, contenus des requêtes/réponses, messages
bruts d'exception ni identifiants. Il indique notamment la version de
l'application, le niveau API Android, les services, catégories d'erreur, phases
et métadonnées techniques de connexion. Il n'est ni enregistré sur disque ni
envoyé automatiquement. Si vous choisissez de le copier, il est placé dans le
presse-papiers Android ; vous décidez ensuite de son partage et le traitement
ultérieur dépend du système et du destinataire choisi.

## 6. Permissions Android

| Permission | Utilité |
|---|---|
| `INTERNET` | Appels HTTPS vers Open-Meteo, le Worker MeteoCompare, RainViewer et OpenStreetMap |
| `ACCESS_NETWORK_STATE` | Détecter l'absence de réseau et adapter l'interface / les requêtes |
| `RECEIVE_BOOT_COMPLETED` | Reprogrammer proprement l'actualisation périodique des widgets après un redémarrage ou une mise à jour de l'application |
| `POST_NOTIFICATIONS` | Afficher les notifications météo locales (résumé quotidien, divergence des modèles, changement de prévision), uniquement si l'utilisateur les active dans les Réglages. Elles sont calculées sur l'appareil : aucun service de push, aucun identifiant ni donnée supplémentaire n'est transmis |
| `ACCESS_COARSE_LOCATION` | Fonction facultative « Ma position » : fournisseur réseau/fusionné, avec consentement explicite. |
| `ACCESS_FINE_LOCATION` | Autorisation facultative : si elle est accordée, acquisition GPS ponctuelle (notamment pour les positions injectées dans l’émulateur). Jamais utilisée en arrière-plan ; la donnée exacte n’est pas stockée. |

MeteoCompare **ne demande pas** :

- la localisation en arrière-plan (`ACCESS_BACKGROUND_LOCATION`) ; la localisation précise (`ACCESS_FINE_LOCATION`) est facultative et n’est consultée qu’après consentement au premier plan ;
- l'accès aux contacts, photos ou fichiers externes ;
- l'accès au téléphone ou aux SMS ;
- Bluetooth ou NFC ;
- l'identifiant publicitaire.

Par défaut, la ville est **choisie par l'utilisateur**. La fonction facultative
« Ma position » obtient une position approximative uniquement après consentement,
dans une activité visible ; voir la section dédiée ci-dessous.

## 7. Sécurité des transmissions

Les services réseau configurés par MeteoCompare utilisent HTTPS. Les données qui
quittent l'appareil sont donc chiffrées en transit entre l'application et les
serveurs contactés selon les mécanismes TLS standards de la plateforme Android.

## 8. Public cible

L'application n'est pas spécifiquement destinée aux enfants de moins de 13 ans.
Elle ne crée aucun compte, profil publicitaire ou historique serveur MeteoCompare
associé à une identité utilisateur.

## 9. Modifications de cette politique

Si une mise à jour ajoute une nouvelle collecte, un système de compte, une
synchronisation cloud, de l'analytics, de la publicité ou une autre transmission
de données significative, cette politique sera mise à jour avant la publication
de la version concernée.

L'engagement de la branche 1.x reste l'absence d'analytics, de publicité, de
tracking et de profilage par MeteoCompare.

## 10. Contact

Pour toute question sur cette politique :
[github.com/Pat0chat/MeteoCompare/issues](https://github.com/Pat0chat/MeteoCompare/issues)


## 11. Position approximative (v1.19.0, fonctionnalité facultative)

« Ma position » est désactivée par défaut. Lorsque l’utilisateur choisit cette option, MeteoCompare demande ensemble `ACCESS_COARSE_LOCATION` et `ACCESS_FINE_LOCATION` : sur Android 12+, il peut choisir « Exacte » ou « Approximative ». Si « Approximative » est choisie, MeteoCompare n’interroge **jamais** `GPS_PROVIDER`. Le choix d’une position exacte permet une acquisition GPS ponctuelle, particulièrement utile sur certains émulateurs. L’offre de précision supplémentaire ne se répète pas après le premier consentement : seul un indicateur local « offre présentée » est mémorisé dans les préférences non sauvegardées (aucune position). Un nouveau choix reste possible dans les paramètres Android. Il n’y a ni permission `ACCESS_BACKGROUND_LOCATION` ni SDK de pistage. L’acquisition ne se produit que lorsqu’une activité est visible (activation, retour au premier plan suivant la politique de fraîcheur, ou rafraîchissement explicite).

La position brute reste uniquement en mémoire pendant la résolution puis réduite localement à une grille de 0,05 degré. Seules les coordonnées de cette cellule et la date de l'actualisation sont stockées dans un DataStore privé `current_location`, non sauvegardé ni transféré. Aucun historique de positions ou de trajectoires n'est enregistré. Les historiques d'évolution des prévisions ne sont pas enregistrés pour cette localité, et le cache précédent est nettoyé lors du changement de cellule ou de la désactivation. Les requêtes de météo des modèles envoient la cellule approximative à Open-Meteo, qui voit également votre adresse IP. Une position approximative reste une donnée de localisation.

Les tuiles de radar consultées peuvent persister temporairement dans le cache HTTP commun jusqu’à éviction. Elles ne sont ni sauvegardées ni transférées, mais restent des données géographiques techniques sur disque.

Les widgets ne déclenchent **jamais** le GPS / la localisation lorsqu'ils sont mis à jour par Android en arrière-plan. Ils utilisent la dernière cellule mémorisée, qui peut donc être ancienne après un déplacement. Pour mettre à jour la position, ouvrez MeteoCompare ou touchez l'action ↻
sur un widget « Ma position » : cela ouvre une activité visible qui peut demander
les autorisations de localisation au premier plan et laisser choisir la précision, sans suivi en arrière-plan. Une acquisition réussie
est réutilisée pendant 30 minutes pour les retours automatiques au premier plan ;
les tentatives trop rapprochées sont limitées. Supprimer la carte « Ma position » efface les préférences de localisation locales et le cache associé.

## 12. Observations de stations : Iowa Environmental Mesonet

Pour calibrer les modèles sur des mesures réelles plutôt que sur une réanalyse,
MeteoCompare compare chaque jour les prévisions passées aux températures relevées
par une station météo d'aéroport (METAR) proche de chaque ville favorite.

- La station est choisie **sur l'appareil**, dans une liste embarquée : la plus
  proche à moins de 25 km et à moins de 150 m de dénivelé. Sans station dans ce rayon,
  la ville garde la réanalyse Open-Meteo et rien n'est envoyé. Une station qui
  n'émet pas jour et nuit est écartée au profit de la suivante.
- Seuls l'**identifiant de la station** (par exemple `LFPO`) et la période
  demandée sont envoyés à l'archive METAR de l'Iowa Environmental Mesonet
  (Iowa State University), `https://mesonet.agron.iastate.edu/`. Ni les
  coordonnées de la ville, ni son nom, ni la liste des favoris ne sont transmis.
- L'altitude de la ville, nécessaire au choix de la station, est demandée une
  seule fois à l'API d'altitude Open-Meteo, puis conservée localement dans les
  `SharedPreferences`.
- La position « Ma position » n'est jamais utilisée pour cette calibration.

Comme pour toute requête HTTPS, ce service reçoit aussi l'adresse IP source et
les informations HTTP techniques nécessaires à l'acheminement.
