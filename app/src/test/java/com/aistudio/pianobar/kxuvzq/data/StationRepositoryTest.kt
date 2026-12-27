package com.aistudio.pianobar.kxuvzq.data

import org.junit.Assert.assertTrue
import org.junit.Test

class StationRepositoryTest {

    @Test
    fun defaultStationsEmptyUntilLogin() {
        val stations = StationRepository.defaultStations
        assertTrue(stations.isEmpty())
    }
}
