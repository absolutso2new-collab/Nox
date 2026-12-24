package com.bitchat.android.ui.globe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflinePlaceIndexTest {

    @Test
    fun `finds major Russian cities and aliases offline`() {
        val spb = OfflinePlaceIndex.search("спб", emptyList())
        assertTrue(spb.any { it.name == "Санкт-Петербург" })

        val ekb = OfflinePlaceIndex.search("екб", emptyList())
        assertTrue(ekb.any { it.name == "Екатеринбург" })

        val moscow = OfflinePlaceIndex.search("моск", emptyList())
        assertEquals("Москва", moscow.first().name)
    }

    @Test
    fun `finds Russian republics and normalizes yo to e`() {
        val tatarstan = OfflinePlaceIndex.search("татарстан", emptyList())
        assertTrue(tatarstan.any { it.name.contains("Татарстан") })

        val dagestan = OfflinePlaceIndex.search("дагестан", emptyList())
        assertTrue(dagestan.any { it.name.contains("Дагестан") })

        val orel = OfflinePlaceIndex.search("орел", emptyList())
        assertTrue(orel.any { it.name == "Орёл" })
    }

    @Test
    fun `ignores short single character queries`() {
        assertTrue(OfflinePlaceIndex.search("м", emptyList()).isEmpty())
        assertTrue(OfflinePlaceIndex.search("   ", emptyList()).isEmpty())
    }
}
