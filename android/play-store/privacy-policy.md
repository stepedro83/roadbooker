# Roadbooker FIM — Privacy Policy

**Last updated:** 2026-12-25
**Developer:** Stefano Pedretti (`ch.pedretti.roadbooker`)

## 1. Location Data (GPS / GNSS)
- Roadbooker uses precise device location (`ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION`) and compass sensors solely to display your heading (CAP), compute tripmeter distance (ODO / Partial), validate rally waypoints, and alert on speed zones (`DZ`/`FZ`).
- All GPS tracks, imported GPX files, and tripmeter calculations are processed **locally on your device**. Location history is **never** transmitted to the developer or any third-party analytics service.

## 2. Optional OpenStreetMap (Overpass) Lookups
- When importing or enriching a GPX track with online connectivity, the app sends sampled coordinates of the imported GPX route to the public OpenStreetMap Overpass API (`https://overpass-api.de/api/interpreter`) to fetch road surface types, intersections, speed limits, and navigation landmarks (buildings, forests, water, gates, villages).
- Results are cached permanently on your device so riding requires no internet connection.

## 3. Data Storage & Deletion
- Imported GPX files, compiled roadbooks, and OSM caches are stored strictly inside the app's private storage.
- Clearing app storage or uninstalling the app permanently removes all data.

## 4. Contact
- For questions regarding this privacy policy, open an issue in the repository or contact the developer via Google Play Console listing details.
