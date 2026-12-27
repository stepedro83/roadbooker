# Roadbooker FIM — Privacy Policy

**Last updated:** 2026-12-27
**Developer:** Stefano Pedretti (`ch.pedretti.roadbooker`)

## 1. Location Data (GPS / GNSS)
- Roadbooker uses precise device location (`ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION`) and compass sensors solely to display your heading (`CAP`), compute tripmeter distance (`ODO` / Partial), validate rally waypoints, sync turn-by-turn cues to Android Auto HUD/clusters, and alert on speed zones (`DZ`/`FZ`).
- All GPS tracks, imported GPX files, and tripmeter calculations are processed **locally on your device**. Location history is **never** transmitted to the developer or any third-party analytics or advertising service.

## 2. Optional User-Triggered Public Services
Roadbooker has **no developer backend server**. Network requests occur only to public third-party services when you trigger the corresponding feature:
- **OpenStreetMap Overpass API** (`https://overpass-api.de/api/interpreter`): sends sampled coordinates of an imported or routed GPX track to fetch road types, intersections, speed limits, and landmarks. Results are cached permanently on your device for offline riding.
- **OpenStreetMap Nominatim** (`https://nominatim.openstreetmap.org`): sends your typed search query (or shared text destination) when you use **Auto-Route** or share an address without coordinates.
- **Valhalla & OSRM Routing** (`https://valhalla1.openstreetmap.de`, `https://routing.openstreetmap.de`, `https://router.project-osrm.org`): sends origin/destination coordinates (and optional intermediate waypoints) only when you ask the app to compute a route. Selecting **Direct CAP** performs offline straight-line routing with no network call.
- **Public Map Tiles** (OpenTopoMap, OpenStreetMap, Esri World Imagery): fetched and cached locally when you open the interactive map view.
- **Short Map Link Resolution** (`maps.app.goo.gl`, `goo.gl/maps`, `g.co`): followed only when you explicitly share or open a shortened Google Maps link with Roadbooker to extract destination coordinates.

## 3. Data Storage & Deletion
- Imported GPX files, compiled roadbooks, cached map tiles, recent destinations, preferences (including last routing profile), and OSM caches are stored strictly inside the app's private storage.
- Clearing app storage or uninstalling the app permanently removes all data.

## 4. Contact
- For questions regarding this privacy policy, email **stefano.pedretti@gmail.com** or open an issue at https://github.com/stepedro83/roadbooker/issues.
