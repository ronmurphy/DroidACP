package com.droidacp.core

import com.droidacp.core.acp.PlasmaCache
import com.droidacp.core.acp.PlasmaTab
import com.droidacp.core.people.CacheMeter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Protocol 26: each Claude tab's prompt cache, and the meter on its person's bar. */
class CacheMeterTest {
    private fun json(s: String) = Json.parseToJsonElement(s).jsonObject
    private val min = 60_000L

    @Test
    fun eachTabsCacheIsRead() {
        val tabs = PlasmaTab.parseAll(
            json(
                """{"tabs": [
                {"sessionId": "a", "cache": {"coldAt": 1764745200000, "ttl": 3600, "tokens": 182000}},
                {"sessionId": "b"},
                {"sessionId": "c", "cache": {"ttl": 300}}
            ]}""",
            ),
        )!!
        assertEquals(PlasmaCache(1764745200000, 3600, 182000), tabs[0].cache)
        assertNull(tabs[1].cache, "left out: another agent, no request yet, or compacted")
        assertNull(tabs[2].cache, "no coldAt, nothing to count down from")
    }

    @Test
    fun blocksOfTenMinutesGoDarkAsTimePasses() {
        val cache = PlasmaCache(coldAt = 100 * min, ttl = 3600, tokens = 1)
        assertEquals(CacheMeter(6, false), CacheMeter.of(cache, 40 * min)) // 60 min left
        assertEquals(CacheMeter(6, false), CacheMeter.of(cache, 40 * min + 1))
        assertEquals(CacheMeter(5, false), CacheMeter.of(cache, 50 * min)) // 50 left
        assertEquals(CacheMeter(1, false), CacheMeter.of(cache, 92 * min)) // 8 left
        assertEquals(CacheMeter(1, false), CacheMeter.of(cache, 100 * min - 1))
        assertEquals(CacheMeter(0, true), CacheMeter.of(cache, 100 * min))
        assertEquals(CacheMeter(0, true), CacheMeter.of(cache, 300 * min))
        assertNull(CacheMeter.of(null, 0))
    }

    @Test
    fun aShortCacheShowsOnlyItsBlocks() {
        // An API key's 5 minutes: one block, never six.
        assertEquals(CacheMeter(1, false), CacheMeter.of(PlasmaCache(5 * min, 300, 1), 0))
    }

    @Test
    fun theMeterWakesWhenTheNextBlockGoesDark() {
        val cache = PlasmaCache(coldAt = 100 * min, ttl = 3600, tokens = 1)
        assertEquals(10 * min, CacheMeter.nextChange(cache, 40 * min))
        assertEquals(2 * min, CacheMeter.nextChange(cache, 48 * min))
        assertEquals(8 * min, CacheMeter.nextChange(cache, 92 * min))
        assertNull(CacheMeter.nextChange(cache, 100 * min), "cold stays cold")
        // Waking then, it's a block fewer.
        assertEquals(CacheMeter(5, false), CacheMeter.of(cache, 48 * min + 2 * min))
    }
}
