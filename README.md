# NavGPS Pro : navigation GPS hors ligne pour Android (moteur Valhalla)

> **NavGPS Pro 1.0** reprend toutes les fonctions de NavGPS 1.4.0 ; seul le moteur d'itinéraire change :
> **Valhalla** (bibliothèque [valhalla-mobile](https://github.com/Rallista/valhalla-mobile)) à la place de GraphHopper.
> Les sources NavGPS 1.4.0 (GraphHopper) sont conservées dans la branche [`navgps-graphhopper`](../../tree/navgps-graphhopper).
>
> - Identifiant Android `fr.navgps.pro` : s'installe **à côté** de NavGPS sans le remplacer.
> - Réseau routier : tuiles Valhalla construites **chaque lundi** par GitHub Actions ([`.github/workflows/tiles.yml`](.github/workflows/tiles.yml), scripts dans [`tiles/`](tiles))
>   et publiées dans les **Releases** du dépôt. L'application lit `releases/latest/download/manifest.json` et télécharge le paquet de chaque région installée.
> - Jeux de tuiles (`tiles/datasets.json`) : France (+ outre-mer, Belgique, Luxembourg, Suisse, Monaco, Andorre), Espagne-Portugal, Italie, Pays-Bas.
>   Les régions d'un même jeu forment un seul réseau ; entre deux jeux, le trajet passe par un passage de frontière calculé à la construction.
> - Le reste de chaque région (fond de carte, adresses, lieux, voies et panneaux, radars, stations, péages, relief) est toujours préparé sur le téléphone.
>
> Tests sur ordinateur : `pip install pyvalhalla==3.9.3 osmium shapely` dans `~/vh` (ou variable `VALHALLA_PY`), puis `./gradlew testDebugUnitTest`.

---

Description d'origine (NavGPS) :

Application de navigation voiture et piéton, **entièrement hors ligne** une fois les données installées.
Internet ne sert qu'aux téléchargements initiaux (régions, voix) et aux mises à jour.
Uniquement des briques libres et gratuites, sans clé d'API ni service Google.

| Fonction | Technologie (libre) |
|---|---|
| Carte vectorielle 2D/3D, style « nuit » | MapLibre Native 13.8 + tuiles **PMTiles** (Planetiler, schéma OpenMapTiles) |
| Itinéraires voiture et piéton | **Valhalla 3.9** embarqué (valhalla-mobile), tuiles préparées chaque semaine sur GitHub |
| Guidage | Calage sur l'itinéraire, détection d'écart, **recalcul automatique**, annonces vocales graduées |
| Recherche d'adresses et de lieux | SQLite FTS4 : OSM + **Base Adresse Nationale** (France) |
| Points d'intérêt | OSM : restaurants, musées, monuments, stations, bornes, parkings, hôtels… |
| Voix | **Piper** (voix neuronales françaises Siwis, Tom, Jessica, Pierre, Gilles) via **sherpa-onnx 1.13.8**, repli sur la synthèse Android |
| Localisation | `LocationManager` Android (GPS), sans Google Play Services |

## Interface

- Écran de lancement animé avec l'image NavGPS, qui sert aussi de fond aux écrans de réglages et de cartes.
- Palette : bleu nuit, cyan lumineux, touches orangées. Panneaux en verre dépoli, itinéraire lumineux à halo cyan.
- 7 véhicules au choix pour le marqueur : berline cyan, électrique néon, sportive orange, coupé rouge, SUV blanc, van ardoise, flèche lumineuse (Réglages › Votre véhicule).
- Marqueur animé en douceur entre deux positions GPS, halo pulsé, caméra inclinée 3D qui suit le cap en navigation.
- Bandeau de manœuvre (grande flèche, distance, rue, aperçu « Puis »), heure d'arrivée, vitesse.
- Bouton **Simuler** : parcourt l'itinéraire sans bouger, pour essayer le guidage et les voix.

## Compiler l'application

1. Installer **Android Studio** (gratuit), ouvrir ce dossier, laisser Gradle synchroniser.
2. *Build › Build APK(s)*, ou en ligne de commande : `./gradlew assembleDebug`
   → `app/build/outputs/apk/debug/app-debug.apk`
3. Installer l'APK sur le téléphone (Android 8.0 ou plus récent).

`app/libs/sherpa-onnx-1.13.8.aar` est inclus (moteur des voix Piper). **Ne pas passer à sherpa-onnx 2.x** :
cette version a retiré espeak-ng, et les voix Piper y deviennent muettes.

## Télécharger une région depuis le téléphone (par défaut)

Dans *Cartes hors ligne*, touchez une région : le téléphone télécharge les données libres puis prépare
lui-même la région, en arrière-plan (service de premier plan avec notification, reprise après coupure) :

1. extraits OpenStreetMap `.osm.pbf` de Geofabrik (les nouvelles régions françaises sont fusionnées
   à partir des anciennes, avec suppression des doublons : `regionbuild/PbfTools.kt`) ;
2. fond de carte : tuiles de l'emprise extraites (requêtes HTTP Range) du fond mondial **Protomaps v4**
   hébergé par Source Cooperative / AWS Open Data (`regionbuild/Pmtiles.kt`, style `navgps-dark-pm.json`
   généré par `tools/style/make_style_protomaps.py`) ;
3. adresses de la Base Adresse Nationale (adresse.data.gouv.fr) ;
4. graphe GraphHopper (CH voiture seulement, pour limiter la mémoire ; le piéton utilise A*) ;
5. index de recherche SQLite FTS4 (portage de `build_search_index.py`).

Limites : la construction du graphe demande beaucoup de mémoire. Les grandes régions (plus de ~300 Mo
de données OSM) peuvent échouer sur les téléphones qui n'accordent que 256 à 512 Mo à une application ;
les « Anciennes régions » plus petites servent alors de solution de repli. Comptez de 15 minutes à plus
d'une heure de calcul, et environ deux fois la taille finale en espace libre pendant la préparation.

## Préparer une région sur ordinateur (facultatif)

Sur un ordinateur (Linux, macOS ou WSL) avec Java 21+, Python 3, `pip install osmium`, `curl` et `zip` :

```bash
cd tools
./prepare_known_region.sh            # liste des régions intégrées à l'appli
./prepare_known_region.sh occitanie  # prépare tools/work/occitanie.zip
# ou, pour une zone libre :
./prepare_region.sh ile-de-france "Île-de-France" europe/france/ile-de-france 75 77 78 91 92 93 94 95
```

Les nouvelles régions françaises regroupant plusieurs anciennes régions Geofabrik (Occitanie, Grand Est…)
sont fusionnées avec `osmium merge` (paquet `osmium-tool`).

Arguments de `prepare_region.sh` : identifiant, nom affiché, chemin(s) Geofabrik séparés par des virgules (voir https://download.geofabrik.de), puis les
numéros de départements pour la Base Adresse Nationale (facultatif).
Le script télécharge l'extrait OSM, génère `map.pmtiles` (Planetiler), le graphe GraphHopper
(`tools/graph-builder`, **même version et même configuration que l'appli**) et `search.db`, puis assemble
`tools/work/<id>.zip`.

Pour un premier essai, prenez une petite région (par exemple `europe/france/corse`) : quelques minutes de calcul.
Une grande région comme l'Île-de-France demande environ 8 Go de RAM.

### Installer la région sur le téléphone

- **Sans serveur** (choix actuel) : copiez le `.zip` sur le téléphone, puis dans *Cartes hors ligne*
  touchez la région dans la liste (ou *Importer un paquet .zip*) et choisissez le fichier.
- **Avec téléchargement et mises à jour** : publiez les `.zip` et un `regions.json` (modèle :
  `tools/regions.example.json`) sur n'importe quel hébergement web statique gratuit, puis indiquez
  l'adresse du dossier dans *Réglages › Serveur de cartes (facultatif)*. Quand la `date` d'une région augmente
  dans le catalogue, l'appli propose la mise à jour.

## Voix

*Réglages › Guidage vocal* : téléchargez une voix (environ 30 à 75 Mo, une seule fois, depuis les
publications sherpa-onnx sur GitHub), écoutez-la, puis sélectionnez-la. Sans voix téléchargée, ou en cas
d'erreur, l'appli utilise la synthèse vocale d'Android.

## Organisation du code

```
app/src/main/java/fr/navgps/app/
  core/Geo.kt                    géodésie, projection sur polyligne
  routing/OfflineRouter.kt       GraphHopper hors ligne (un graphe par région)
  navigation/NavigationEngine.kt calage, écart, recalcul, annonces
  navigation/InstructionPhrases  consignes vocales en français naturel
  search/SearchRepository.kt     recherche FTS + POI à proximité
  voice/                         Piper (sherpa-onnx), catalogue, téléchargement des voix
  data/                          régions (catalogue, téléchargement avec reprise, import), réglages
  map/                           style MapLibre, contrôleur de carte, icônes de véhicule
  ui/                            écrans Compose (lancement, carte, navigation, réglages, régions)
tools/
  prepare_region.sh              chaîne complète de préparation d'une région
  graph-builder/                 construction du graphe GraphHopper (Java)
  build_search_index.py          index d'adresses et de POI
  style/make_style.py            génère le style de carte « nuit »
  icons/make_cars.py             génère les icônes de véhicule
```

## Limites du prototype

- Un itinéraire doit rester dans une seule région installée (pas encore de routage entre régions).
- L'écran reste allumé pendant la navigation, mais il n'y a pas encore de service de premier plan pour guider écran éteint.
- Pas de trafic en temps réel (par principe : hors ligne).

## Licences des données

© contributeurs OpenStreetMap (ODbL) · Base Adresse Nationale (Licence Ouverte 2.0) ·
voix Piper (licences respectives des jeux de données, voir les fiches des modèles).
