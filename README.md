# Parcel Route

A simple parcel delivery app for Android phones. Add parcel addresses, see them as pins on a map, group packages by road name, and open the best route in Google Maps.

Built for delivery runs of about 150–200 parcels.

## What it does

- **Add a parcel** — type or paste the delivery address, and optionally attach a photo of the parcel so you can recognise it in the vehicle.
- **Map pins** — every address you add shows as a numbered pin on the map inside the app.
- **Live location** — tap "Show my blue dot" and allow location, and your position shows on the map while you work.
- **Tap a pin** — touching a pin shows the full address for that stop.
- **Grouped by road** — packages are categorised by road name (for example, all parcels on Smith Street sit together, in house-number order). `St` and `Street`, `Rd` and `Road` are treated as the same road.
- **Same address grouped** — two parcels for one house become one stop with both photos.
- **Best route** — stops are ordered nearest-first, and the route opens in Google Maps for driving directions.
- **Saved on the phone** — parcels are stored in the browser on your device, so they are still there when you reopen the app.

## How to use it

1. Open `index.html` in your phone browser (or host it, see below).
2. Add each parcel: enter the address, add a photo if you want, tap **Save parcel**.
3. Check the **Map** — your stops are pins. Tap **Show my blue dot** to see yourself.
4. Check the **Parcels** list — packages are grouped by road name.
5. Tap **Build route**, then **Open in Google Maps** and start delivering.
6. At each house, tap the pin or stop to see the parcel photo, then mark it **Delivered**.

## Run it yourself

No build step and no server code. It is one HTML file.

- **Quick test:** open `index.html` in any modern browser.
- **GitHub Pages:** in the repository, go to **Settings → Pages**, choose the `main` branch, and save. GitHub gives you a public link you can open on your phone and add to your home screen.
- **Local server:** run `python3 -m http.server` in this folder and open the address it prints.

> Note: live location (the blue dot) only works on a secure page (`https://`) or on `localhost`. GitHub Pages is `https://`, so it works there.

## How it works (simple version)

- One file: `index.html` (HTML, CSS and JavaScript together).
- Map: [Leaflet](https://leafletjs.com/) with OpenStreetMap tiles.
- Address → pin: the address is looked up with the free OpenStreetMap Nominatim service and the coordinates are saved with the parcel.
- Storage: parcels and photos are saved in the browser's local storage on the device. Nothing is uploaded to a server.
- Route order: nearest-neighbour — from your location (or the first stop), it always picks the closest remaining stop next.
- Driving directions: handed over to Google Maps with a directions link.

## Privacy

Parcel addresses and photos stay on your phone. The only outside calls are the map tiles and the address lookup needed to place a pin. Do not commit real customer addresses or parcel photos to this repository.

## Ideas for later

- Camera label scanning with OCR to read the address automatically.
- A native Android version (Kotlin, ML Kit, Room database).
- Android Auto / voice assistant support.

## Author

Rusiru Senarath — Bachelor of Applied Computing Technologies student, Whitecliffe College, Auckland.

## Android app (offline)

There is also a native Android version in the `android/` folder. It saves parcels in an on-phone database, so adding parcels, road grouping, map pins and route order work offline. See [ANDROID.md](ANDROID.md) for simple build and install instructions, including how to download the APK built automatically by GitHub Actions.

## Label scanning

Tap **Scan label** on the Add tab and photograph the parcel label. The app crops the label, reads the address on the phone (Tesseract OCR, NZ-address aware: it ignores tracking numbers and sender details), and fills the address in for you to check before saving. **Save + scan next** is for working through a pile of parcels quickly. The first scan needs internet once to load the reading engine; after that it is cached by the browser.
