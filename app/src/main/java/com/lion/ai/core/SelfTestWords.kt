package com.lion.ai.core

object SelfTestWords {
    /** Returns the number of words separated by spaces.
     *  Empty string or only spaces returns 0.
     */
    fun countWords(text: String): Int {
        return text.trim().split(" ").filter { it.isNotEmpty() }.size
    }
}
