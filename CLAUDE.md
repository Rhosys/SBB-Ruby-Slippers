# SBB Ruby Slippers — Claude Code guidelines

Rules and conventions for every session.

---

## Write for an expert who isn't a specialist in *this* tool

**Rule:** assume every reader — the user, the team, any agent — is an expert in software
generally, and assume they do **not** know the words specific to one language, framework,
library or tool (Kotlin, Android, Jetpack Compose, Gradle, GTFS, …), nor words you made up.

Applies to everything a person reads: chat replies, commit messages, PR text, docs,
code comments, text the app shows, and the names we choose in code (`searchTask`, not
`searchJob`; `LiveDelayStore`, not `GtfsRtStore`). Names the language or a library defines
(`StateFlow`, `Uri`, `@Dao`) can't change: explain them in a comment where they matter.
Never rename something saved on phones (database columns, settings keys, file names):
keep the stored name, e.g. `@ColumnInfo(name = "photoUri") val photoLocation`.

- Say what a thing **does**, in plain product words, instead of its framework name:
  "background task", not "coroutine"; "keep a handle on it so it can be stopped", not
  "track the Job"; "catches the error instead of crashing", not "`runCatching`".
- When the specific name matters (you're pointing at code), give the plain meaning the first
  time: "`runCatching` (Kotlin's run-this-and-hand-me-the-error-instead-of-crashing)".
- No unexplained abbreviations (DTO, DAO, AAB, RT, ETag, …). Spell out and explain once per document.
- Explain the *why* in terms of what the user sees in the app, not internal mechanics.
- Pass this rule on: any agent or subagent you brief gets it too.

---

## CI/CD — never use `sudo` to run application code

**Rule:** `sudo` is only permitted for infrastructure setup (package installation,
service start, writing root-owned config). Never use it to invoke `gradle`, `npm`,
`cargo`, `python`, or any test runner.

**Why it breaks:** CI runners install toolchains under the non-root user's home;
`sudo` switches to root which has a different `$HOME`, `$PATH`, and no access to
the user's Gradle or npm caches.

**Correct pattern — grant access instead of escalating:**

| Problem | Wrong | Right |
|:--------|:------|:------|
| Process needs a device file | `sudo myapp` | `sudo chmod a+rw /dev/ttyX` in setup; run `myapp` as user |
| Process needs a privileged port | `sudo server` | `sudo setcap cap_net_bind_service+ep ./server` in setup; run as user |
| Process needs group membership | `sudo myapp` | `sudo usermod -a -G group $USER` + `newgrp group` |

---

## Local development — run on the emulator

```bash
npm run start            # debug variant: boots emulator, builds, installs, launches, streams crash logs
npm run start:release    # release variant: same loop on the shrunk release build — catches crashes from code the shrinker removed
```

`scripts/dev.sh` runs the whole loop: installs the Android toolkit (`setup.sh`) if it's
missing, creates the shared emulated phone `WorkspaceAVD` (Android 15 on a Pixel 7) if absent,
starts it, then builds, installs and opens the app. All our Android apps share that one
emulated phone and its one system image — do not give this app its own.

Emulator-only helpers: `npm run setup`, `npm run emulator:create|start|delete`.
Needs hardware virtualisation (KVM on Linux) to run the emulator at usable speed. Troubleshooting lives in `scripts/setup.sh`.

---

## Repository layout

```
app/src/main/java/ch/rhosys/sbb/
  SbbRubySlippersApp.kt                ← app start-up: wiring (Hilt), analytics (PostHog), background jobs
  MainActivity.kt                      ← the one screen host; draws the UI and the bottom tab bar
  data/
    local/
      calendar/CalendarRepository.kt   ← reads CalendarContract for 7-day events
      photo/PlacePhotoStore.kt         ← copies picked place photos into filesDir (Auto Backup-safe)
      db/
        AppDatabase.kt                 ← on-device database (Room): places, saved_routes, recurring_routes, trip_history
        queries/{Place,SavedRoute,RecurringRoute,TripHistory}Queries.kt  ← the queries for each table
        entity/                        ← table row types + converters to/from the app's own types
      preferences/UserPreferencesRepository.kt  ← settings storage (DataStore): keys + live-updating values
      repository/
        RoomPlaceRepository.kt         ← implements domain/PlaceRepository
        RoomRouteRepository.kt         ← implements domain/RouteRepository
    remote/
      ApiTransportRepository.kt        ← implements domain/TransportRepository; resolves GPS → name
      TransportApi.kt                  ← the HTTP calls to transport.opendata.ch (Retrofit)
      json/TransportJson.kt            ← the API's raw JSON shapes (never passed to the UI)
  wiring/                              ← which implementation each part of the app gets (Hilt)
    DatabaseModule.kt                  ← provides AppDatabase, the table queries, binds Place/RouteRepository
    NetworkModule.kt                   ← provides OkHttp, Json, Retrofit, TransportApi, binds ApiTransportRepository
    PreferencesModule.kt               ← provides DataStore<Preferences>
  domain/
    PlaceRepository.kt                 ← interface: getPlaces/Home, upsert, setHome
    RouteRepository.kt                 ← interface: saved/recurring CRUD + calendar upsert/prune
    TransportRepository.kt             ← interface: getConnections(SearchEndpoint, SearchEndpoint)
    model/
      Connection.kt / Leg.kt / Stop.kt ← the app's own journey types (never the API's raw JSON shapes)
      Place.kt                         ← has Haversine distanceMetersTo()
      SavedRoute.kt / RecurringRoute.kt / SearchEndpoint.kt
  ui/
    error/StartupErrorScreen.kt
    home/{HomeScreen,HomeViewModel}.kt ← scorer + pull-over sheet (active journey above next departure) + tile grid
    places/{PlacesScreen (fun HomeEditScreen),PlacesViewModel (class HomeEditViewModel)}.kt ← place management: add/delete/resize/move tiles on the grid
    journey/
      JourneyStateHolder.kt            ← one shared copy app-wide: the started connection + from/to
      JourneysScreen.kt                ← three-tab screen: Active / Past / Planned
      JourneysViewModel.kt             ← 30 s polling; switch-prompt when saved ≥ threshold
      TripReviewScreen.kt              ← full leg breakdown; "Start journey" locks in connection
      TripReviewViewModel.kt
    navigation/{Screen,AppNavHost}.kt
    onboarding/{OnboardingScreen,OnboardingViewModel}.kt
    search/{ConnectionSearchScreen,ConnectionSearchViewModel}.kt ← smart suggestions + transport API autocomplete
    common/StationSearchPopup.kt       ← StationSearchField: tap opens near-full-screen search popup (Home + Search screens)
    map/StopMapPicker.kt               ← "Choose on map" stop picker (MapLibre map, OpenFreeMap tiles), limited to Switzerland
    map/StopMapStyle.kt                ← stop symbol layers (dot + name as one symbol; zoom-tiered trains → trams → buses) + user location
    map/MapLayerGroup.kt               ← map layers the user can switch on/off (roads, labels, buildings, points of interest, …), saved in settings
    map/StopMapViewModel.kt            ← stops from the downloaded timetable (GTFS) or, without one, the live API
    settings/{SettingsScreen,SettingsViewModel}.kt
    fares/FaresTeaserScreen.kt         ← placeholder; wired once OJP Fare token available
    theme/Theme.kt
    widget/DepartureWidget.kt          ← home-screen widget placeholder (no real data yet)
  wear/
    PhoneWearDataPusher.kt             ← pushes active journey + home-screen places to the watch (Wear OS phone↔watch sync)
    WearRequestService.kt              ← answers watch requests (/sbb/connections, /sbb/save-journey)
    WearConnectionsProvider.kt         ← next 3 connections from current location to a place (local router, API without a timetable); save = startJourney
    WearProtocol.kt                    ← phone↔watch JSON types — keep identical to wear/…/WearProtocol.kt
  worker/
    CalendarSyncWorker.kt              ← background job: syncs calendar events → saved routes
    GtfsImportWorker.kt                ← background job: daily check for a new timetable download (auto-detects the yearly timetable change)
    LiveDelayRefreshWorker.kt             ← background job: every 15 min, fetches live delays (skips if no API token)
app/src/main/res/xml/departure_widget_info.xml
wear/src/main/java/ch/rhosys/sbb/wear/   ← Wear OS watch app (same app ID + signing key as the phone app, which phone↔watch sync requires;
                                          version codes: root build.gradle.kts — major·minor·build·device, 0 phone / 1 watch)
  tile/PlacesTileService.kt            ← "Go to" tile: home-screen places; tap → app on that place's connections, over a faint train front (res/drawable/ic_train_front.xml)
  complication/JourneyComplicationService.kt ← watch-face widget for the active journey: departure time → countdown to each change → to final stop
  complication/JourneyPhase.kt         ← pure phase logic for the complication (unit-tested)
  res/drawable/ic_buffer_stop.xml      ← watch-face widget icon with no active journey (end of the line)
  WearApp.kt / JourneyScreen.kt        ← home: active journey + places list
  ConnectionsScreen.kt / ConnectionsViewModel.kt ← next 3 connections + "Save journey"
  PhoneClient.kt                       ← reads what the phone synced + sends requests to the phone
  WatchLocation.kt                     ← watch's own fix (phone location is the fallback)
deployment/
  android-upload-signing.json  ← PLACEHOLDER — must be replaced before release
  deploy-play-store.ts         ← Play Store upload: phone bundle → internal test track, watch bundle → wear:internal
  notify-deploy.ts             ← emails a deploy notification (Amazon SES)
.github/workflows/build.yml    ← GitHub CI: compile / lint / test / debug-apk
.gitlab-ci.yml                 ← GitLab CI: validate + build the signed release bundle
```

## Tile interaction model

Tiles occupy a 10-column-wide grid of square cells (`ui/common/PlaceGrid.kt`); each
`Place` stores its own `gridX/gridY/gridWidth/gridHeight`, defaulting to 2x2 for new
places. HomeScreen only *reads* that layout — moving and resizing happens on the
Places (edit) screen.

### HomeScreen
- **Tap** a place tile → navigates to ConnectionSearchScreen with from = current
  location, to = that place.
- **Drag** from one tile to another → animated flowing arrow (dashes animate
  source → target, arrowhead at tip); on release navigates to ConnectionSearchScreen
  with from/to pre-filled. Source tile highlights in primary, target in secondary.

### Places screen (`ui/places/PlacesScreen.kt`, `fun HomeEditScreen`)
- **Tap** a tile → opens the edit dialog (label / photo / delete).
- **Drag a tile's center** → moves it to a new grid position.
- **Drag a tile's corner handle** → resizes it (gridWidth/gridHeight).
- Both drags reject a drop that would overlap another tile — the tile outlines red
  while the candidate position/size is invalid and snaps back on release.
- Dragging a tile's center onto the trash zone (appears at top while dragging) deletes it.

## Connection ranking

One rule decides which connections are shown, for both the local router and the API:
`domain/model/JourneyCriteria.kt`. A connection is dropped only when another one leaves no
earlier, arrives no later (after expected delay), has no more changes and no less transfer
slack (capped at 5 min) — and is strictly better on one of those. The local router
(`RoutingEngine`, a standard timetable-routing algorithm called RAPTOR) returns every such connection in a 60 min window,
in two passes (tight changes, then changes with 5 min spare). `mergeConnections` applies the
same rule when pages are merged.

Paging (scrolling past either end of the list) is bounded by count, not a time window: from
the first/last shown departure outward up to 24 h, at most 10 connections, nearest the edge
first (`LocalTransportRepository.pageConnections`; via the API, its `time` + `isArrivalTime` +
`limit` parameters). Only the first search uses the 60 min window.

## Known gaps (v2)

- **Expected delay in local routing**: every transfer is planned against the incoming leg's
  expected arrival (`ExpectedDelayProvider`), but only `ExpectedDelayProvider.NONE` exists —
  the live-delay store (`LiveDelayStore`) looks trips up by an ID our compacted timetable doesn't keep. API results use
  their real-time arrival delay (`Leg.Transit.expectedDelayMinutes` defaults to it).

- **Live per-leg delays**: the live-delay store feeds the Journeys screen's banner alerts;
  per-leg delay overlay (red "+Xmin" on individual stops) requires stationId on Stop
  objects from the on-device timetable (already set) and from the remote API (TODO).
- **Widget auto-clear**: DepartureWidget shows the started journey; clearing it automatically
  when you reach the destination area is a v2 enhancement.
- **Wear OS**: the "Go to" tile and active-journey screen exist; saving a journey from the
  watch while the phone app is backgrounded keeps the journey but can't start the progress
  notification (Android 12+ forbids starting that kind of always-visible notification from the background).
- **Fares**, **Sector recommendations**, **Journey sharing** — v2.
- **Android Auto Backup**: already wired up (`AndroidManifest.xml` → `backup_rules.xml` /
  `data_extraction_rules.xml`, excluding only the downloaded timetable), covering the database
  (places, saved/recurring routes, trip history) and settings. The database is set to write
  straight into its one file (`JournalMode.TRUNCATE`, `wiring/DatabaseModule.kt`) rather than
  keep recent writes in a side file, so Auto Backup's plain file copy never misses them. Place
  photos are copied into the app's own storage (`filesDir/place_photos/`) at pick time
  (`PlacePhotoStore`): the photo picker only hands over a temporary link, which backup can't
  capture and which stops working after a restore anyway.

## Data source

The app fetches directly from `https://transport.opendata.ch/` — a public,
no-auth Swiss transport open-data API. Main endpoints:
- `GET v1/connections?from=&to=` — journey planner
- `GET v1/stationboard?station=` — live departures
- `GET v1/locations?query=` — station/stop search

Rate limit: ~1 000 requests/day, 3 route searches/min (per network address). Enough for
one phone. Live delays/cancellations come from `opentransportdata.swiss`'s live-delay feed
(GTFS-RT, the real-time add-on to the GTFS timetable format; `LiveDelayRefreshWorker`) — needs
a free API token (see `todo.md`, Todo 5). OJP (the Swiss journey-planner API) is not used for
routing or live data; the only reason to ever touch it is its fares endpoint, for a
not-yet-built Fares feature.
