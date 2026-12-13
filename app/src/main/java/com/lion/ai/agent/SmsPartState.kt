package com.lion.ai.agent

/** Durable, order-independent state for callbacks belonging to one multipart SMS. */
data class SmsPartState(val sent: String, val delivered: String) {
    companion object {
        fun initial(parts: Int): SmsPartState {
            require(parts > 0)
            return SmsPartState("0".repeat(parts), "0".repeat(parts))
        }
    }

    // 0 = unknown, 1 = success, 2 = failure. A failure is never overwritten by a later callback.
    fun record(index: Int, delivery: Boolean, success: Boolean): SmsPartState {
        if (index !in sent.indices || delivered.length != sent.length) return this
        val old = if (delivery) delivered else sent
        val value = if (old[index] == '2' || !success) '2' else '1'
        val updated = old.substring(0, index) + value + old.substring(index + 1)
        return if (delivery) copy(delivered = updated) else copy(sent = updated)
    }

    fun status(): String = when {
        '2' in sent -> LogStatus.FAILED
        '2' in delivered -> LogStatus.DELIVERY_FAILED
        delivered.all { it == '1' } && sent.all { it == '1' } -> LogStatus.DELIVERED
        sent.all { it == '1' } -> LogStatus.SENT
        else -> LogStatus.SENDING
    }
}
