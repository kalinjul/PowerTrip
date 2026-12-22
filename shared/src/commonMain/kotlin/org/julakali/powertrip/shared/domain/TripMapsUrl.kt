package org.julakali.powertrip.shared.domain

/** The whole trip for another navigation app. The origin stays "my location": Maps only previews a fixed one. */
fun TripPlan.mapsUrl(app: NavigationApp = NavigationApp.GOOGLE_MAPS): String =
    MapsHandoff.handoffUrl(app = app, destination = destination.position, waypoints = stops.map { it.site.position })
