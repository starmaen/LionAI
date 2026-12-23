package com.lion.ai.web

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveNewsFixTest {
    private fun rss(title: String, desc: String = "") =
        "<rss><item><title>$title</title><link>https://e.com/a</link><description>$desc</description></item></rss>"

    @Test fun slowFeedDoesNotDropTheOthers() {
        runBlocking {
            val items = WebNews.fetchFeeds(listOf("A" to "fast", "B" to "slow"), 800L) {
                if (it == "slow") Thread.sleep(3_000)
                rss(it)
            }
            assertEquals(listOf("fast"), items.map { it.title })
        }
    }

    @Test fun encodedHtmlIsRemovedFromSnippets() {
        val xml = rss("عنوان", "&lt;a href=\"https://x\"&gt;نص&lt;/a&gt;")
        assertFalse(WebNews.parseRss(xml, "A").single().summary.contains("href"))
        assertFalse(SearchResilience.parseRss(xml.replace("عنوان", "عنوان طويل")).single().snippet.contains("href"))
    }

    @Test fun topicWordSurvivesSpecificSearch() {
        val q = WebNews.topicQuery("سوريا", WebNews.Topic.BUSINESS, true)
        assertTrue(q.contains("سوريا") && q.contains("اقتصاد"))
    }

    @Test fun newsFromOneHostIsNotCappedAtTwo() {
        val news = (1..6).map {
            WebSource("خبر $it", "https://news.google.com/$it", "منذ ساعة · Feed${it % 3}", origin = "news")
        }
        assertEquals(6, WebGrounding.rank(news).size)
    }
}
