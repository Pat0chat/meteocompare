# Historique météo et vérification des prévisions (v1.27.0, #73)

## Utilisation

- Dans la chronologie journalière, choisir 0, 3 ou 5 jours passés (5 par défaut).
- En mode colonnes, l'ouverture reste centrée sur aujourd'hui. Les jours passés sont à gauche, avec le même composant et les mêmes lignes que les prévisions, un fond discret et le libellé Passé avec une marge supérieure commune de 4 dp. La provenance est précisée dans le popup. Les commandes compactes Passé et Aujourd'hui, à côté du sélecteur Non/3 j/5 j, permettent aussi de naviguer directement.
- En mode graphique Chrono, les jours passés utilisent les mêmes rangées et axes que les prévisions. La zone passée est ombrée, la frontière avec aujourd’hui est visible et la courbe de température est interrompue entre les deux périodes. La sélection se fait sur la date, la condition ou le bouton de bilan.
- Toucher une journée passée ouvre le seul dialogue de vérification : résumé météo illustré, onglets Modèles, Évolution et Statistiques. Les trois variables (Tmax, pluie, vent) sont visibles ensemble : barres signées par variable dans Modèles, graphiques horodatés pour la série choisie dans Évolution, MAE et couverture dans Statistiques. Un seul menu contextuel par onglet (échéance, série ou période + échéance). Les valeurs, références et biais détaillés se déplient par modèle, un seul à la fois. Dans Statistiques, le biais signé est présenté sous un titre unique, dans trois lignes alignées (variable à gauche, valeur à droite) ; la couverture reste sous la MAE, avec un libellé complet pour les lecteurs d’écran. Un biais indisponible est affiché par un tiret. Les comparaisons des quatre moteurs conservent leur instant commun par variable. Les jours futurs n'ouvrent pas ce dialogue.
- Les boutons de complément explicites récupèrent les prévisions archivées et, lorsque nécessaire, une plage de références de 7 ou 30 jours. Les valeurs indisponibles restent absentes. Le mode manuel n'autorise aucun téléchargement au simple défilement.

## Contrat scientifique

- La Historical Weather API fournit une référence de grille estimée, non une observation de station. Le cache de calibration existant fournit la même famille de référence pour Tmax, précipitations et vent moyen maximal.
- La Forecast API (ECMWF IFS) peut fournir une estimation récente de remplacement. Elle n'est jamais utilisée pour calculer des erreurs. Sa disponibilité et celle du code WMO/ensoleillement varient selon les sources et dates. Ne jamais fabriquer de cumul nul, d'heure de soleil ou de condition si la donnée est absente.
- Previous Runs donne des échéances horaires fixes, pas nécessairement un run unique émis à une heure précise. Réutilisation du bootstrap existant : bornes physiques, couverture civile complète, décalage de la pluie à H+1 et journées de 23/25 heures. Comparaisons par variable et échéance, sans mélanger les sources de modèles connues comme différentes.
- Le signe de l'écart est prévision moins référence. La MAE est la moyenne des erreurs absolues, le biais la moyenne des erreurs signées, sur les jours comparables uniquement. Le nombre de jours disponibles est affiché. Ni le soutien des modèles ni la convergence ne sont une probabilité d'exactitude.
- Les captures locales sont horodatées avant le jour cible. Les quatre moteurs sont comparés seulement pour un instant commun effectivement enregistré, pour Tmax, pluie centrale et vent maximal. Le contexte de calcul est identifié par une empreinte et la version de l'application. Aucun recalcul rétrospectif avec les poids d'aujourd'hui. Les captures consolidées commencent lors des consultations de l'écran Comparaison des moteurs après mise à jour ; pas de backfill ni de quatre consolidations supplémentaires à chaque refresh.

## Ressources et confidentialité

- Cache historique jetable indépendant, écrit atomiquement, clé ville/coordonnées/fuseau, 64 fichiers maximum. TTL 24 h pour les références complètes, 6 h sinon ; fenêtre de vérification élargie séparée. Suppression avec le cache de la ville. Pas de localisation courante ni d'historique de déplacements.
- Pas de requête à la Home, au démarrage ni aux notifications/widgets. Consultation à la demande ; cache/calibration avant réseau. Pas de nouveau worker. Les téléchargements explicites Previous Runs alimentent la table existante de calibration, comme l'action de bootstrap déjà disponible ; les nouvelles références du cache historique ne modifient pas cette table.
- Rétention des instantanés locaux étendue de 5 à 12 jours, toujours un lot par tranche de 3 h. Pas de migration Room : mêmes tables et colonnes, préfixe ENGINE: distinct des modèles.
- Préférence 0/3/5 conservée localement ; conversion des unités seulement à l'affichage.

## Exports et contrôle qualité

- Export de diagnostic existant : ajout facultatif `historicalWeather`, seulement pour les jours historiques déjà en cache (aucun accès réseau). Schéma principal v7 inchangé.
- Aucun bouton ni lancement d'export dans le popup. L'export de diagnostic principal reste accessible depuis son emplacement habituel.
- Tests unitaires de dates, cache, valeurs invalides, déduplication et exclusion des références provisoires. Test Compose du déclenchement exclusif du dialogue par clic.
- Nouveau macrobenchmark `openHistoricalDay` sur une fixture hors ligne utilisant les composants réels, isolé dans le groupe `history`. 13 parcours × 8 = 104 itérations/traces exigées. Nouveau workload JVM `history_accuracy_30d` : 6 workloads × 12 = 72 échantillons. Les anciennes références de performance restent comparables sur leurs métriques communes.
- Exécuter Quality et Performance sur le commit définitif, puis vérifier manuellement les API historiques, le popup, le scroll, les langues, le mode manuel et les fuseaux. Les performances Android et les réponses réelles des API ne sont pas établies par les tests autonomes.
