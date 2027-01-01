<img src="docs/logo.svg" width="96" alt="WadaDroid logo">

# WadaDroid

Use [wadamesh](https://github.com/ALLFATHER-BV/wadamesh)'s touch interface and tools on an Android
phone, with almost any [MeshCore](https://github.com/meshcore-dev/MeshCore) companion radio. The
radio does not need a screen or wadamesh firmware.

## [Download WadaDroid.apk](https://github.com/Godlymorbid/WadaDroid/releases/latest/download/WadaDroid.apk)

Open this page on your phone and tap the link above. Android 8.0 or newer.

**Want updates?** With [Obtainium](https://github.com/ImranR98/Obtainium) installed,
[add WadaDroid to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/Godlymorbid/WadaDroid),
or paste `https://github.com/Godlymorbid/WadaDroid` into its **Add App** screen.

**Unofficial.** WadaDroid is a community app. It is not made or endorsed by the wadamesh or
MeshCore projects.

> **Early version (0.2.0).** Wi-Fi was tested end to end against wadamesh's mock node in an
> emulator. The native Bluetooth and USB code has **not been tried on a real radio yet**.
> Please report what works and what doesn't.

<img src="docs/chat.png" width="260" alt="A chat in WadaDroid"> <img src="docs/store.png" width="260" alt="Network tools in the Store"> <img src="docs/widgets.png" width="260" alt="The widgets on a home screen">

## What you get

- Chats, contacts, channels, map and settings, as on a wadamesh device
- The wadamesh Store: Lua tools such as Packet Log, Link Meter, Mesh Links and Waypoints
- Bluetooth, USB (OTG cable) and Wi-Fi links to the radio, in one app
- **Made to work offline**: messages, contacts and every piece of map you have looked at stay on the phone, and the
  app knows a Wi-Fi without internet from one with it
- **Offline map files** (`.mbtiles`, `.pmtiles` or a `.zip` of tiles, with pictures inside, not vectors):
  **⋯ > Offline maps**
- **Home-screen widgets** that work without internet: mesh radar, weather, recent messages and radio status.
  Add them from **⋯ > Add a widget**, or touch and hold the home screen
  - **Radar**: north is up, your radio is in the middle, and near nodes are spread out. A filled dot was heard in the
    last 12 hours, a ring is older (up to a week). Nodes without a position are only counted, and a node far beyond
    the others is drawn on the outer ring
  - **Weather**: from weather posts heard on a mesh channel, from an internet forecast, or both

## Install

1. On your phone, download [WadaDroid.apk](https://github.com/Godlymorbid/WadaDroid/releases/latest/download/WadaDroid.apk) and open it. Android asks you to
   allow installs from your browser or file manager.
2. Open WadaDroid. It starts on a demo mesh, so you can look around without a radio.
3. Tap **Connect** and choose Bluetooth, USB cable or Wi-Fi.

Needs Android 8.0 or newer with an up-to-date Android System WebView or Chrome.

**The radio** needs MeshCore *companion* firmware for the link you want: Bluetooth, USB or Wi-Fi.
Repeater and room server firmware, and Meshtastic, will not connect. Close the MeshCore app first if
it is using the radio.

## Limits

- **RF Monitor, Airtime and Wardrive** are not available: they need direct access to the radio chip.
- There are no notifications, and Android may stop the app some time after you leave it.
- With standard MeshCore firmware, waiting messages go to whichever app syncs first.
- Widgets show what the radio last heard while WadaDroid was running, with the time. They do not connect to the radio
  themselves. Over Wi-Fi, wadamesh lets go of the radio about 15 seconds after you leave the app.
- If Android stops the app, the status widget can say "Connected" for up to an hour or so. Go by the time next to it.
- The radar needs a position set in your radio. The battery is read once per connection.
- Weather posts are recognized by a temperature with its unit (34°F, 1.5 °C) plus wind, humidity or similar. Not
  every station's format will be understood.
- Some phones stop apps in the background. If the widgets fall behind, open WadaDroid, or allow it to run in the
  background in the phone's battery settings.
- Tools that fetch from other websites work only if that site allows it (CORS).
- Chats are stored on the phone and are not in Android's backups. Use **⋯ > Back up this app**.

## Privacy

WadaDroid has no analytics and no servers of its own. The Store and map tiles come from
`app.wadamesh.com`, which sees your IP address and the map areas you open. Your location is used
only after you allow it. It is sent to the radio only if you turn on sharing in wadamesh's settings.
Tools you install from the Store may contact other services.

Map pieces, heights and Store files are kept on the phone (up to 200 MB, the oldest go first); clear them under
**⋯ > Offline maps**. Map files you add are never sent anywhere.

For the widgets the app keeps a copy of the last messages, the nodes and the status of each radio you connect, in its
own storage on the phone.
Channel keys, PINs and passwords are not kept. Anyone who sees your home screen can read the messages widget; its setup
(tap the time in the widget) can hide what the messages say. Deleting a chat in wadamesh does not delete it from this copy:
use **⋯ > Add a widget > Clear their messages**.

The weather widget uses the internet only if you turn on the forecast and choose a place. It then sends that place,
rounded to about 1 km, to open-meteo.com, which also sees your IP address. A place search sends what you typed to the
same service. Your phone's location is asked for only when you tap "Where this phone is".

## How it works

The app is a WebView showing wadamesh's own web build, bundled unmodified in
`app/src/main/assets/web`. Android's WebView has no Web Bluetooth or Web Serial, so
`android-bridge.js` provides the parts wadamesh uses, backed by Java:

| File | Does |
|---|---|
| `LocalSite.java` | Serves the bundled page at `http://localhost`, passes Store and tile requests on and keeps the answers (`Saved.java`) |
| `Maps.java` and its readers | Map files the user added |
| `Net.java`, `WifiRoute.java` | Whether there is internet; the way to a radio on a Wi-Fi without it |
| `MeshStore.java`, `MeshData.java` | Read along with the radio link, for the widgets |
| `BleLink.java` | Bluetooth LE to the node (Nordic UART), with pairing |
| `UsbLink.java` | USB serial through [usb-serial-for-android](https://github.com/mik3y/usb-serial-for-android) |
| `Bridge.java`, `android-bridge.js` | Connect the two sides |

USB detail: boards with USB built in send nothing until DTR is on, and ESP32 boards behind a serial chip can reset when
it changes, so `UsbLink` chooses by the kind of port.

## Build

Needs a JDK (17 or newer), the Android SDK (platform 36) and Gradle 9.9 or newer:

```
gradle assembleDebug
```

For a signed release, put `storeFile`, `storePassword`, `keyAlias` and `keyPassword` in
`keystore.properties` (ignored by git) and run `gradle assembleRelease`.

Tests drive a debug build in an emulator against wadamesh's `web/mesh/test/mock_ws_node.py 18765`:

```
node test/tour.mjs path/to/adb
node test/store.mjs path/to/adb
node test/links.mjs path/to/adb
node test/save.mjs path/to/adb
node test/app.mjs path/to/adb
node test/touch.mjs path/to/adb
node test/offline.mjs path/to/adb
node test/widgets.mjs path/to/adb
```

`gradle testDebugUnitTest` runs the rest, without a phone.

Restart the mock node before `tour.mjs`, `save.mjs` and `widgets.mjs`: it hands out its waiting messages once. `links.mjs` covers the page's Bluetooth and USB code with a stand-in for the Java side.

## License and sources

GPL-3.0-or-later, see [LICENSE](LICENSE).

- **wadamesh** (GPL-3.0-or-later, © its contributors). `app.js`, `app.css`, `icons/`, the logo and
  `nt/wadamesh.js` / `nt/wadamesh.wasm` are the build served at https://app.wadamesh.com on
  2026-12-31 (page build `2711c8949890`). Source: https://github.com/ALLFATHER-BV/wadamesh, folder
  `web/`; its main branch was at `4f1e4f950e9eb258020d9e3113594d52279e58b4` that day. In
  `index.html`, web fonts and analytics were removed, a few labels changed and the bridge added.
  wadamesh's third-party notices are in [NOTICE-wadamesh](NOTICE-wadamesh).
- **usb-serial-for-android** (MIT, © Google Inc. and mike wakerly)
- **Weather data by [Open-Meteo.com](https://open-meteo.com/)**, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/),
  values rounded. Its free service is for non-commercial use.
- Place names from [GeoNames](https://www.geonames.org), [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)
- Maps © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors; topographic maps © OpenTopoMap (CC BY-SA)
