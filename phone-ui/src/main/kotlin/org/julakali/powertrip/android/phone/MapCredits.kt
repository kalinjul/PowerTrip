package org.julakali.powertrip.android.phone

import org.julakali.powertrip.shared.domain.DataSource
import org.julakali.powertrip.shared.domain.Dataset
import org.julakali.powertrip.shared.domain.DatasetKind
import org.julakali.powertrip.shared.domain.License

private const val OSM_ID = "osm"

private val OSM_MAP = Dataset(
    DatasetKind.MAP,
    url = null,
    license = License("ODbL 1.0", "https://opendatacommons.org/licenses/odbl/1-0/"),
)

// The schema's licence asks for this credit; OpenFreeMap's own is a courtesy to the host.
private val TILE_SOURCES = listOf(
    DataSource(
        id = "openmaptiles",
        name = "OpenMapTiles",
        url = "https://openmaptiles.org/",
        datasets = listOf(
            Dataset(DatasetKind.MAP, url = null, license = License("BSD 3-Clause + CC BY 4.0", "https://github.com/openmaptiles/openmaptiles/blob/master/LICENSE.md")),
        ),
    ),
    DataSource(
        id = "openfreemap",
        name = "OpenFreeMap",
        url = "https://openfreemap.org/",
        datasets = listOf(Dataset(DatasetKind.MAP, url = null, license = null)),
    ),
)

/**
 * The backend's sources plus what the map itself is made of. The app fetches
 * its tiles without the backend, so only it can credit them.
 */
fun List<DataSource>.withMapCredits(): List<DataSource> {
    val osm = firstOrNull { it.id == OSM_ID }
    val withOsm = if (osm != null) {
        map { if (it === osm) it.copy(datasets = it.datasets + OSM_MAP) else it }
    } else {
        this + DataSource(OSM_ID, "OpenStreetMap", "https://www.openstreetmap.org/copyright", listOf(OSM_MAP))
    }
    return withOsm + TILE_SOURCES
}
