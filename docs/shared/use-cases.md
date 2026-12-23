# Use cases

Business logic lives in `org.julakali.powertrip.shared.domain.usecases`,
as `Interactor` (a one-shot action) or `SubjectInteractor` (an observer,
`XObserver`). They are Koin factories in `chargeStopsModule()`; ViewModels
only wire them up, and Swift goes through the bridges in `iosMain`. An
observer reads from a repository; a `Refresh…Interactor` only refills that
repository. The pattern and its rules are in the `interactors` skill.

```kotlin
// Charging sites
class ChargeStopsObserver : SubjectInteractor<Params, ChargeStops?>      // the corridor list: iOS only, being phased out (#152, #153)
class RefreshChargeStopsInteractor : Interactor<Params, Unit>
class MapChargersObserver : SubjectInteractor<Params, List<MapCharger>>  // phone map, with live availability
class RefreshMapChargersInteractor : Interactor<Params, Unit>
class RefreshChargerAvailabilityInteractor : Interactor<Params, Unit>
class ChargeNowObserver : SubjectInteractor<Params, ChargeNowResult?>    // best 3 with a free point, nearest first, each with its live availability; Params.along: what lies ahead on that route, the driver's networks first, other networks only when none of those is free within reach of Params.stops
class RefreshChargeNowInteractor : Interactor<Params, Unit>             // sites and live state, around a position or ahead on Params.along; there also every network within reach when the driver's have nothing free in it; the driver's networks are not asked for when Params.chargers brings the trip plan's
class RouteToChargerInteractor : Interactor<Params, Route?>                // the road to a picked charger, no sites searched

// Trips
class DestinationSearchObserver : SubjectInteractor<Params, DestinationSearch>
class PlanTripInteractor : Interactor<Params, TripPlanResult?>              // sets destination, planned trip and its start; null without a start or a fix; Params.allNetworks sticks while the same destination is planned again
class ReplanWithArrivalSocInteractor : Interactor<Params, TripPlanResult?>  // stores the level, re-plans the planned trip
class CommitTripInteractor : Interactor<Params, CommittedTrip>             // "An Maps senden" makes the plan the active route
class ReplanCommittedTripInteractor : Interactor<Params, TripPlanResult?>  // plans the active route anew and commits it; a trip planned with all networks keeps them
class DismissPlannedTripInteractor : Interactor<Unit, Unit>
class EndTripInteractor : Interactor<Unit, Unit>
class RestoreTripInteractor : Interactor<CommittedTrip, Unit>              // "Undo" after ending: the trip is active again as it was
class RefreshTripSitesInteractor : Interactor<Unit, Unit>                  // refills the store along the trips' routes, gives the stops its sites, marks the ones it lacks

// Garage and catalog
class GarageObserver : SubjectInteractor<Params, Garage>
class VehiclePresetsObserver : SubjectInteractor<Params, List<VehiclePreset>>  // catalog minus the garage, filtered by name
class SelectVehicleInteractor : Interactor<Params, Unit>
class RemoveVehicleInteractor : Interactor<Params, Unit>
class RefreshVehicleCatalogInteractor : Interactor<Unit, Unit>    // also brings uncustomized catalog cars up to date
class RestoreCatalogValuesInteractor : Interactor<Unit, Unit>     // drops the driver's changes to the selected catalog car
class ResetVehicleValueInteractor : Interactor<Params, Unit>      // puts one value of it back on the catalog's

// Start-up
class StartAppInteractor : Interactor<Unit, Unit>                 // prune the site cache, restore the trip and its sites, refresh networks and catalog
class RefreshNetworksInteractor : Interactor<Unit, Unit>
```

The list is an overview, not complete; the settings writes
(`Update…Interactor`), `SetChargeModeInteractor` and `SetNavigationAppInteractor` sit in the same package.
