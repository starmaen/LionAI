package com.lion.ai.agent

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.lion.ai.tools.AiTools
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths


@RunWith(AndroidJUnit4::class)
class RAGAnalysisTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun testRAGAnalysisWithLongDocument() {
        val longDocument = "This is a long document for RAG analysis."
        val result = AiTools.ragAnalysis(longDocument)
        assertNotNull(result, "RAG analysis should return a result")
    }

    @Test
    fun testAnalysisGroundingWithContext() {
        val context = JSONObject().put("question", "What is the capital of Saudi Arabia?")
        val result = AiTools.analysisGrounding(context)
        assertNotNull(result, "Analysis grounding should return a result")
    }

    @Test
    fun testRAGChunking() {
        val testFilePath = "${context.getExternalFilesDir(null)}/test_file.txt"
        try {
            Files.write(Paths.get(testFilePath), "This is a test file for chunking.".toByteArray())
            val chunks = AiTools.chunkLargeFile(testFilePath)
            assertNotNull(chunks, "Chunking should return chunks")
            assert(chunks.size > 0, "Should have at least one chunk")
        } finally {
            Files.deleteIfExists(Paths.get(testFilePath))
        }
    }
}