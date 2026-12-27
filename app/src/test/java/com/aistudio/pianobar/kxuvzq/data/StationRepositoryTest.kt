package com.aistudio.pianobar.kxuvzq.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StationRepositoryTest {

    @Test
    fun defaultStationsEmptyUntilLogin() {
        val stations = StationRepository.defaultStations
        assertTrue(stations.isEmpty())
    }

    @Test
    fun customStationCreation() {
        val custom = StationRepository.createCustomStation("Miles Davis Radio", "Miles Davis", "Jazz")
        assertEquals("Miles Davis Radio", custom.name)
        assertTrue(custom.isCustom)
    }
}
