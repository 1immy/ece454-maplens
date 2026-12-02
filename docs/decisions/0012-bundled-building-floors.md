# 0012 · Bundled building: floors, stairs and elevators

## Context

Every map so far was one floor, scanned by the user. Engineering Hall is the floor we
evaluate on, and people walk between its floors, so the app should ship the building ready to
use and route across floors. Floor plans for EH floors 1, 3 and 4 come from the clean
full-floor directory maps on buckymatch.com/map/eh (the same plans posted beside the
elevators); the basement and 2nd floor are left until we photograph them.

`FloorGraph` is one floor, and changing it touches `core/model`. A building only needs to know
which node on each floor is the same stair or elevator shaft.

## Decision

- **Format.** A building is a folder in `data/fixtures/maps/buildings/<id>/` (bundled as
  assets): `building.json` plus, per floor, an ordinary verified `*.graph.json`, the
  straightened image and `*.labels.tsv` (where each room number is printed, as saved maps
  keep). `building.json` lists the floors (id, physical `level`, files, `stepLengthPx`), the
  **connectors** (each stair or elevator shaft: `kind` and the node it opens onto on every
  floor it serves) and developer demo walks. No change to `core/model`: the building lives in
  `app/…/building/`.
- **One frame for every floor.** Floors 1 and 4 are scaled and shifted (no rotation) into
  floor 3's 2000 × 1076 frame by least squares on the shafts they share, so a shaft sits at the
  same pixels on every floor and every floor has one scale, k = 7.9 px/step. Floor 3's scale
  comes from 28 rooms it shares with the EH3 evacuation poster (k 17.3 there, Johnny's walks).
  Shaft misfit after the fit: floor 4 median 11 px (max 20), floor 1 median 25 px (max 63,
  about 5.6 m), because the posters are drawn by hand and floor 1's footprint differs.
- **Graphs.** Each floor was parsed on the phone by the app's Fast parser (Pixel 7a), then
  corrected by hand where it was wrong: corridors it missed (e.g. floor 3's south corridor),
  every stairs and elevator node, doors moved to the corridor they open onto, and misreads
  dropped. Structures on the 3rd floor's roof that the 4th-floor plan draws (4225, 443, 4550
  and the two stairs in the wing outlines) are not on any corridor, so they are left out.
- **Shafts.** Matched floor to floor by where they sit in the building (wing, corridor, side)
  and checked by the fit above. 15 connectors: the main elevators and their stairs, and the
  north and south stairs, reach floors 1, 3 and 4; the south-east stairs reach 3 and 4; ten
  more stairs and elevators join 1 and 3 only. The top-right elevator by 1319B and the stairs
  at the west end of the 1102 wing on floor 1 have no floor-3 match and are left as plain
  stairs/elevator nodes.
- **Routing across floors.** `FloorPlanner` routes each floor with the usual router and joins
  them at a shaft: least walking, with a climb or wait counted as walking (stairs 12 m per
  flight, elevator 30 m wait + 3 m per floor; rough, not measured). The user picks Fastest,
  Elevator (step-free) or Stairs; Elevator and Stairs keep to
  that kind of shaft. An elevator or stairs card also offers floors its shaft skips, by way of
  the nearest shaft of the same kind that goes there (only the main elevators reach the 4th).
- **In the app.** Engineering Hall is pinned on Home by default (it can be unpinned, not
  deleted). Its floors have no START: the user says where they are, and that place (floor +
  room) holds for the whole building. Looking at another floor shows no dot; any room picked
  there routes from the user's floor through the stairs or elevator that fit (Fastest,
  Elevator or Stairs), and Directions / Start reopen the user's floor with that route. A
  floor button opens the floor list. A room on another floor routes this floor's leg to the chosen stairs or
  elevator; there the app says what to take, and "I'm on the 4th floor" opens that floor
  with the walk starting at the shaft and the room selected. Developer mode lists demo walks
  per floor; demo walks never change floor.
- **Parser.** The Fast parser now also reads room numbers printed sideways (tall word patches
  turned both ways in the mosaic read, plus the poster read turned a quarter turn each way).
  On the EH3 evacuation poster it read 48 of 51 rooms right (47 before) with two extra wrong
  reads (3556A, 3416). Both EH posters were used while building it; nothing here is held out.

## Consequences

- Floors share pixels, so a later 2nd floor or basement must be fitted into the same frame
  (rerun the alignment with its shafts) before it is bundled.
- Live tracking and calibration are unchanged and still per floor: changing floors restarts
  the walk at the shaft, as a new start point.
- The connector table is our reading of the plans, not a survey. A shaft wrongly matched
  sends people to the wrong stair; walking each connector once would confirm it.
- The floor images are from a third-party site; check that we may ship them before a public
  release.
