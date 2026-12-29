# Google Play Public Testing & Production Bureaucracy Kit (`ch.pedretti.roadbooker`)

**Current state (2026-12-29):** **`v14 (0.2.3)`** is live on **Internal Testing** (`https://play.google.com/apps/internaltest/4701056163483976517`) and **submitted for Closed Testing (`alpha`) review** with Google Group **`roadbooker-fim-testers@googlegroups.com`** (`https://groups.google.com/g/roadbooker-fim-testers`).
This kit contains copy-paste-ready answers for every Google Play Console form required to move from **Internal Testing** → **Closed Testing (12 testers × 14 days)** → **Open Testing / Production**, including **Android Auto** QA review.

---

## 1. Privacy Policy & Developer Website (GitHub Pages — LIVE)

Both pages are published and verified **HTTP 200 OK**:
- **Developer Website:** `https://stepedro83.github.io/roadbooker/` (`docs/index.html`) — **already saved in Play Console** (`edit=15771968872096195114`)
- **Privacy Policy URL:** `https://stepedro83.github.io/roadbooker/privacy-policy.html` (`docs/privacy-policy.html`, synced byte-for-byte with `android/play-store/privacy-policy.html`) — paste this URL under **App Content → Privacy Policy** in Play Console Web UI.

---

## 2. Play Console → App Content (Contenuti dell'app)

| Form | Exact Answer |
| :--- | :--- |
| **Privacy Policy** | `https://stepedro83.github.io/roadbooker/privacy-policy.html` |
| **App Access** | **All functionality is available without special access** (no login, no account, no subscription). *Note for reviewers:* Tap **Route** to generate a roadbook from GPS (or enter coordinates e.g. `46.0040, 8.9510`), or import any `.gpx` file via **GPX**. |
| **Ads** | **No, my app does not contain ads.** (`AD_ID` permission is already stripped in `AndroidManifest.xml`.) |
| **Content Rating (IARC)** | Category: *Reference, News, or Educational* or *Utility / Navigation*. Answer **No** to violence, sexuality, language, controlled substances, gambling, user interaction, and digital purchases → **PEGI 3 / Everyone**. |
| **Target Audience** | **18 and over** (driving / motorcycle rally navigation app). |
| **News / COVID-19 / Financial / Health / Government** | **No** to all. |

### Data Safety Form
- Does your app collect or share any of the required user data types? **Yes** (location coordinates are sent transiently to public OSM/routing services only when the user invokes import/routing/map tiles).
- Is all user data encrypted in transit? **Yes** (HTTPS).
- Do you provide a way for users to request data deletion? **Yes** (all data is stored locally on device; clearing app storage or uninstalling permanently deletes it — no developer server holds user data).

| Data Type | Collected | Shared | Ephemeral | Required / Optional | Purpose |
| :--- | :---: | :---: | :---: | :--- | :--- |
| **Approximate location** | Yes | No | Yes | Optional (user can use offline GPX / Direct CAP) | App functionality |
| **Precise location** | Yes | No | Yes | Optional (required for live GNSS tripmeter & routing) | App functionality |
| *Personal info, Financial, Health, Messages, Photos, Audio, Analytics, Device IDs* | **No** | **No** | — | — | — |

### Foreground Service Declaration (`FOREGROUND_SERVICE_LOCATION`)
Play Console requires a short justification **and** a 30–60 s screen recording showing the notification while riding/navigating.

- **Verified demo video (public link, `Anyone with the link`, `48 s`, `1080×2340` on `v14 / 0.2.3`):**
  `https://drive.google.com/file/d/1cAJ7cFPzJAasxQoAY8Kl4fTKIQlaUtEo/view?usp=drivesdk`
- **Use case:** *Navigation / Turn-by-turn rally tripmeter*
- **Ready-to-paste justification:**
  > Roadbooker FIM is a live GPS rally navigation and ICO tripmeter app for motorcycles and Android Auto. While riding or driving with the screen locked or projected to an Android Auto head unit, `RallyLocationService` (`foregroundServiceType="location"`) maintains continuous GNSS updates to track heading (CAP), cumulative/partial odometer distance, waypoint validation, speed-zone alerts (DZ/FZ), and live turn-by-turn HUD updates via `NavigationManager`. A persistent notification ("Rally GNSS tracking active") is always displayed while active and stops immediately when the user turns off GPS mode.
- **30–60 s video script (record on phone, upload unlisted to YouTube or Drive link):**
  1. Open Roadbooker FIM → tap **Route** (or import a GPX) → tap **GPS** to start live navigation.
  2. Grant location + notification permission if prompted.
  3. Pull down the notification shade to clearly show the persistent **"Rally GNSS tracking active"** notification.
  4. Lock the screen / press Home (or show Android Auto active) for 5 seconds, unlock, return to the app, and show the live tripmeter / CAP updating.

---

## 3. Android Auto Form Factor Opt-In & Review

1. In Play Console, go to **Test and release → Setup → Advanced settings → Form factors** → add **Android Auto**.
2. Opt in and confirm the app conforms to Android for Cars App Quality guidelines:
   - [x] Uses `androidx.car.app:app:1.4.0` `NavigationTemplate` (`minCarApiLevel = 2`, `NAVIGATION` category).
   - [x] `MapActionStrip` is strictly icon-only (`ACTIONS_CONSTRAINTS_MAP`, verified by `CarTemplateValidationTest`).
   - [x] No `SIM` / demo-playback mode on Android Auto (forces live GNSS).
   - [x] Live HUD/cluster `NavigationManager.updateTrip(...)` turn-by-turn sync.
   - [x] Supports voice navigation (`CarContext.ACTION_NAVIGATE`) and `SearchTemplate` routing.
   - [x] No video playback, ads, or long text walls while driving.
3. **Ready-to-paste Android Auto Reviewer Notes:**
   > Roadbooker FIM (`ch.pedretti.roadbooker`) is a self-reliant FIM rally navigation app with no login required. On Android Auto it operates exclusively in live GPS mode:
   > 1. Launch the app from Android Auto (DHU or head unit).
   > 2. Tap **Menu → Route to Destination** (or use voice: "Navigate to Lugano with Roadbooker") to generate a route from the current GPS position via Valhalla/OSRM and enrich it with OSM junctions.
   > 3. Use top `ActionStrip` buttons (`▲`/`▼` tulip scroll, `Map` toggle, `Menu`) and icon-only bottom `MapActionStrip` (`-0,01`, `+0,01`, `SNAP`, `RST` tripmeter calibration).
   > 4. Optional steering-wheel `MediaSession` controls can be toggled under **Menu → Wheel Controls**.

---

## 4. Store Listing Copy & Assets (5 Languages — Pushed via Play API)

**All 5 localized store listings (`en-US`, `it-IT`, `de-DE`, `fr-FR`, `es-ES`), `contactEmail`, and `contactWebsite` are already committed via Play Developer API (`edit=15771968872096195114`).**

**Current Play Console asset status (`en-US`):**
- [x] `icon-512.png` (`512×512`) — **uploaded** (`1`)
- [x] `feature-graphic-1024x500.png` (`1024×500`) — **uploaded** (`1`)
- [x] **Phone screenshots (`phoneScreenshots`):** **4** direct UI screenshots uploaded for `en-US` and `it-IT` (`edit=10746433206943056743`, saved under `screenshots/phone-*.jpg`).
- [ ] **Android Auto screenshot:** real in-car cropped `1920×1080` photo saved at [`screenshots/android-auto-cockpit-1920x1080.jpg`](screenshots/android-auto-cockpit-1920x1080.jpg) (note: Google Play prefers direct UI screenshots for Play Store review, so adding a direct DHU capture alongside or in place of a dash photo is recommended).

| Locale | Short Description (≤ 80 chars) |
| :--- | :--- |
| **`en-US`** | `FIM rally tulip roadbook, ICO tripmeter & Android Auto cockpit from any GPX.` |
| **`it-IT`** | `Roadbook FIM a tulipani, tripmeter ICO e cockpit Android Auto da file GPX.` |
| **`de-DE`** | `FIM-Rallye-Roadbook, ICO-Tripmeter & Android Auto-Cockpit aus GPX-Tracks.` |
| **`fr-FR`** | `Roadbook rallye FIM, tripmeter ICO et cockpit Android Auto depuis un GPX.` |
| **`es-ES`** | `Roadbook rally FIM, tripmeter ICO y cockpit Android Auto desde tracks GPX.` |

### Full Descriptions (live on Play Console in all 5 locales)

- **`en-US`:** Turn any `.gpx` track, shared Google Maps link, or voice command into a live FIM cross-country rally roadbook, ICO tripmeter, and Android Auto cockpit — 100% on-device with no ads, no accounts, and no subscription. Features Landscape FIM Roadbook Tower, OpenTopoMap/OSM/Satellite maps, Overpass OSM junctions & 24 landmark types cached offline, Valhalla/OSRM Auto-Routing (Enduro, Scenic Moto, Fast Road, offline Direct CAP), `NavigationManager` HUD/cluster sync, steering-wheel media controls, and Bluetooth handlebar remote support.
- **`it-IT`:** Trasforma qualsiasi traccia `.gpx`, link condiviso da Google Maps o comando vocale in un roadbook rally FIM, tripmeter ICO e cockpit Android Auto — 100% sul dispositivo, senza pubblicità né abbonamenti. Include modalità Torre FIM orizzontale, mappe OpenTopoMap/OSM/Satellite offline, bivi e 24 tipi di riferimenti OSM, Auto-Routing Valhalla/OSRM (Enduro, Moto Panoramico, Strada Veloce, CAP Diretto offline), sync HUD/cruscotto via `NavigationManager`, comandi al volante e telecomandi Bluetooth da manubrio.
- **`de-DE`:** Verwandle jeden `.gpx`-Track, geteilten Google-Maps-Link oder Sprachbefehl in ein Live-FIM-Rallye-Roadbook, ICO-Tripmeter und Android-Auto-Cockpit — komplett auf dem Gerät, ohne Werbung oder Abo. Mit Querformat-Roadbook-Turm, OpenTopoMap/OSM/Satelliten-Karten, Offline-OSM-Abzweigungen & 24 Wegmarken, Valhalla/OSRM-Auto-Routing (Enduro, Landstraße, Schnellste Route, Direkt-CAP), HUD/Kombiinstrument-Sync, Lenkrad-Medientasten und Bluetooth-Lenkerfernbedienung.
- **`fr-FR`:** Transformez toute trace `.gpx`, lien Google Maps partagé ou commande vocale en roadbook rallye FIM, tripmeter ICO et cockpit Android Auto — 100 % sur l'appareil, sans pub ni abonnement. Tour FIM paysage, cartes OpenTopoMap/OSM/Satellite hors ligne, carrefours et 24 repères OSM, routage auto Valhalla/OSRM (Enduro, Moto Route, Rapide, CAP Direct hors ligne), synchro HUD/compteur, commandes au volant et télécommandes Bluetooth au guidon.
- **`es-ES`:** Convierte cualquier track `.gpx`, enlace compartido de Google Maps o comando de voz en un roadbook rally FIM, tripmeter ICO y cockpit Android Auto — 100 % en el dispositivo, sin anuncios ni suscripciones. Incluye Torre FIM horizontal, mapas OpenTopoMap/OSM/Satélite offline, cruces y 24 referencias OSM, auto-ruta Valhalla/OSRM (Enduro, Moto Escénico, Carretera Rápida, CAP Directo offline), sincronización HUD/cuadro, mandos al volante y controles Bluetooth de manillar.

---

## 5. Closed Testing (Personal Account: 12 Testers × 14 Days)

Google Play personal developer accounts created after Nov 2023 must run a **Closed Test (`alpha`)** with **≥ 12 opted-in testers continuously for 14 days** before applying for Production / Open Testing access.

1. **Google Group (created):** **`roadbooker-fim-testers@googlegroups.com`** — https://groups.google.com/g/roadbooker-fim-testers
2. In Play Console → **Test and release → Testing → Closed testing → Manage track (`alpha`)**:
   - Under **Testers**, select **Google Groups** and add `roadbooker-fim-testers@googlegroups.com`.
   - Release **`v14 (0.2.3)`** (`versionCode = 14`) submitted for review.
   - **Closed Testing opt-in URL:** `https://play.google.com/apps/testing/ch.pedretti.roadbooker`
   - **Play Store URL:** `https://play.google.com/store/apps/details?id=ch.pedretti.roadbooker`
3. **`README.md` & `docs/index.html`:** already updated with the 2-step self-serve Google Group + Play opt-in links.
4. **After 14 days**, apply for Production Access in Play Console. Key points to summarize honestly in the questionnaire:
   - How testers were recruited (enduro/rally riders via GitHub & email requests).
   - What feedback was collected (Android Auto `MapActionStrip` icon-only fix, windshield HUD `NavigationManager` sync, steering-wheel `MediaSession` controls, Google Maps Share import, 5-language UI).
   - How you verified readiness (`:core:test`, `:app:testDebugUnitTest`, `:app:lintVitalRelease`, 102 Python tests, real-device testing on phone + Android Auto head unit).
