# Google Play & Android Auto Release Checklist (`ch.pedretti.roadbooker`)

**Google Play Developer Account ID:** `<YOUR_PLAY_DEVELOPER_ACCOUNT_ID>`

## 1. Status (2026-12-27)
- [x] Gradle multi-module project (`:core` pure Kotlin + `:app` Phone/Tablet Compose + Android Auto `CarAppService`).
- [x] Docker build script (`./android/build.sh test|debug|release|play`, API 36).
- [x] Android Auto `NavigationTemplate` surface dashboard (`automotive_app_desc.xml`, `NAVIGATION` category, icon-only `MapActionStrip`, `NavigationManager` HUD sync, voice `ACTION_NAVIGATE`).
- [x] Adaptive launcher icon, `icon-512.png`, `feature-graphic-1024x500.png`, 5-language UI (`en`, `it`, `de`, `fr`, `es`).
- [x] Updated privacy policy & landing page LIVE on GitHub Pages (`https://stepedro83.github.io/roadbooker/` and `/privacy-policy.html`, HTTP 200 OK).
- [x] Play Store developer website & all 5 localized listings (`en-US`, `it-IT`, `de-DE`, `fr-FR`, `es-ES`) pushed via Play Developer API (`edit=15771968872096195114`).
- [x] Real Android Auto cockpit photo cropped (`1920×1080`) in `docs/images/android-auto-real.jpg` and `android/play-store/screenshots/android-auto-cockpit-1920x1080.jpg`.
- [x] **`v12 (0.2.1)`** live on Google Play **Internal Testing** (`https://play.google.com/apps/internaltest/4701056163483976517`).
- [ ] **Next — Closed Testing (12 testers × 14 days) & Android Auto QA:** follow [`PUBLIC_TEST_BUREAUCRACY.md`](PUBLIC_TEST_BUREAUCRACY.md) (upload 2+ direct phone screenshots, App Content forms, 30–60 s `FOREGROUND_SERVICE_LOCATION` video, Google Group + promote to `alpha`).

## 2. Generate Release Upload Keystore (Run Once, Keep Outside Git)
```sh
keytool -genkeypair -v \
  -keystore ~/roadbooker-upload.jks \
  -alias roadbooker \
  -keyalg RSA -keysize 2048 -validity 10000
```
Back up `roadbooker-upload.jks` and its password in your password manager (never commit `.jks` files).

## 3. Build Signed `.aab` for Play Internal Testing
```sh
export ROADBOOKER_KEYSTORE_PATH=/workspace/../roadbooker-upload.jks # or copy into tmp mounted path
export ROADBOOKER_KEYSTORE_PASS='...'
export ROADBOOKER_KEY_ALIAS=roadbooker
export ROADBOOKER_KEY_PASS='...'
./android/build.sh release
```
Outputs:
- `android/app/build/outputs/bundle/release/app-release.aab` (upload to Play Internal Testing)
- `android/app/build/outputs/apk/release/app-release.apk` (direct `adb install`)

## 4. Test on Android Auto Before Uploading
1. Enable Android Auto **Developer Mode** on phone (`Settings → Android Auto → tap Version 10×`).
2. Enable **Unknown sources** inside Android Auto Developer Settings for debug sideload testing.
3. Optional desktop testing: launch Google's **Desktop Head Unit (DHU)** via `adb forward tcp:5277 tcp:5277`.
4. Test `▲/▼` tulip scroll, `-0,01 / +0,01 / SNAP / RST` buttons, `Map` toggle, and Bluetooth handlebar buttons.

## 5. Play Console Setup (Once Account `<YOUR_PLAY_DEVELOPER_ACCOUNT_ID>` Is Active)
1. **Create App:** Name `Roadbooker FIM`, Package `ch.pedretti.roadbooker`, App, Free.
2. **Store Assets:** 512×512 PNG icon, 1024×500 feature graphic, 2+ phone screenshots, 1+ Android Auto DHU screenshot.
3. **Privacy Policy:** Host `privacy-policy.md` (e.g., GitHub Pages) and paste its public HTTPS URL.
4. **Data Safety Form:**
   - Location (Precise & Approximate): Collected = Yes (only GPX track sent to Overpass for OSM enrichment when user imports; live GPS stays on-device), Shared = No, Ephemeral = Yes.
   - Foreground service justification: `location` (active turn-by-turn rally navigation / tripmeter while riding with screen locked or on Android Auto).
5. **Internal Testing Track:** Upload `app-release.aab`, add your own Gmail as tester, install via Play Store link — Android Auto will immediately recognize the app as Play-installed without needing "Unknown sources".
