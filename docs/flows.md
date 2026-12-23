# Flows

How the app decides, one diagram per flow. The code is the authority; a
diagram that disagrees with it is wrong and gets fixed in the same change
that made it wrong.

## Charge now

`ChargeNowViewModel`, `ChargeNowObserver`, `RefreshChargeNowInteractor`,
`ChargeNowRanker`, `ChargeNowArea.kt`.

```mermaid
flowchart TD
    open([Charge now opened]) --> trip{Committed trip<br/>and opened while driving?}

    trip -- no --> around[Fetch the driver's networks<br/>15 km around the position<br/>AC mode: every network]
    around --> two{At least 2 of the driver's<br/>networks with a free point?}
    two -- yes --> best[Top 3: nearest of the driver's networks<br/>More nearby: the rest, full ones too]
    two -- no --> relaxed[Top 3: nearest of any stored network<br/>Note: filters were relaxed]

    trip -- yes --> picky{Networks selected<br/>and not AC mode?}
    picky -- no --> any[Next chargers ahead on the route,<br/>any network, in route order]
    picky -- yes --> kept{Trip still has its chargers,<br/>asked for the same networks?}
    kept -- yes --> own[The driver's networks ahead:<br/>the trip's own chargers]
    kept -- "no: app restarted or<br/>networks changed" --> fetchOwn[Fetch the driver's networks<br/>for the next 100 km of route]
    fetchOwn --> own
    own --> live[Fetch free points]
    live --> near{At least 3 of them<br/>within reach?}
    near -- yes --> normal[Within reach: the driver's networks there,<br/>full ones included, in route order<br/>Your networks further along: the rest]
    near -- "no, also when it turns out<br/>while the sheet is open" --> others[Fetch every network<br/>for the part of the route within reach]
    others --> fill[Within reach: the driver's networks there,<br/>filled up to 3 from other networks there,<br/>then from the driver's next ones past the reach<br/>Your networks further along: the rest]
```

**Reach** is 15 % of the section between two stops, at least 10 km and at
most 40 km, and never more than half of what is left to the next stop;
within the last 10 km before the stop it is 5 km, or all that is left. The
trip's start counts as a stop, and so does the destination. Chargers count
when they lie ahead, within 3 km of the route line as the crow flies, and
within 100 km; each group is capped at the nearest 30. A charger that is
out of order is never listed, and neither are the trip's own planned
stops: the trip goes there anyway.

## Planning a trip

`PlanTripInteractor`, `ReplanCommittedTripInteractor`, `TripPlanner`.

```mermaid
flowchart TD
    plan([Plan to a destination]) --> fetch[Fetch route and fast chargers<br/>of the driver's networks, 3 km wide<br/>Stöbermodus or no networks picked: all]
    fetch --> gap{Stops reach<br/>the destination?}
    gap -- yes --> planned([Plan])
    gap -- "no, only the driver's<br/>networks were fetched" --> own[None of your networks has a<br/>charger in reach after km X<br/>+ Plan with all networks]
    gap -- "no, all were fetched" --> none([No fast charger in reach after km X])
    own -- tapped --> all[Fetch every network; another network<br/>is a stop only where the<br/>driver's own can't get through]
    all --> gap2{Stops reach<br/>the destination?}
    gap2 -- yes --> sticky([Plan; re-plans to this destination,<br/>and of the trip once started,<br/>keep all networks])
    gap2 -- no --> none
```

## Driving a trip

`TripNavigationViewModel`, `ReplanCommittedTripInteractor`, `TripPlanner`.

```mermaid
flowchart TD
    start([Trip started]) --> modes[AC mode switches off;<br/>Stöbermodus stays and keeps<br/>re-plans on every network] --> guide[Guide to the next waypoint:<br/>a picked charger first, else the next<br/>planned stop, else the destination]
    guide --> where{Reached}
    where -- destination --> arrived([Arrived: trip ends])
    where -- charger --> rest[Guidance rests,<br/>the stop card shows]
    rest --> go{Continue pressed,<br/>or driven off}
    go --> pickedQ{Was it a<br/>picked charger?}

    pickedQ -- "yes, no trip behind it" --> over([Drive over])
    pickedQ -- "yes, trip behind it" --> carA{Car reports its level, or the<br/>driver typed one in at the stop?}
    carA -- yes --> lvlCar[Plan from that level]
    carA -- no --> lvl80[Plan from 80 %; a snackbar<br/>says so once the plan is there]

    pickedQ -- "no, planned stop" --> carB{Car reports its level, or the<br/>driver typed one in at the stop?}
    carB -- yes --> lvlCar
    carB -- no --> lvlPlan[Plan from the level the plan<br/>charges to at this stop]

    lvlCar --> replan[Plan the rest anew from here]
    lvl80 --> replan
    lvlPlan --> replan
    replan --> ok{Plan came back?}
    ok -- yes --> fresh[New plan replaces the old one,<br/>with the chargers its route came with]
    ok -- no --> old[The old plan's remaining stops stay;<br/>the level planned from is stored all the same]
    fresh --> guide
    old --> guide
```

Ending with the ✕ ends the trip, or only drops a picked charger while one
is driven to first; either can be undone, and undo brings the trip back as
it was, its chargers included.

## Where the battery level comes from

`CarSoCRelay`, `CombinedSoCSource`, `RememberingSoCSource`, `ManualSoCSource`.

```mermaid
flowchart LR
    car[Car, through Android Auto] -- measures --> session[Car session]
    session -- every level --> relay[CarSoCRelay]
    session -- whole percent changes --> stored[(Stored level)]
    typed[Driver types a level] --> stored
    relay --> phone{Phone: car level there?}
    stored --> phone
    phone -- yes --> fromCar[Car's level, reported by car]
    phone -- "no: no session, or<br/>the car won't say" --> manual[Stored level, not reported by car]
```

"Reported by car" is what lets the app skip its assumptions: the arrival
level at a picked charger is only shown then, and a re-plan after a stop
takes the car's level instead of the planned or assumed one.
