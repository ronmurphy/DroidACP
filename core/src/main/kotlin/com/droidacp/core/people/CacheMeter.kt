package com.droidacp.core.people

import com.droidacp.core.acp.PlasmaCache

/**
 * The prompt-cache meter on a person's bar (protocol 26), drawn as PlasmaLLM's window draws it:
 * the bar's top row as [BLOCKS] blocks of 10 minutes, the spent ones dark, and once the cache is
 * cold the row iced with frost above it. [lit] is how many blocks still show the agent's colours.
 */
data class CacheMeter(val lit: Int, val cold: Boolean) {
    companion object {
        const val BLOCKS = 6
        const val BLOCK_MS = 10 * 60_000L

        /** Spent blocks, the gaps between blocks, the iced row and its frost (PlasmaLLM's colours). */
        const val SPENT = 0x3e3e46
        const val GAP = 0x26262c
        const val ICE = 0xc8e6ff
        const val FROST = 0x6fb7ec

        /** Frost sparkles' centres: x in the bar's 20 inner pixels, and how far above the meter's row. */
        val FROST_X = listOf(3, 10, 17)
        const val FROST_ABOVE = 3

        /** The meter at [now] (ms since the epoch); null without a cache to show. */
        fun of(cache: PlasmaCache?, now: Long): CacheMeter? {
            cache ?: return null
            val left = cache.coldAt - now
            if (left <= 0) return CacheMeter(0, cold = true)
            return CacheMeter(minOf(BLOCKS.toLong(), (left + BLOCK_MS - 1) / BLOCK_MS).toInt(), cold = false)
        }

        /** How long from [now] until the meter changes, or null when it no longer will. */
        fun nextChange(cache: PlasmaCache?, now: Long): Long? {
            cache ?: return null
            val left = cache.coldAt - now
            if (left <= 0) return null
            // A block goes dark when the time left drops to a multiple of 10 minutes.
            val past = left % BLOCK_MS
            return if (past == 0L) BLOCK_MS else past
        }
    }
}
