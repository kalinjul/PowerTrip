package org.julakali.powertrip.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class ChargeNowReachTest {

    @Test
    fun `the reach is a share of the section`() {
        assertEquals(30.0, chargeNowReachKm(sectionKm = 200.0, remainingKm = 180.0))
    }

    @Test
    fun `a short section still reaches 10 km and a long one no further than 40`() {
        assertEquals(10.0, chargeNowReachKm(sectionKm = 60.0, remainingKm = 50.0))
        assertEquals(40.0, chargeNowReachKm(sectionKm = 400.0, remainingKm = 400.0))
    }

    @Test
    fun `the reach never passes the middle of what is left to the next stop`() {
        assertEquals(15.0, chargeNowReachKm(sectionKm = 200.0, remainingKm = 30.0))
        assertEquals(5.0, chargeNowReachKm(sectionKm = 60.0, remainingKm = 10.0))
    }

    @Test
    fun `close to the stop the reach stays 5 km or what is left of them`() {
        assertEquals(5.0, chargeNowReachKm(sectionKm = 200.0, remainingKm = 6.0))
        assertEquals(2.0, chargeNowReachKm(sectionKm = 200.0, remainingKm = 2.0))
    }
}
