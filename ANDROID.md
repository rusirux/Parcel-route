# Parcel Route — Android app (offline)

A real native Android version of Parcel Route, written in Kotlin. It sits
beside the web version (`index.html`) in this repository:

- `android/` — the Android app project
- `.github/workflows/build-apk.yml` — builds an installable APK for you on GitHub
- `index.html` — the original web version (unchanged)

## Get the app on your phone (easiest way)

You do not need Android Studio. GitHub builds the APK for you:

1. Push this repository to GitHub (with the `android/` folder and the
   `.github/` folder at the top level, next to `index.html`).
2. On GitHub, open the **Actions** tab. A run called **Build Android APK**
   starts automatically when `android/` changes. Wait for the green tick
   (a few minutes). You can also start it yourself: Actions →
   **Build Android APK** → **Run workflow**.
3. Open the finished run and download the **parcel-route-debug-apk**
   artifact at the bottom. It is a zip containing `app-debug.apk`.
4. Copy `app-debug.apk` to your phone and tap it to install. Android will
   ask you to allow installs from your browser/files app the first time —
   that is normal for an app installed outside the Play Store.
5. Open **Parcel Route**, add a parcel, and allow Location when you tap
   **Show my blue dot** on the Map tab.

This is a *debug* APK: perfect for your own phone, signed with the standard
debug key. It is not a Play Store release build.

## What it does

Same four tabs as the web version, same dark navy look:

- **Add** — type the address; it shows the road category live
  ("Connaught Street — 2 parcel(s) already on this road", with `St`/`Street`,
  `Rd`/`Road` etc. treated as the same road). Optional parcel photo from the
  camera. **Save parcel** or **Save + show pin on map**.
- **Parcels** — stops grouped by road name, in house-number order, with
  photo thumbnails. Tap a stop for its address/photo, **Delivered**, or
  **Delete**. Two parcels for the same address become one stop (×2).
- **Map** — numbered pins for your stops plus your live blue dot. Tap a pin
  to see its address and parcel count, then **Navigate** or **Delivered**.
  Stops whose address has not been found yet are listed under **No pin yet**
  with a retry button.
- **Route** — orders stops nearest-first from your blue dot (or the first
  stop), then opens the run in Google Maps. Big runs open in chunks of
  10 stops per link, because that is all a Google Maps link can carry.

## Offline behaviour

Everything is stored in a SQLite database on the phone, so adding parcels,
road grouping, the pin map, route ordering and delivered marking all work
with **no internet at all** — including in airplane mode.

Internet is used for only two things:

1. **Finding a new address once.** When you save a parcel, the phone looks
   the address up and saves its coordinates with the stop. After that the
   pin works offline forever. If you save parcels while offline, they sit
   under "No pin yet" until you tap **Retry pin lookup** with internet.
2. **Google Maps directions** when you tap Navigate / Open in Google Maps.

The in-app map is a pin plot (pins positioned relative to each other, no
street tiles), which is exactly why it works offline. Google Maps does the
street-by-street driving.

Not included yet: camera label scanning (OCR). Typing/pasting the address
is the input for now; OCR can be added later with ML Kit.

## Build it yourself (optional)

No Gradle wrapper is committed, so a local build needs Gradle installed:

- JDK 17
- Gradle 8.7
- Android SDK with platform 34

```bash
gradle -p android assembleDebug
# APK appears at android/app/build/outputs/apk/debug/app-debug.apk
```

Pinned versions: Android Gradle Plugin 8.5.2, Kotlin 2.0.20,
compile/target SDK 34, minimum SDK 26 (Android 8.0+). The app has **zero
third-party dependencies** — plain Kotlin and Android framework APIs only
(no AndroidX, no Compose) — so there is very little that can break.

## Privacy

Parcel addresses and photos stay on your phone in the app's private
storage. The only outside calls are the address lookup that places a pin
and the Google Maps handoff. Do not commit real customer addresses or
parcel photos to this repository.
