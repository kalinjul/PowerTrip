package org.julakali.powertrip.uitests

import org.julakali.powertrip.android.phone.withMapCredits
import org.julakali.powertrip.shared.domain.DataSource
import org.julakali.powertrip.shared.domain.Dataset
import org.julakali.powertrip.shared.domain.DatasetKind
import org.junit.Assert.assertEquals
import org.junit.Test

class MapCreditsTest {

    @Test
    fun `the map's makers are credited even when the backend names no source`() {
        val credited = emptyList<DataSource>().withMapCredits()

        assertEquals(listOf("OpenStreetMap", "OpenMapTiles", "OpenFreeMap"), credited.map { it.name })
        assertEquals("ODbL 1.0", credited.first().datasets.single().license?.name)
    }

    @Test
    fun `openstreetmap from the backend gets the map added, not a second entry`() {
        val osm = DataSource("osm", "OpenStreetMap", null, listOf(Dataset(DatasetKind.ROUTING, null, null)))

        val credited = listOf(osm).withMapCredits()

        assertEquals(listOf("osm", "openmaptiles", "openfreemap"), credited.map { it.id })
        assertEquals(listOf(DatasetKind.ROUTING, DatasetKind.MAP), credited.first().datasets.map { it.kind })
    }
}
