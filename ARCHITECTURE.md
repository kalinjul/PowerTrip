# PowerTrip — Architecture

**Charging-stop assistant for Android Auto and Apple CarPlay.**
Shows the next reachable charging stations ahead while driving, sorted by
distance, filtered by vehicle and desired charging networks, with a
reachability rating based on the remaining range.

As of: 2026-09-03 · Status: M1 complete and verified against the real OCM interface

---

## 1. Platform realities (before anything gets built)

Four constraints shape the entire design. They aren't design decisions but
limitations of the target platforms.

### 1.1 The active navigation route can't be read

Neither Android Auto nor CarPlay give a third-party app access to the
running route from Google Maps or Apple Maps. There's no API for it, and
that's by design.

**Consequence:** "charging stations on the route" has to be produced some
other way. Two approaches:

| Approach | How | Effort |
|---|---|---|
| **Corridor** (M1) | Current position + heading → search sector ahead | low, no backend |
| **Real route** (moved up) | Own destination entry + routing engine → buffer along polyline | medium |

Both sit behind the same interface, `RouteProvider`. The UI and the reachability
logic don't see the difference.

**The real route was moved up**, because the corridor misses reality —
measured against the charging-station registry for the same trip,
Nuremberg–Munich:

| Search area | Charging facilities |
|---|---|
| Sector ±35°, 175 km | 33,508 |
| Route, 25 km buffer | 7,855 |
| Route, 5 km buffer | 2,932 |
| **Route, 2 km buffer** | **769** |

Factor 44 versus the hand-drawn line; with the real OSRM route it's 1,584
instead of 33,508, so factor 21 — the difference is the urban areas at the
start and destination that a real route passes through. In both cases it
stays at **a single query** instead of seventeen.

And the number is only half the justification: the sector mostly contains
charging stations nobody would actually drive to — village chargers
perpendicular to the direction of travel. The corridor remains as the
**fallback** when no destination is set.

Implemented: the destination lives in the `TripRepository` and the
destination history in `DestinationHistory`, the route is computed **once per destination** and trimmed
at the front only as the drive progresses. In the car, the destination can
be switched from the history — a text field is something the Car App
Library deliberately doesn't offer.

The price is **double destination entry**: because the route running in
Maps can't be read, the driver has to enter the destination once there and
once here. There's no way around that; it's the same reason the corridor
existed in the first place.

### 1.2 The charge level can't be read reliably on any platform

- **Android Auto (projected):** `androidx.car.app.hardware.info.EnergyLevel`
  and `EvStatus` exist in the library but are only populated if the head
  unit supplies the data. In projection, very few do. Additionally required:
  permission `com.google.android.gms.permission.CAR_FUEL`. Every value
  arrives as a `CarValue` with a `StatusCode` — `STATUS_UNIMPLEMENTED` is
  the normal case, not the exception.
- **Android Automotive OS:** there the `CarPropertyManager` delivers real
  values. A different target platform, not part of this project (but the
  `SoCSource` data source is open for it).
- **CarPlay / iOS:** there is **no** API for vehicle data. Period.

**Made verifiable:** whether the head unit exposes the data can only be
determined *in* the car — there's no `CarContext` on the phone. The car
session therefore persists its result into settings (`SoCDiagnostics`), and
the phone UI displays it: available, no value (with a status code),
permission missing, or no CarHardware. Without this display it would stay
unexplained to the driver why their input applies sometimes and sometimes
doesn't.

The `CAR_FUEL` permission is **not** requested at startup, only on the
car's charge-level screen. Vehicle data is an opportunistic upgrade;
demanding an unneeded permission unprompted at startup is the surest way to
get it denied.

**Consequence:** Manual SoC entry is the only basis that works on both
platforms, and thus the default. `CarHardwareSoCSource` (Android) runs as an
opportunistic upgrade alongside it: if it delivers a value, that value wins;
otherwise the manual one applies. OEM cloud connectors (Smartcar/Enode) are,
later, just another `SoCSource` without changing anything else.

### 1.3 Android Auto: category POI, not CHARGING

`androidx.car.app.category.CHARGING` and `.PARKING` have been **deprecated
since Car App Library 1.3**. The app declares:

```xml
<service android:name=".car.ChargeCarAppService" android:exported="true">
    <intent-filter>
        <action android:name="androidx.car.app.CarAppService" />
        <category android:name="androidx.car.app.category.POI" />
    </intent-filter>
</service>
```

POI apps may use `ListTemplate`, `GridTemplate`, `PaneTemplate`,
`MessageTemplate`, `PlaceListMapTemplate`, and `MapWithContentTemplate`.
Row count and template depth are **not free to choose** — they're queried
at runtime from the host via the `ConstraintManager`
(`CONTENT_LIMIT_TYPE_LIST`, typically 6 rows). The list must therefore be
trimmed, not overrun the head unit.

### 1.4 CarPlay: entitlement blocks the first build

For a charging app, the category is
`com.apple.developer.carplay-charging`. Apple has to **approve the
entitlement before anything can even be built**, and it ties the app to
exactly one category.

**Consequence:** The application is the longest-running item in the
project and has to be filed before M0, not after. Until approval, the iOS
side is limited to the phone app and the shared module; the CarPlay scene
code gets written but not verified as runnable.

---

## 2. Technology choice: Kotlin Multiplatform

The requirement "Android Auto **and** CarPlay" rules out the usual
cross-platform UI frameworks. The reason is structural: in both car
environments, **the host** renders the UI, not the app. The app only
describes a template object (`ListTemplate` or `CPListTemplate`). There's
no canvas for Flutter or React Native to draw on — their central mechanism
disappears exactly where the app fulfills its purpose.

**So: shared logic in Kotlin, car UI native twice.**

| Layer | Android | iOS | Shared? |
|---|---|---|---|
| Domain model, range, corridor | Kotlin | Kotlin | **yes** |
| Data sources, HTTP, cache | Ktor + Room (KMP) | Ktor + Room (KMP) | **yes** |
| Settings, vehicle profile | Kotlin | Kotlin | **yes** |
| Location | FusedLocationProvider | CLLocationManager | no (`LocationSource`) |
| Car UI | Car App Library | CarPlay Framework | no |
| Phone UI | Compose | SwiftUI | optional¹ |

¹ Compose Multiplatform could also take over the iOS phone UI. For M0–M2,
SwiftUI is the lower-risk choice, because the CarPlay scene lifecycle has to
be wired up in Swift anyway, and a mixed stack there creates friction.

The realistic share of shared code is 60–70%: everything except UI and
location.

---

## 3. Module layout

```
PowerTrip/
├── shared/                        Kotlin Multiplatform
│   ├── commonMain/
│   │   ├── domain/                Model, data source and repository interfaces (plain Kotlin, no frameworks)
│   │   │   └── usecases/          Interactors (*Interactor) + observers (*Observer)
│   │   ├── core/                  Geo math, range, corridor, dedup
│   │   ├── data/                  Source adapters, cache
│   │   ├── settings/              Vehicle profile, network preferences
│   │   └── ui/                    ViewModels + UiState per screen (KMP)
│   ├── androidMain/               FusedLocation, CarHardware SoC, Room builder
│   └── iosMain/                   CLLocationManager, Room builder
├── androidApp/
│   ├── car/                       CarAppService, screens, templates
│   └── phone/MainActivity         Hosts PhoneApp: back stack, sheets, permission handshake
├── phone-ui/                      Compose phone UI as a library: map, search, trip sheet, drawer, resources
├── ui-tests/                      Every phone UI test: Robolectric behaviour tests + screenshot goldens
├── iosApp/
│   ├── CarPlay/                   CPTemplateApplicationSceneDelegate, templates
│   └── Phone/                     SwiftUI: the same settings
└── docs/
```

**Dependency direction:** `androidApp` → `phone-ui` → `shared`; `ui-tests` → `phone-ui`;
within `shared`: `data` → `core` → `domain`. `domain` knows no one. Data sources and repositories are defined there as interfaces;
all implementations live outside.

```mermaid
flowchart TD
    subgraph plat["Platform (not shared)"]
        AA["Android Auto<br/>CarAppService · ListTemplate"]
        CP["CarPlay<br/>SceneDelegate · CPListTemplate"]
        PH["Phone UI<br/>Compose / SwiftUI"]
    end
    subgraph shared["shared (Kotlin Multiplatform)"]
        VM["ChargeStopsFeature · use cases<br/>location, charge, trips, chargers"]
        CORE["core: range · corridor · dedup"]
        DOM["domain: model + interfaces"]
        DATA["data: sources + cache"]
    end
    subgraph ext["External"]
        BE["PowerTrip backend<br/>sites · networks · routes · search"]
        LOC["GPS"]
    end
    AA --> VM
    CP --> VM
    PH --> VM
    VM --> CORE
    CORE --> DOM
    DATA --> DOM
    VM --> DATA
    DATA --> BE
    VM --> LOC
```

---

## 4. Domain model

```kotlin
// A charging-point site, normalized across sources.
data class ChargeSite(
    val id: SiteId,                    // source-qualified, see dedup
    val position: LatLon,
    val name: String,
    val address: Address?,
    val operator: NetworkId?,          // charging network (EnBW, Ionity, Aral Pulse, …)
    val connectors: List<Connector>,
    val sources: Set<SourceId>,        // which sources it was merged from
    val lastVerified: Instant?,
)

data class Connector(
    val type: ConnectorType,           // CCS2, TYPE2, CHADEMO, TESLA_NACS, …
    val maxPowerKw: Double,
    val count: Int,
    val availability: Availability,    // UNKNOWN | AVAILABLE | OCCUPIED | OUT_OF_SERVICE
)

data class VehicleProfile(
    val displayName: String,
    val usableBatteryKwh: Double,
    val consumptionKwhPer100Km: Double, // at the reference speed, see 5.1
    val dcPeakPowerKw: Double?,        // null means unknown
    val acceptedConnectors: Set<ConnectorType>,
)

data class EnergyState(
    val socPercent: Double,
    val source: SoCSourceKind,         // MANUAL | CAR_HARDWARE | OEM_CLOUD
    val observedAt: Instant,
)

// What the car UI ultimately displays.
data class ChargeStop(
    val site: ChargeSite,
    val distanceKm: Double,            // road-distance estimate, not straight-line
    val bearingOffsetDeg: Double,      // deviation from the direction of travel
    val reachability: Reachability,    // REACHABLE | MARGINAL | UNREACHABLE
    val socOnArrivalPercent: Double,
    val matchesVehicle: Boolean,
    val matchesNetworkPreference: Boolean,
)
```

### Data sources and repositories (interfaces in `domain`, implemented in `data`/platform)

```kotlin
interface ChargeSiteSource {
    val id: SourceId
    suspend fun query(area: BoundingBox): List<ChargeSite>
    val capabilities: SourceCapabilities   // provides live status? prices? freshness?
}

interface LocationSource   { val updates: Flow<Fix> }          // position + heading + speed
interface SoCSource        { val energy: Flow<EnergyState?>; val kind: SoCSourceKind }
interface RouteProvider    { fun searchArea(fix: Fix, rangeKm: Double): SearchArea }
interface VehicleRepository     { val vehicle: Flow<VehicleProfile?>; … }
interface PreferencesRepository { val networks: Flow<NetworkPreferences>; … }
```

`SearchArea` is deliberately abstract (sector **or** polyline buffer), so
the switch from corridor to a real route in M5 doesn't change a signature.

---

## 5. Core algorithms

### 5.1 Remaining range

```
available_kWh = usableBatteryKwh × (soc − reserveSoc) / 100
range_km = available_kWh / consumption_kWh_per_100km × 100
```

`reserveSoc` is configurable, default 10%. A rolling average from actual SoC
drop over distance is, from M4 on, a clear improvement, but it requires
reliable SoC measurements — so it's unusable with manual entry.

This scalar form still governs the corridor list and its reachability rating,
which have no route to work with: there, straight-line distance times
`ROUTE_DETOUR_FACTOR` is all that is known, and a finer consumption model would
be false precision on top of a coarse distance. Once a destination is set, the
car list measures road km along the route and prices them with the same
speed-aware model as trip planning, so phone and car show the same arrival level
for the same site (issue #55).

**Trip planning uses a route-aware model instead** (`core/ConsumptionModel.kt`).
`RoadLoadConsumption` walks `Route.segments` — the per-stretch distance and
time the route service supplies — and prices each stretch from the car's
road-load curve at that stretch's average speed, in battery energy:

```
kWh/100 km = k × ( F(v) / (36·η) + P_aux · 100 / v + 1.03 · m · e(v) · (1/η − r) / 36 )
F(v)       = f0 + f1·v + f2·v²      [N, v in km/h]
```

The curve (f0–f2, mass, drivetrain efficiency η, auxiliary power, recuperation
share r) comes with the vehicle model from the backend catalog and is looked
up by `VehicleProfile.modelId` when planning. A car typed in by hand gets the
backend's typical curve shape, scaled to its consumption. `e(v)` is the
kinetic energy put in per metre (J/kg) at a given average speed, taken from
the WLTC phases up to 92 km/h and assumed to fall towards steady motorway
driving above.

The driver's figure is read as a WLTP value at the plug. `k` is the driver's
figure over what the curve gives on the WLTC: 1 when the driver keeps the
catalog value, a personal correction factor otherwise. The backend serves that
WLTC figure with each curve (`RoadLoadDto.wltpKwhPer100Km`). The generic curve
for a car typed in by hand is fitted with the backend's `vehicle-model`
artifact, which holds the WLTC simulation and its constants, so it reproduces
the driver's figure by construction. Without segments the route's own average speed applies.

Each segment also carries the metres it climbs and drops (`ascentM`,
`descentM`, from the backend's elevation data). A segment that does both is
split into a climbing piece followed by a dropping one, in proportion to the
metres, so the summit is never underestimated. Per piece, height enters at the
wheel and only then goes through the drivetrain:

```
W       = k · F(v) · d + m · g · Δh                 [wheel energy]
battery = W / η            if W ≥ 0
        = W · r            if W < 0                  [only the excess descent is recuperated]
        + k · (P_aux / v + 1.03 · m · e(v) · (1/η − r)) · d
```

A gentle descent therefore saves at the full motor rate, a steep one charges
the battery at the recuperation share. Energy along the route can fall, so
`ConsumptionModel.peakEnergyKwh` reports the highest draw on a stretch, and
`ChargeStopOptimizer` holds the reserve at the summit of every leg rather than
only where the leg ends.

Each segment may carry the forecast air temperature `T` where and when it is
reached (`temperatureC`, from the backend's DWD MOSMIX data). The curve and
the driver's figure describe the WLTC at 23 °C, so 23 °C and a missing
forecast price the same. Away from it, three terms move:

```
f2         × (23 + 273.15) / (T + 273.15)            [denser cold air]
η, r       ÷ (1 + 0.004 · max(0, 10 − T))            [cold pack and drivetrain]
P_climate  = 0.1 kW/K below 15 °C, above 25 °C       [heating, air conditioning]
```

`P_climate` adds `P_climate / v` per km outside `k`: heating costs the same
kilowatts whatever the driver's figure. At 0 °C this comes to about +16 %
at 120 km/h and +32 % at 50 km/h. The coefficients are generic; they
are not yet checked against measured winter consumption. Past the end of the
route, reach is priced at the destination's temperature. The trip list shows
the first and last segment's temperature at start and destination, with the
backend's `weatherAttribution` below them: the DWD's CC BY 4.0 terms want the
source notice where its values are shown.

### 5.1a Charging time

`core/ChargeCurve.kt`. A DC session holds close to its peak while the battery
is empty and tapers hard once it is not; `GenericChargeCurve` is flat to 50 %,
then falls to 0.35 of peak at 80 % and 0.15 at 100 %. `chargeMinutes`
integrates over the SoC band rather than dividing by one average, because the
number the driver reads is the time, and the same kilowatt-hours cost very
different amounts of it depending on where in the battery they go.

`ChargeTimeTable` holds the cumulative time F(s) from 0 % and integrates each
straight piece of the curve in closed form, so charge times are additive:
t(a→b) + t(b→c) = t(a→c). A curve names its bends via `breakpoints()`.

### 5.1b Choosing the stops

`core/ChargeStopOptimizer.kt`, #72. On the fixed route the stops are a shortest
path over (charger, departure level), swept in route order. Departure levels
are whole percents plus, per charger, the level that finishes the trip
exactly; arrival levels stay continuous. Each stop costs its charge time plus
a fixed price — overhead, the detour both ways, and penalties for a charger
outside the preferred networks or below the minimum power. Only the driver's
networks are fetched, so a gap among them fails the plan and says so; planning
again with all networks fetches every one, and the other networks' penalty
outweighs any trip's charging, so they only fill the gap. Driving time is the
same for every plan and is left out of the search.

The accepted power is `min(sitePower, dcPeak, usableBatteryKwh × 2.5)`. The
C-rate ceiling is there because a catalog peak is often a figure held for
seconds on a preconditioned pack, and a small battery cannot sustain it.

One shape for every car: per-model curves are data the app does not have. They
can replace it later without any caller changing.

### 5.2 Reachability

Straight-line distance systematically underestimates the driving distance.
Until a real route is available, a detour factor applies:

```
distance_km ≈ straight_line_km × 1.25        // empirical for highways; real route from M5
```

| Rating | Condition |
|---|---|
| `REACHABLE` | `distance_km ≤ range_km × 0.85` |
| `MARGINAL` | `distance_km ≤ range_km` |
| `UNREACHABLE` | otherwise |
| `UNKNOWN` | no vehicle profile, no charge level — throughout M1 |

`UNKNOWN` isn't a fourth tier, it's the admission that there's nothing to
compute. Guessing a rating would be worse than leaving it open: the driver
would trust a number that has nothing behind it. In this case, the UIs show
the host's default color instead of green/yellow/red, and write the number
that *is* known instead of the reachability — how many charging points the
site has.

Unreachable stations are **not hidden**, only marked — otherwise the list
looks arbitrarily empty at a low charge level and the driver loses trust in
the app. They sink to the bottom.

### 5.3 Corridor (M1)

Only the corridor *list* is being phased out (section 7). `SectorArea`
itself stays: "Jetzt laden" searches with it too (`ChargeNowArea`).

1. Heading from the GPS fix; if it's unreliable (stationary), derive it from
   the last fixes.
2. Sector ±35° around the heading, radius `min(range_km × 1.2, 150 km)`.
3. Enclosing bounding box → query sources (a box, not a sector, because all
   APIs work rectangularly or radially).
4. Filter down to the sector, then to the vehicle's connector type and
   network preference.
5. Sort by distance.

Three things that turned out more important while building this than they
look in this list:

- **Without a heading, the search is all-around, not skipped.** When
  starting off, the car is stationary, and a sector around a guessed heading
  has a good chance of pointing backward. `SectorArea` with
  `halfAngleDeg = 180` is therefore not a special case, but the regular
  state until a heading is established.
- **The bounding box is spanned over the sector's arc, not the full
  circle.** At ±35°, that saves roughly four fifths of the area, and thus
  query load on every source.
- **Step 4 is skipped in M1**, because there's no vehicle profile yet. The
  search radius hangs off an assumed range of 300 km — deliberately above
  the 150 km cap, so the radius lands on the cap instead of on a made-up
  range.

### 5.4 Refreshing during the drive

No fixed interval — that causes idle churn in traffic jams and gaps at
highway speed. Recomputation (purely local, from the cache) at **> 2 km of
movement or > 60 s**. A network query only when the bounding box touches a
tile not yet fetched. Immediately on a heading change > 45°.

### 5.5 Dedup and merge

The same station appears in several registers. The backend merges them and
is the app's only source of sites, so the app shows each site exactly as the
backend returns it and merges nothing itself. Two sites of different networks
at the same spot stay two sites.

`SiteId` stays source-qualified, and a site the backend merged carries every
register it came from in `sources`.

### 5.6 Live availability

Sites the backend flags with `hasLiveStatus` keep that id as
`ChargeSite.liveStatusId`. The map asks
`/v1/charge-point-status` for the visible ones after the markers are drawn,
caches the answer for 60 s in memory, and never stores it in Room. A pill
then gets a second line: free/known fast-charging points with a
green/amber/red dot, or a red "Außer Betrieb" when every known point is out
of order or blocked. `unknown` points count neither way.

---

## 6. Data sources

| Source | Access | Coverage | Live status | Freshness | Milestone |
|---|---|---|---|---|---|
| **OpenChargeMap** | API key needed (free, registration). Without a key, **HTTP 403** — verified. | global | partial | community, ongoing | M1 |

| **Bundesnetzagentur** | ArcGIS FeatureServer, **no key** — verified. Not the endpoint documented at `ladestationen.api.bund.dev`, see below. | Germany only, but official (115,234 charging facilities) | no | monthly | M3 |
| **GoingElectric** | API key on request | DE/AT/CH, well maintained | partial | community | M5 |
| **Mobilithek** | Registration + certificate | DE, heterogeneous | per data provider | varies | M5 |

### The Bundesnetzagentur's charging-station registry (verified 2026-09-04)

**The documented endpoint is dead.** `ladestationen.api.bund.dev` describes
`services6.arcgis.com/…/Ladesaeulenregister/FeatureServer/7`; that now
responds to every request with `Token Required`. Used instead is the
service behind the Bundesnetzagentur's charging-station map:

```
https://services2.arcgis.com/jUpNdisbWqRpMo35/arcgis/rest/services/
    Ladesaeulen_in_Deutschland/FeatureServer/0/query
```

No key, WGS84, `copyrightText: Bundesnetzagentur`. Addressed is layer number
0, never the name: that carries the data snapshot date
(`Ladesäulen_072026`) and changes monthly.

**The decisive number is the density.** ArcGIS doesn't sort by distance and
caps at 2000 records per request:

| Area around 48.95/11.45 | Charging facilities | Payload (trimmed, 540 B/record) |
|---|---|---|
| full corridor, 175 km | 33,508 | ~18 MB, 17 pages |
| 50 km | 3,312 | ~1.8 MB, 2 pages |
| 25 km | 1,282 | ~0.7 MB, 1 page |
| all of Germany | 115,234 | — |

Querying the full corridor is therefore out of the question. The registry
works as a **near-field source**: OpenChargeMap covers the whole corridor
(radially, sorted by distance), the registry supplements it nearby with
official completeness. The limiting doesn't happen in the source but in the
`TiledSiteRepository` — otherwise the local store would record areas as
covered that were never actually fetched.

Three more quirks:

| Observation | Consequence in the code |
|---|---|
| **Errors come back with HTTP 200** and appear as an `error` object in the body. | Checked explicitly. Unchecked, a server error would look like "no charging station here" — the same failure mode as the OCM rectangle query, just quieter. |
| **One row is one charging facility, not one site.** A service station can have several. | Merging happens at the dedup stage (section 5.5). |
| **The unit count is known.** `"AC Typ 2 Steckdose; AC Typ 2 Steckdose"` with `"22; 22"` means two units at 22 kW each. | `Connector.count` is always set here — unlike OpenChargeMap, where the value is missing in about half the cases. |

The connector labels are a **closed set of six values**, queried nationwide
via `returnDistinctValues` instead of guessed: `AC Typ 2 Steckdose`, `AC Typ
2 Fahrzeugkupplung`, `DC Fahrzeugkupplung Typ Combo 2 (CCS)`, `DC CHAdeMO`,
`AC Schuko`, `AC CEE 3-polig`. Only the last stays `UNKNOWN`. `Status` knows
`In Betrieb` (in operation) and `In Wartung` (under maintenance); only the
former is queried.

### What the real OCM data teaches (sample: A9, 123 sites, 2026-09-03)

Three quirks that the documentation's example responses don't show, and
that shaped the adapter:

| Observation | Consequence in the code |
|---|---|
| **A rectangle query answers unsorted and cuts off at `maxresults`.** In the corridor around the A9 (48.95/11.45, 175 km), of 500 delivered sites the first ten were 202–233 km away; the nearest in the whole response was 70 km — while a charging station stood 2 km ahead that simply wasn't in the results. The app would have missed exactly what it exists for. | Query radially (`latitude`/`longitude`/`distance`). OCM then sorts ascending, the nearest match came in at 1.9 km, and the cap trims the farthest results instead of the nearest. This is why `ChargeSiteSource.query` gets the whole `SearchArea` instead of just its rectangle. |
| 38 of 123 sites carry a **placeholder operator** in parentheses: `(Business Owner at Location)`, `(Unknown Operator)`, `(Private Residence/Individual)`. Of 997 operators in the master data, exactly these three start with `(`. | Titles with a leading parenthesis become `null`. Real names like `EnBW (D)` are kept, because the parenthesis isn't at the front there. |
| **`Quantity` is missing for 159 of 307 connectors**, 22 carry a `0`. Per site, the value is complete for only 69 of 123. | `Connector.count` is nullable. "6 charging points" only appears when the source has a number for every connector — otherwise "charging point count unknown". A sum from guessed ones would be a made-up number. |
| **12 of 307 connectors have no `PowerKW`.** | They're dropped. "CCS 0 kW" in the car would be worse than one connector fewer. |

The OCM adapter now lives in the backend; the app talks to the backend only
and has no direct source of its own any more.

**Why OCM first:** the only source usable immediately via a bounding-box
query and with international coverage. The BNetzA bulk download is
unusable in raw form for a mobile app (51 MB CSV) — it gets preprocessed
server-side or once at first launch into the local Room DB, not
loaded on every query.

**API keys** don't belong in the repository. Stored via `local.properties`
→ `BuildConfig` (Android) or `xcconfig` (iOS), and in the shared module
behind an `ApiKeyProvider` interface. For production, a dedicated proxy is
preferable, because a key in a distributed app is fundamentally
extractable.

### Cache

Room (KMP), tile-based (0.1° grid ≈ 11 km). One timestamp per tile and
source, TTL source-dependent (OCM 3 days, BNetzA 30 days). The app **always**
reads from the cache and refreshes it in the background — dead zones on the
highway are the normal case, not the exception, and a list that goes empty
in a tunnel is useless.

**As of M3:** implemented as `TiledSiteRepository` over the local database (SQLDelight then, Room since the technical-debt round). Two
tables, because there are two questions: *what* do we know
(`chargeSite`) and *for what* do we know that we know it completely
(`tileCoverage`). Without the second, there'd be no way to tell whether an
area has no charging station or whether nobody has ever checked there — and
that distinction decides whether the app is allowed to show an empty list.

Tiles are the unit of *recording*, not of *querying*: a 150 km corridor
touches a good 1600 of them, and 1600 network queries would be absurd. The
whole area is fetched radially in one go; recording happens tile by tile in
a transaction.

**Recorded is the shape, not its box** (`Coverage`, issue #69). The sources
answer for the circle or route buffer they were asked for, never for its
bounding box. Recording the box claimed ~85 % of a diagonal route chunk's
box as checked although nobody had queried it — a later map view or
"charge now" there showed only the chargers from the old corridor. So:

- a fetch records only the tiles its shape **fully contains**;
- a query needs every tile its shape **touches**;
- a route buffer (2–3 km) never contains a whole 0.1° tile, so a route fetch
  is additionally stored as a corridor (`corridorCoverage`: points, buffer,
  timestamp). A route query is covered when each piece of it (≤ 1 km) lies
  inside a stored corridor of at least its width, or on fresh tiles.

Recording too little costs a refetch, recording too much hides chargers — the
rule always errs toward the refetch. No spatial SQL extension is needed:
SQL preselects by box, the geometry runs in `commonMain`.

Reading always happens from the database; the source only refills it. If
refilling fails, what's already read is still delivered — a dead zone must
not empty the list, only stop it from getting better. Only once the local
store is also empty does the error get passed through: only then is the
empty list actually unsupported and the UI must be able to say so.

Verified on-device: after a cold start in airplane mode, the list stays
unchanged (500 sites, 1617 tiles in the database). That satisfies "network
query only for new area", but not offline capability: the local store
doesn't survive the process. The tile-based database cache replaces it in
M3 behind the same interface (`SiteRepository`).

---

## 7. Car UI

Both car surfaces offer the same screens, fed by the same shared use cases;
the platform layer does nothing but translate.

| Screen | Android Auto | CarPlay (target, #152) |
|---|---|---|
| Home: tiles for destination, "Jetzt laden", charge level, active route; a committed trip pushes the route by itself | `CarHomeScreen`, `GridTemplate` | `CPGridTemplate` |
| Destination search with recents | `CarDestinationSearchScreen`, `SearchTemplate` | `CPSearchTemplate` |
| Route: stops as numbered markers on the host's map, "Navigation starten" commits and hands the first stop to the host, as does navigating to a single stop from its detail, "Neu planen" with the car's reading or the picker | `CarRouteScreen`, `PlaceListMapTemplate` | `CPPointOfInterestTemplate` |
| Charge now: the best nearby as markers, host refresh after panning | `CarChargeNowScreen`, `PlaceListMapTemplate` | `CPPointOfInterestTemplate` |
| Site detail: address, distance, charge, live points, "Navigieren" | `CarSiteDetailScreen`, `PaneTemplate` | `CPInformationTemplate` |
| Manual charge level, also the picker before a re-plan | `CarSoCScreen`, `ListTemplate` | `CPListTemplate` |
| What the car reports, behind the home header's info | `CarDebugScreen`, `ListTemplate` | — |

All of it on Car App API level 1. The host owns layout and camera: a grid
picks its own column count from the tile size, a place map frames the rows
on screen, a title has the host's size. A `CarAppTheme` hands the host the
brand colours for `CarColor.PRIMARY` and `SECONDARY`. Map templates need
`androidx.car.app.MAP_TEMPLATES` in the manifest, or the host answers with
a crash screen.

**The corridor list is being phased out.** It was the car's only screen in
M1: stations in a sector ahead, without a destination. Android Auto replaced
it with "Jetzt laden" for the no-destination case and the route screen for
the rest. CarPlay and the iOS phone map still run on it
(`ChargeStopsObserver` → `CorridorViewModel` → `ChargeStopsWatcher`) until
#152 and #153 move them over; then it is deleted. No new feature builds on it.

**Don't forget package visibility.** Since Android 11, an app only sees
other apps if it declares them in the manifest under `<queries>`. Without
the entry for `geo:`, every navigation app is invisible and the hand-off
fails with `ActivityNotFoundException` — even if Google Maps is installed.
Verified on the emulator (`AppsFilter: … BLOCKED`); the bug isn't visible in
the code, only in the log.

**Android Auto** — list rows come from `ChargeStopFormatter`. Row count from
`ConstraintManager.getContentLimit(CONTENT_LIMIT_TYPE_LIST)`. A tap on a stop
hands it to the navigation app via
`CarContext.startCarApp(Intent(ACTION_NAVIGATE, geo:…))`.

**CarPlay** — the same rows as `CPListItem`, the same formatter. Navigation
via `MKMapItem.openInMaps`.

Design rule for both: **no information that needs two glances.** Distance
and reachability must be on the first line.

---

## 8. Phone UI: where state lives

The phone screens hold no state of their own. Each one has a **ViewModel in
`shared/commonMain/ui`** that owns its state and publishes exactly one
`StateFlow<XUiState>`; the Compose screen takes that state and a handful of
lambdas and draws it. The pattern is Google's "Now in Android"
(`InterestsViewModel`), and the working rules for it live in the
`viewmodels` skill (`.claude/skills/viewmodels/`).

**Why in `shared` and not in `androidApp`.**
`androidx.lifecycle:lifecycle-viewmodel` is a multiplatform artifact —
`:shared:compileKotlinIosSimulatorArm64` compiles these ViewModels for
Kotlin/Native. When the SwiftUI side grows past settings, it binds to the
same state holders instead of reimplementing the flows a second time. That
is the whole reason the state layer sits in the shared module, and it is
also why the iOS compile is a mandatory check for any change here: it is
the only thing that catches a ViewModel that quietly acquired an Android
dependency.

```
ChargeStopsFeature ─┐                        app-scoped, one per process
settings repos    ──┼──► XViewModel ──► uiState: StateFlow<XUiState>
use cases (domain)──┘         ▲                        │
                              │ on…() events           ▼
                        XRoute (androidApp) ──► XScreen (stateless Compose)
```

**Use cases.** Business logic a screen needs — selecting, filtering,
ranking, fetching — lives in `domain.usecases` as an `Interactor` (one-shot action, `XInteractor`)
or a `SubjectInteractor` observer (`XObserver`, a stream driven by params),
the base classes from Tivi in `domain/Interactor.kt`. An observer takes only
what the UI knows as params (the viewport) and reads settings and
repositories itself; the ViewModel puts its `flow` into `combine()`. They
are Koin `factory` declarations, one per ViewModel. `MapChargersObserver` is
the worked example; the rules are in the `interactors` skill. The planned
trip state — destination, the planned trip on the map and the committed
trip sent to Maps — lives in `TripRepository`, a single, so phone and car
show the same one. Each transition (`TripState.planned`, `committed`,
`planDismissed`, `ended`) is one write of the whole state to its own
DataStore file (`DataStoreTripStorage`), read back when the feature starts,
so a trip survives process death, a restart and a cache schema bump. Only
the trip interactors write it.

A settings write from the UI goes through one of them
(`SelectVehicleInteractor`, `UpdateManualSocInteractor`, …). ViewModels
read the repositories' flows directly, but never call a setter — that
keeps one write in one place, testable without a ViewModel and with an
`inProgress` flag of its own. Data sources that write back what they
observed (`RememberingSoCSource`, `CarHardwareSoCSource`) still write
directly.

**Scoping.** The settings repositories (`settingsModule`, opened by the
platform module over one DataStore file) and the phone's
`ChargeStopsFeature` and `TripRepository` (`chargeStopsModule`, shared) are
application-scoped Koin singletons — the
ViewModels share them, because two instances would mean two location streams
and two stores that never see each other's writes. The ViewModels are
declared in `sharedUiModule` (`shared/ui/SharedUiModule.kt`, so iOS can
start the same graph later) and resolved with Koin's `koinViewModel()`.
Navigation goes through `PhoneNavigator`
(`phone-ui/.../PhoneNavigator.kt`), the single owner of a Navigation3 back
stack; nothing else touches it. Its destinations
(`phone-ui/.../Destinations.kt`) are the full-screen pages. The sheets that
belong to the map — trip, "Jetzt laden" — are state of their ViewModels, not
destinations: they sit in `BottomSheetScaffold`s around the map, so the map
above them stays live, and back reaches them as the root screen's steps
(`PhoneNavigator.ScreenStep`). The `NavDisplay` carries
`rememberViewModelStoreNavEntryDecorator()` (lifecycle-viewmodel-navigation3):
every destination gets its own ViewModelStore, cleared when it leaves the back
stack. What sits outside `NavDisplay` — map, search bar, drawer, trip
and "Jetzt laden" sheets — resolves against the activity, so `SearchViewModel`, `TripViewModel`
and friends are shared between `PhoneApp` and the composables that draw them.
Leaf components stay out of it: `DrawerContent` emits a `DrawerTarget`, and
`PhoneApp` decides which destination that is.
The map is the one screen: the search bar plans directly on a pick, the plan
shows as a `BottomSheetScaffold` sheet over the same map, and the drawer
opens from the right.

**What stays in the UI.** Which destination is showing, the
Android permission handshake, and state that only lives for a gesture (a
slider mid-drag). Everything that should survive a rotation is in a
ViewModel — including form text, which is state, not display: "17," is a
legitimate step towards "17,8" and the old screens lost it because they
derived their fields from the stored profile.

**The car screens have ViewModels too**, in `shared/ui/car`
(`CarRouteViewModel`, `CarChargeNowViewModel`, …), so CarPlay gets the same
state instead of re-implementing it in Swift. A car `Screen` is no
`ViewModelStoreOwner`: it creates its ViewModel through `screenViewModel {}`
(a `ViewModelHost` cleared in `onDestroy`), collects `uiState` and calls
`invalidate()`. `CarViewModels`, built by `ChargeSession` over the car's own
`ChargeStopsFeature`, constructs them. The screen keeps only what is the
platform's: templates, permissions, navigation and the Maps hand-off.

---

## 9. Versions (verified in the build, as of M0)

This table doesn't describe what's currently available, but what actually
builds. Three deviations from "latest version of each" are forced and
justified.

| Component | Version | Note |
|---|---|---|
| Kotlin | 2.4.10 | |
| AGP | 9.4.0 | JDK 17 is enough |
| Gradle | 9.6.1 | AGP 9.4 requires at least 9.6.0 |
| androidx.car.app | 1.7.0 | `app` + `app-projected` |
| compileSdk / targetSdk | 36 | see below |
| minSdk | 26 | |
| Compose BOM | 2026.06.01 | **not** 2026.08.00 — see below |
| androidx.core-ktx | 1.17.0 | same |
| androidx.lifecycle | 2.10.0 | same |
| androidx.activity-compose | 1.12.4 | same |
| Ktor | 3.5.2 | in use since M1; engines OkHttp (Android/JVM), Darwin (iOS) |
| kotlinx-coroutines | 1.11.0 | |
| kotlinx-serialization | 1.11.0 | |
| kotlinx-datetime | 0.8.0 | |
| Room | 2.8.4 | from M3 (SQLDelight until the technical-debt round); KSP 2.3.11, sqlite-bundled 2.6.1 |
| SKIE | 0.10.14 | from the first Mac build |

### Three constraints worth knowing

**AGP 9 brings its own Kotlin.** The plugin
`org.jetbrains.kotlin.android` has been actively rejected since AGP 9.0 and
must be removed. `org.jetbrains.kotlin.plugin.compose` is still needed,
though.

**KMP modules need their own plugin.** `com.android.library` has been
incompatible with `org.jetbrains.kotlin.multiplatform` since AGP 9.0.
Instead, `com.android.kotlin.multiplatform.library`, with the Android
configuration moving into an `androidLibrary { }` block **inside**
`kotlin { }` — there's no top-level `android { }` anymore.

**compileSdk 37.** The current androidx line (Compose BOM, core-ktx,
lifecycle 2.11 and with it lifecycle-viewmodel-navigation3) requires
compileSdk 37. Until Platform 37 shipped through the SDK Manager these were
held back one step together; they now move together again.

### What can actually be checked without a Mac

This document's original assumption — that Apple targets need macOS — is
wrong for *compiling* and right only for *linking*. The difference matters,
because it determines how much iOS code gets written blind:

| Step | on Linux | checks what |
|---|---|---|
| `compileKotlinIosSimulatorArm64` | **runs** | `iosMain` against the real cinterop bindings of CoreLocation, Foundation, UIKit |
| `linkDebugFrameworkIosSimulatorArm64` | **SKIPPED** | — needs Apple's linker |
| Objective-C header | not produced | — consequence of the above |
| `swiftc -parse` over `iosApp/` | only with Swift installed | syntax, **not** types |
| Xcode build, CarPlay simulator | impossible | everything else |

Practical consequence: `shared/src/iosMain` is **no longer a blind spot**.
Wrong property names on `CLLocation`, wrong delegate signatures, and
missing `actual` declarations show up on this machine. What stays blind is
only the Swift side and everything that depends on the shape of the
generated header — `.shared` for Kotlin `object`s, `operator_` instead of
`operator`, the Swift names of Kotlin `enum`s.

That's why the Apple targets are configured in `shared/build.gradle.kts` on
**every** host. The price is the Kotlin/Native distribution in `~/.konan`
(a good 1 GB, downloaded once); the payoff is that the iOS part of the
shared module gets seen by a compiler at all.

### A JVM target in the shared module

`shared` declares a plain `jvm()` target alongside Android and iOS. It's
never shipped; it exists so the shared logic can be tested on a development
machine without an Android device and without an emulator:

```bash
./gradlew :shared:jvmTest
```

---

## 10. What comes next

Milestones, planned UI, and open points have their own file:
**[ROADMAP.md](ROADMAP.md)**. This one describes how the thing is built,
that one what still gets built and why not yet.
