package com.lion.ai.core

import android.content.Context
import com.lion.ai.agent.ProviderInfo
import com.lion.ai.agent.ProviderGroup

object WebProviders {
    fun registerAIFreeForever(context: Context) {
        val provider = ProviderInfo(
            id = "aifreeforever_haiku",
            name = "Claude Haiku 5.5 (AIFreeForever)",
            group = ProviderGroup.WEB,
            url = "https://aifreeforever.com",
            icon = "assets/icons/claude.png",
            features = listOf("text", "skills", "image_generation"),
            defaultEndpoint = "https://aifreeforever.com/chat",
            apiKeyRequired = false
        )
        ProviderRegistry.add(provider)
    }
}
