package com.lion.ai.agent
/** زمن جولات المزود وتنفيذ الأدوات في مهمة واحدة، ويُلخَّص في التقرير الأخير لمعرفة أين يذهب الوقت. */
internal class RoundStats {
    private val providerMs = mutableListOf<Long>()
    private var toolsMs = 0L

    fun addProvider(ms: Long) {
        if (ms >= 0) providerMs.add(ms)
    }

    fun addTools(ms: Long) {
        if (ms > 0) toolsMs += ms
    }

    suspend fun <T> timedProvider(block: suspend () -> T): T {
        val start = System.currentTimeMillis()
        try {
            return block()
        } finally {
            addProvider(System.currentTimeMillis() - start)
        }
    }

    suspend fun <T> timedTools(block: suspend () -> T): T {
        val start = System.currentTimeMillis()
        try {
            return block()
        } finally {
            addTools(System.currentTimeMillis() - start)
        }
    }

    /** سطر موجز للتقرير؛ null إن كانت جولات المزود أقل من اثنتين (لا معنى للمتوسط). */
    fun summary(): String? {
        if (providerMs.size < 2) return null
        val total = providerMs.sum()
        val slowest = providerMs.maxOrNull() ?: 0L
        val all = total + toolsMs
        val providerPct = if (all > 0) (total * 100 / all).toInt() else 0
        return "${providerMs.size} جولة مزود، المتوسط ${sec(total / providerMs.size)}ث والأبطأ ${sec(slowest)}ث؛ " +
            "المزود $providerPct% والأدوات ${100 - providerPct}% من الوقت"
    }

    private fun sec(ms: Long): String = String.format(java.util.Locale.US, "%.1f", ms / 1000.0)
}
