# temi integration: where it stands, and Monday's plan

Written Dec 4, 2026, for the first test on the real temi on **Monday Dec 7** (also the final-demo
day, G5). Read this first; the full setup guide is [temi-integration.md](temi-integration.md),
the design is [ADR 0013](decisions/0013-temi-kiosk.md).

## 0 · Before anything else

- **The code is only on Johnny's laptop.** Branch `feat/temi-kiosk` (from `main` at `ae7d0c3`),
  **not committed or pushed** yet. Anyone else continuing needs it committed and pushed first.
- Build both apps: `./gradlew :app:assembleTemiDebug :app:assemblePhoneDebug`
  - temi: `app/build/outputs/apk/temi/debug/app-temi-debug.apk` (`edu.wisc.maplens.temi`)
  - phone: `app/build/outputs/apk/phone/debug/app-phone-debug.apk` (`edu.wisc.maplens`)
  - The phone app now installs with `:app:installPhoneDebug` (not `installDebug`).
- Checks that pass on the laptop: `./gradlew ktlintCheck test assembleDebug` (205 app tests in
  each of 4 variants).
- Bring: temi + its dock, the Pixel 7a with the phone build, a laptop with adb and the repo, a
  USB cable, and someone to hold doors.

## 1 · What is built (all run on the Pixel with a simulated temi; none on real temi yet)

| Piece | Where | Status |
|---|---|---|
| `temi` build flavor with temi SDK 1.138.0 | `app/build.gradle.kts`, `app/src/temi/` | Builds; CI builds both |
| Kiosk on temi's screen: search / tap a room → Follow me → doors → arrival → back to dock | `temi/KioskActivity.kt`, `robot/KioskFlow.kt` | Full visit works in simulator |
| temi through its SDK (goTo, stop, turn, speak, detection, map read, home base, joystick, mapping) | `temi/TemiSdkLink.kt` | **Untested on temi** |
| Automatic line-up of temi's map with the poster map | `robot/AutoAlign.kt`, `robot/OccupancyGrid.kt` | Tests: ≤0.5 m at junctions on synthetic maps |
| Staff setup (long-press logo): floor, dock, line-up, check points, phone driving, doors, pace | `temi/KioskSetupActivity.kt` | Works in simulator |
| Phone pairing by QR (`maplens://temi?…`), Wi-Fi Direct fallback | `PairScanActivity.kt`, `robot/TemiPairing.kt`, `temi/KioskNetwork.kt` | Link path works; **camera scan and Wi-Fi Direct untested** |
| Phone follows temi: temi + route on the map, live card, "Ask temi to take me" | `IndoorNavActivity.kt` (temi card), `robot/KioskProtocol.kt`, `robot/KioskNet.kt` | Works with simulator |
| Developer → temi map creation: joystick, live map, new / keep / save map, dock, map editor | `TemiMappingActivity.kt`, `temi/KioskMapping.kt`, `temi/KioskDev.kt` | Works with simulator (see §5 note) |

How the pieces talk: the kiosk on temi is in charge and runs the escort itself. Phones connect
to it over TCP port 8765, one JSON object per line ([protocol](temi-integration.md#kiosk--phone-protocol)).

## 2 · Monday, in order (stop at the first step that fails and see §3)

| # | Do | Pass when |
|---|---|---|
| 1 | temi on Wi-Fi, developer ADB on. `adb connect <temi-ip>:5555`, `adb install -r app-temi-debug.apk` | Installs |
| 2 | Open **MapLens** on temi | Chip says **temi ready** (not "Simulator"); temi's top bar hides |
| 3 | Accept temi's prompts: kiosk app, **map access**, **nearby devices / location** | No prompt left |
| 4 | Long-press the MapLens logo → setup → **5 · Let a phone drive temi** | "On for 30 more min" and a QR code |
| 5 | Phone: Home → 5 taps on the logo (developer mode) → Developer → **temi map creation** → **Scan temi** | "Connected: temi, 3rd floor" |
| 6 | Hold the stick forward a moment | temi rolls; its arrow moves on the phone |
| 7 | temi on its dock → **New map** → drive the EH 3rd floor from the elevators east past 3418 to 3446 (and back). Slowly, a full spin at each junction, hold stair-hall doors | The phone's map grows; corridors look straight |
| 8 | Drive back onto the dock → **Save map** (name "EH floor 3") | Notice "Map saved and locked." |
| 9 | temi setup: **3** floor → **1 · Dock** tap the elevator dock on the map → **2 · Line up temi's map** | "Good fit" ≥ 70 %; teal dots on the poster's corridors |
| 10 | Optional **3 · Check**: drive temi to the 3418 corner, tap where it is; again at the 3446 end | "Check points agree within" < ~1 m |
| 11 | **4 · Doors**: tap any corridor door on the route | Listed |
| 12 | Done → kiosk: tap **3446** → **Follow me**, walk behind | temi leads, waits when you stop, stops within ~1 m of 3446, then docks itself |
| 13 | Phone (normal app): robot button → scan the kiosk's QR → on 3446's sheet **Ask temi to take me** | temi starts guiding; the phone shows temi and the route |
| 14 | Stand 1 m and 2 m in front of temi while it waits | It goes on at ≤ 2 m (checks Detection units) |

Record for the report: line-up inliers %, px/m and rotation; check-point error; stop distance
from the 3446 door; how often it waited; any aborts.

## 3 · If something fails

| Symptom | Likely cause | Where / what to try |
|---|---|---|
| Chip stays "Simulator" on temi | SDK not ready in 3 s, or app not registered as a skill | `TemiSdkLink.ready`; raise `SDK_WAIT_MS` in `KioskActivity`; check `metadata_skill` in `app/src/temi/AndroidManifest.xml` |
| "MapLens can't read temi's map" | Map permission not granted | temi Settings → apps/permissions; `Permission.MAP` request in `TemiSdkLink.onRobotReady` |
| Line-up "too few corridors" | Map too small or row order/values unexpected | Log `grid.width/height/resolution` and a few `cells` in `TemiSdkLink.readMap`; values must be -1 / 0…100 (`OccupancyGrid.FREE_MAX`, `WALL_MIN`) |
| Line-up "weak fit" | Dock tap off, poster scale off, or map noisy | Re-tap the dock; widen `scaleSpread` (0.25) in `AutoAlign.fit`; add 2+ check points (they replace the fit) |
| Phone map drawn mirrored vs temi's arrow | Grid row order | After a good line-up `gridRowsUp` is saved; else flip the default in `TemiSetup` |
| temi doesn't move on Follow me | Not lined up, or `goToPosition` refused | Kiosk toast "isn't lined up"; logcat `goToStatus` descriptions |
| temi stops far from the room | Alignment error | Add check points near the route |
| temi never continues after waiting | Detection never fires or units differ | `TemiGuide.DETECT_METERS` (3) and `EscortParams.meetMeters` (2) |
| Joystick does nothing | Phone driving not allowed, or temi is guiding | Red notice on the phone says which; setup step 5 |
| `New map` / `Save map` → "couldn't do that (code)" | 403 permission / 429 too fast / 0 unsupported | `KioskMapping.code`; temi launcher version |
| Phone can't connect | Not on the same network and Wi-Fi Direct failed | Put both on the phone's hotspot; the QR then carries temi's hotspot IP |
| temi says nothing | Offline TTS missing | Android TTS voice on temi; falls back to temi's (cloud) voice |

Logs: `adb logcat -s AndroidRuntime:E` for crashes; temi's goTo statuses reach the kiosk as
`RobotEvent.GoToStatus` (`location: description`).

## 4 · Known gaps (decide Monday what to do before the demo)

1. **Door marks snap to the nearest junction** (`TemiGuide.makeController` uses door *nodes*),
   so a stair-hall door mid-corridor makes temi stop early. Fix: store tapped points, project
   onto the route.
2. **Self-closing doors:** the visitor holding the door can't press "The door is open". Fix:
   after asking, let temi retry `goTo` every few seconds so it goes as soon as the doorway is
   clear (`EscortController` DOOR state); keep the button as a shortcut.
3. **Phone steps don't pace temi:** the kiosk uses `Carry.POCKET` (camera waits). A paired,
   tracking phone could send its position for `Carry.HAND`.
4. **Simulator return-home** drives a straight line (the real temi plans its own path).
5. **Other floors:** each floor needs its own temi, map and line-up; handing the visitor to
   the next floor's temi at the elevator isn't built.
6. With both apps on **one** phone, Android freezes the kiosk in the background, so joystick
   tests need two devices (or the laptop: `adb forward tcp:8765 tcp:8765` and send JSON lines).

## 5 · Test without temi (desk)

- Install the temi build on any phone: `./gradlew :app:installTemiDebug`. It falls back to a
  simulated temi and a pretend visitor; the map-creation "map" grows from the poster around
  wherever you drive.
- Pair the phone build to it on the same device with
  `adb shell am start -a android.intent.action.VIEW -d "maplens://temi?v=1&host=127.0.0.1&port=8765&building=engineering-hall&floor=3&name=temi" edu.wisc.maplens`
  (escape `&` as `\&` in a shell).
- Setup → "Try on a made-up temi map" runs the line-up end to end.

## 6 · Facts we rely on

- temi can't take a floor plan as its map; it must map each floor itself (SDK: `getMapData`,
  `resetMap`, `continueMapping`, `finishMapping`, `loadMapWithBackupFile` only work with temi-made
  maps).
- EH footprint 160.3 × 85.4 m (OpenStreetMap way 56997838); floor-3 image outer walls
  1699 × 901 px → **10.6 px/m**; the step-length prior gives 11.3 px/m (7 % off).
- temi SDK pieces used: `goToPosition`, `goTo("home base")`, `stopMovement`, `turnBy`,
  `skidJoy`, `setDetectionModeOn`, `setCurrentGoToSpeed`, `getMapData` (MapInfo + MapImage +
  location layers), `resetMap`, `continueMapping`, `finishMapping`, `saveLocation`,
  `isMapLocked`, `startPage(MAP_EDITOR)`, `hideTopBar`, `requestToBeKioskApp`,
  `Permission.MAP`.
