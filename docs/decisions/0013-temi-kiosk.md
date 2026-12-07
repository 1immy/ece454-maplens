# 0013 · temi as a kiosk: MapLens on temi, temi's map fitted to the poster

## Context

The temi escort so far (#87, #88) is led by the phone: the visitor's phone tracks them, decides
where temi goes, and talks to a small companion app on temi over TCP. That needs the visitor
to have MapLens, set up a hotspot and type temi's IP, which is too much for someone who walks
up to a robot by the elevators.

The plan for the final demo (the poster's "Future" panel): a temi waits docked by the elevators
on each floor; anyone can tap a room on temi's screen and follow it there, with or without the
app; someone with MapLens can follow along on their phone.

Two facts about temi shape this:
- **temi can't take a floor plan as its map.** Its SDK has no call to build a map from an image
  (`getMapData`, `loadMap`, local backups all work on maps temi made with its lidar). Each floor
  has to be driven once with temi's own mapping.
- **temi's map comes out as an occupancy grid** (`MapDataModel`: `MapInfo` width, height,
  resolution, origin; `MapImage.data` cells, -1 unknown, 0 free … 100 occupied; locations,
  including "home base", as layers), readable with the Map permission.

## Decision

- **MapLens runs on temi.** A `temi` product flavor of the app (`app/src/temi/`, id
  `edu.wisc.maplens.temi`) with temi's SDK, in that flavor only. Its launcher is a landscape
  kiosk (`KioskActivity`) that reuses the phone app's map view, places, search, room taps,
  routing and bundled Engineering Hall floors. The phone flavor is unchanged and carries no
  robot SDK; install it with `installPhoneDebug`. Only `temiDebug` is built for temi.
- **temi is in charge.** The kiosk runs the escort itself (`TemiGuide` with `Carry.POCKET`:
  temi walks a stretch, turns, waits until Detection Mode sees the visitor within 2 m) through
  `TemiSdkLink`, a `RobotLink` over the SDK. Doors, pace and return-to-dock follow
  `KioskFlow`: idle → chosen → guiding ⇄ door → arrived → returning.
- **temi's map is fitted to the poster automatically** (`AutoAlign`): temi's corridor middles
  (free cells ≥ 0.45 m from walls) are laid onto the poster's corridor centrelines, searching
  scale around a prior, rotation all the way round, both row orders of the grid, and shift. The
  shift is pinned by the dock: staff tap the dock on the poster, and temi's "home base" (or its
  pose while docked) is the same point. Hand anchors (≥ 2) still override the fit.
- **Scale prior from the real building.** OpenStreetMap gives Engineering Hall a 160.3 × 85.4 m
  footprint; the floor-3 image's outer walls span 1699 × 901 px, so 10.6 px/m both ways (shape
  ratio 1.89 vs 1.88). The search covers ±25 % around `stepLengthPx / 0.7` (11.3 px/m).
- **Phones pair by QR code.** The kiosk shows `maplens://temi?host=…&port=8765&building=…&floor=…`
  plus its own Wi-Fi Direct group's name and password when it could open one. The phone scans
  it (`PairScanActivity`, ZXing), tries temi's address, else joins temi's Wi-Fi Direct group and
  tries 192.168.49.1. The phone then mirrors temi: temi and its route on the map, what temi is
  doing, "Door is open" and "Stop", and "Ask temi to take me" on any room (`KioskProtocol`).
- **Dependencies.** `com.robotemi:sdk:1.138.0` (temi flavor) and `com.google.zxing:core:3.5.3`
  (both), in `libs.versions.toml`.

## Consequences

- Each floor's temi must be driven around its corridors once with temi's Map settings; MapLens
  can't skip that. After that, setup is: tap the dock, press "Line up temi's map", check the dots.
- Tested so far on synthetic temi maps made from the real EH 3rd floor (partial east wing, known
  rotation/scale/shift, both row orders): junctions land within 0.5 m with the dock, within
  0.8 m without it on a well-mapped floor. Not yet run on temi's real map; temi's map may be
  noisier (glass, open doors into rooms), which lowers the inlier share but should not move the
  fit.
- The phone flavor's install task is now `installPhoneDebug`; CI's `assembleDebug` builds both
  and its artifact path is `apk/*/debug/`.
- Wi-Fi Direct on temi's hardware is untested; without it phones must share temi's Wi-Fi.
- `temi-companion/` (the older phone-led protocol) still works with the dev screen and is no
  longer needed for the kiosk.
- Phone-led escort (`Carry.HAND`) is not used by the kiosk yet: a paired phone only views and
  requests. Feeding the phone's tracked steps to temi for pacing is a follow-up.
