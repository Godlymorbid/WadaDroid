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

> **Beta (0.8.0).** Found a problem? Please [open an issue](https://github.com/Godlymorbid/WadaDroid/issues).

<img src="docs/chat.png" width="260" alt="A chat in WadaDroid"> <img src="docs/store.png" width="260" alt="A tool in the Store"> <img src="docs/widgets.png" width="260" alt="The widgets on a home screen"> <img src="docs/wallpaper.png" width="260" alt="The radar live wallpaper">

## What you get

- **Chats made for Android**: the speech bubble at the top opens all your chats, channels and contacts. They open at once, show
  whether a message was sent and delivered, and work without the rest of the app running
- Contacts, channels, map and settings, as on a wadamesh device
- The Store: Lua tools such as Packet Log, Link Meter, Mesh Links and Waypoints
- Bluetooth, USB (OTG cable) and Wi-Fi links to the radio, in one app
- **Made to work offline**: messages, contacts and every piece of map you have looked at stay on the phone, and the
  app knows a Wi-Fi without internet from one with it
- **Offline map files** (`.mbtiles`, `.pmtiles` or a `.zip` of tiles, with pictures inside, not vectors):
  **⋯ > Offline maps**
- **Eleven home-screen widgets** that work without internet. Add them from **⋯ > Add a widget**, or touch and hold the
  home screen: mesh radar, mesh map, heard last, signal, follow a node, mesh messages, one chat, weather, radio status,
  radio battery and mesh traffic
  - **Radar**: north is up, your radio is in the middle, and near nodes are spread out. A filled dot was heard in the
    last 12 hours, a ring is older (up to a week). Nodes without a position are only counted, and a node far beyond
    the others is drawn on the outer ring. If your radio has no position, it looks from where your phone last was
  - **Map**: gets the few map pieces it needs while the app is open and there is internet, and keeps them. An offline map
    file works too
  - **A tap opens more of the same**: the radar opens a large live radar, one chat opens that chat, the map opens the map, and
    so on
  - **Each widget has its own settings**: color, background, which nodes or messages it shows, how far it reaches,
    lines between nodes, and more. Touch and hold the widget, or use **⋯ > Add a widget > Change a widget**
  - **Weather**: from weather posts heard on a mesh channel, from an internet forecast, or both
- **Radar live wallpaper**: **⋯ > Radar wallpaper**. Choose its color (also your phone's own, or any other), background,
  brightness, size and position, and how it moves. It can show the nodes' names, by default only while the phone is
  unlocked. It moves only while you can see it, and stands still while your phone's battery saver is on, unless you
  choose **Move anyway**
  - **Activity** shows real traffic: it stands still until your radio hears a packet, and then a line follows the packet from
    node to node to your radio. Packets name their repeaters only by the first byte or so of their keys, so a repeater that
    is not known, has no position or looks the same as another one leaves a gap, and now and then it can be the wrong one.
    **Lines fade after** keeps the lines for 3 seconds up to a day
  - **Sweep**, **Pulse** and **Blips** are only for show
- **Message notifications**: turn them on with **⋯ > Message notifications**. They come while the app is closed, over Bluetooth or
  USB. Direct messages make a sound, and channels and rooms are quiet; change either in Android's settings for WadaDroid. Tap
  one to open its chat, or answer it right there with **Reply**
- **Runs in the background**: the app keeps the Bluetooth or USB link when you leave it, without internet or Wi-Fi, connects
  again when the radio is back in range, and keeps messages until you open the app. Android shows a quiet notification for
  this, with a Stop button. Turn it off with **⋯ > Stay connected**: then it lets go of a Bluetooth radio half a minute
  after you leave it, so that other apps can use it

## Install

1. On your phone, download [WadaDroid.apk](https://github.com/Godlymorbid/WadaDroid/releases/latest/download/WadaDroid.apk) and open it. Android asks you to
   allow installs from your browser or file manager.
2. Open WadaDroid, tap **Connect** and choose Bluetooth, USB cable or Wi-Fi.

Needs Android 8.0 or newer with an up-to-date Android System WebView or Chrome.

**The radio** needs MeshCore *companion* firmware for the link you want: Bluetooth, USB or Wi-Fi.
Repeater and room server firmware, and Meshtastic, will not connect. Close the MeshCore app first if
it is using the radio.

## Limits

- **RF Monitor, Airtime and Wardrive** are not available: they need direct access to the radio chip.
- **Over Wi-Fi there are no message notifications** once the app is closed, and the Android chats can only be read: write in
  the Chats tab of the map and tools instead.
- Messages you write in the Android chats, or as a reply to a notification, do not show in that Chats tab. The other way round
  they do. To post in a room, log in to it there first.
- With standard MeshCore firmware, waiting messages go to whichever app syncs first.
- Widgets show what the radio last heard while it was connected, with the time. **Over Wi-Fi they are updated only while
  the app is open**: it lets go of the radio about 15 seconds after you leave it.
- Staying connected uses some battery in the phone and keeps other apps from using the radio. Press Stop in the
  notification first if you want to use the MeshCore app.
- After a restart of the phone, a Bluetooth radio is found again by itself if it is paired. One that needs no PIN may have
  to be picked again.
- If Android stops the app, the status widget can say "Connected" for up to an hour or so. Go by the time next to it.
- Weather posts are recognized by a temperature with its unit (34°F, 1.5 °C) plus wind, humidity or similar. Not
  every station's format will be understood.
- Some phones stop apps in the background. If the widgets fall behind, open WadaDroid, or allow it to run in the
  background in the phone's battery settings.
- Tools that fetch from other websites work only if that site allows it (CORS).
- Chats are stored on the phone and are not in Android's backups. Use **⋯ > Back up this app**.

## Privacy

WadaDroid has no analytics and no servers of its own. The Store and map tiles come from
`app.wadamesh.com`, which sees your IP address, the map areas you open and, if you add the map widget, the area
around your nodes, or around where your phone last was if your radio has no position. Your location is used only after you allow it. It is sent to the radio only if you turn on sharing in the app's settings.
Tools you install from the Store may contact other services.

Map pieces, heights and Store files are kept on the phone (up to 200 MB, the oldest go first); clear them under
**⋯ > Offline maps**. Map files you add are never sent anywhere.

For the widgets the app keeps a copy of the last messages, the nodes, the last day's packet routes and the status of each radio you connect, in its
own storage on the phone. Messages that arrive while the app is not in sight wait there too.
If you allowed WadaDroid to use your location (for the map, the weather, or the Bluetooth search on Android 11 and
older), the radar, map and followed node may use the place where the app was last open. That
position is kept on the phone and not sent, but the map widget gets the map pieces around it.
Channel keys, PINs and passwords are not kept. Anyone who sees your home screen can read the messages and chat widgets;
their setup (tap the time in the widget) can hide what the messages say. **⋯ > Add a widget > Clear their messages** empties this copy.

The Android chats are kept in the app's own storage on the phone, apart from those of the Chats tab: delete a chat or a message in
each of them. Deleting it in the Android chats also takes it out of the widgets. Messages the app has not shown yet are kept: they go when you next open
the app with that radio.

The weather widget uses the internet only if you turn on the forecast and choose a place. It then sends that place,
rounded to about 1 km, to open-meteo.com, which also sees your IP address. A place search sends what you typed to the
same service. Your phone's location is asked for only when you tap "Where this phone is".

## How it works

The chats, notifications, widgets and their pages are Android's own. Everything else is, for now, a WebView showing wadamesh's own
web build, bundled in `app/src/main/assets/web` with only the name and logo changed and the demo mesh left out (see [License and sources](#license-and-sources)). Android's WebView has no Web Bluetooth or Web Serial, so
`android-bridge.js` provides the parts wadamesh uses, backed by Java:

| File | Does |
|---|---|
| `LocalSite.java` | Serves the bundled page at `http://localhost`, passes Store and tile requests on and keeps the answers (`Saved.java`) |
| `Maps.java` and its readers | Map files the user added |
| `Net.java`, `WifiRoute.java` | Whether there is internet; the way to a radio on a Wi-Fi without it |
| `MeshStore.java`, `MeshData.java` | Read along with the radio link, for the widgets |
| `Radio.java`, `Relay.java`, `Mail.java`, `RadioService.java` | The one link to the radio: who may send when, messages that wait for wadamesh, staying connected |
| `Screen.java`, `ChatsScreen.java`, `ChatScreen.java`, `PageScreen.java` | The screens that need no WebView |
| `Chats.java`, `OldChats.java` | Their messages; those that wadamesh saved earlier |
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
node test/radio.mjs path/to/adb
node test/lost.mjs path/to/adb
node test/background.mjs path/to/adb
node test/alerts.mjs path/to/adb
node test/chats.mjs path/to/adb
node test/taps.mjs path/to/adb
node test/settings.mjs path/to/adb
node test/looks.mjs path/to/adb [screenshot folder]
node test/wallpaper.mjs path/to/adb
node test/activity.mjs path/to/adb
node test/name.mjs path/to/adb
```

`radio`, `lost`, `background`, `alerts`, `chats`, `taps`, `settings`, `looks`, `wallpaper` and `activity` bring their own radio (`test/softradio.mjs`) and need no mock node. Several tests empty the emulator's home screen.

`gradle testDebugUnitTest` runs the rest, without a phone.

Restart the mock node before `tour.mjs`, `save.mjs` and `widgets.mjs`: it hands out its waiting messages once. `links.mjs` covers the page's Bluetooth and USB code with a stand-in for the Java side.

## License and sources

GPL-3.0-or-later, see [LICENSE](LICENSE).

- **wadamesh** (GPL-3.0-or-later, © its contributors). `app.js`, `app.css`, `icons/`, the logo and
  `nt/wadamesh.js` / `nt/wadamesh.wasm` are the build served at https://app.wadamesh.com on
  2026-12-31 (page build `2711c8949890`). Source: https://github.com/ALLFATHER-BV/wadamesh, folder
  `web/`; its main branch was at `4f1e4f950e9eb258020d9e3113594d52279e58b4` that day. In
  `index.html`, web fonts and analytics were removed, a few labels changed and the bridge added.
  On 2027-01-01 the name and logo shown by `app.js`, `nt/wadamesh.wasm`, `wadamesh-mark.svg`, `mark-still.svg` and the manifest were
  changed to WadaDroid's: `node tools/rename.mjs` makes that change to the first three in a fresh copy and takes the demo mesh out of `app.js`, and `Names.java` makes it in downloaded languages.
  wadamesh's third-party notices are in [NOTICE-wadamesh](NOTICE-wadamesh).
- **usb-serial-for-android** (MIT, © Google Inc. and mike wakerly)
- **Weather data by [Open-Meteo.com](https://open-meteo.com/)**, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/),
  values rounded. Its free service is for non-commercial use.
- Place names from [GeoNames](https://www.geonames.org), [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)
- Maps © [OpenStreetMap](https://www.openstreetmap.org/copyright) contributors; topographic maps © OpenTopoMap (CC BY-SA)
