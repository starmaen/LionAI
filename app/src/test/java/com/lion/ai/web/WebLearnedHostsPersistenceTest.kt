package com.lion.ai.web

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LION-LEARN-PERSIST: اختبار دورة تخزين النطاقات المتعلَّمة وتعادها بعد «إعادة تشغيل».
 * الجسر يعمل مفرداً عبر العملية كلها، فكان التعلم (تحويل صفحة المستخدم www ← chat وأمثالها)
 * يُنسى بعد إعادة التشغيل فتفشل الروابط المستعادة. هنا نحاكي ربط المضيف نفسه:
 * حفظ JSON واحد في prefs (نفس آلية web_chat_url_*) وقراءته كسولياً عند أول وصول.
 */
class WebLearnedHostsPersistenceTest {

    /** نفس ربط AndroidWebSessionHost: تخزين JSON واحد وخدمته من SharedPreferences. */
    private fun wire(prefs: SharedPreferences) {
        WebSiteAdapter.wirePersistence(
            store = { learned ->
                val o = JSONObject()
                learned.forEach { (id, hosts) -> o.put(id, JSONArray(hosts.toList())) }
                prefs.edit().putString("web_learned_hosts", o.toString()).apply()
            },
            loader = {
                val raw = prefs.getString("web_learned_hosts", null).orEmpty()
                if (raw.isBlank()) emptyMap()
                else runCatching {
                    val o = JSONObject(raw)
                    val out = linkedMapOf<String, Set<String>>()
                    o.keys().forEach { id ->
                        val a = o.optJSONArray(id) ?: return@forEach
                        val hosts = (0 until a.length())
                            .mapNotNull { i -> a.optString(i).trim().takeIf { it.isNotEmpty() } }
                            .toSet()
                        if (hosts.isNotEmpty()) out[id] = hosts
                    }
                    out.toMap()
                }.getOrDefault(emptyMap())
            }
        )
    }

    @Test fun learnedHostsSurviveARestartViaInjectedStore() {
        try {
            val prefs = com.lion.ai.FakePrefs()
            wire(prefs)
            // تعلم بتنسيق يحتاج تطبيعاً (مسافات وحروف كبيرة) كما يأتي من عنوان صفحة حقيقي.
            WebSiteAdapter.learn("web_persist-test", "  Chat.Example.COM ")
            val saved = prefs.getString("web_learned_hosts", null)
            assertTrue("يُخزَّن التعلم فوراً", saved.orEmpty().contains("chat.example.com"))

            // «إعادة تشغيل»: تصفير الذاكرة، ثم إعادة الربط بالرافع وحده (كما عند بدء العملية).
            WebSiteAdapter.resetLearnedForTest()
            wire(prefs)
            assertEquals(setOf("chat.example.com"), WebSiteAdapter.learnedFor("web_persist-test"))

            // والنطاق المستعاد يقبل الروابط فعلاً على محوّل صفحة المستخدم.
            val adapter = WebSiteAdapter(
                id = "web_persist-test", url = "https://learn.example.com/chat",
                hosts = setOf("learn.example.com"), input = "", send = "", answer = "", stop = "", complete = ""
            )
            assertTrue(adapter.accepts("https://chat.example.com/chat/1"))
            assertFalse(adapter.accepts("http://chat.example.com/chat/1"))
        } finally {
            WebSiteAdapter.resetLearnedForTest()
        }
    }

    @Test fun withoutInjectedStoreLearningStaysMemoryOnly() {
        try {
            WebSiteAdapter.resetLearnedForTest()
            WebSiteAdapter.learn("web_persist-bare", "bare.example.com")
            assertEquals(setOf("bare.example.com"), WebSiteAdapter.learnedFor("web_persist-bare"))
            assertNull(WebSiteAdapter.persistence)
        } finally {
            WebSiteAdapter.resetLearnedForTest()
        }
    }

    @Test fun corruptedStoredJsonRestoresNothingAndKeepsBridgeAlive() {
        try {
            val prefs = com.lion.ai.FakePrefs()
            prefs.edit().putString("web_learned_hosts", "{not-json").apply()
            wire(prefs)
            assertEquals(emptySet<String>(), WebSiteAdapter.learnedFor("web_any"))
            // والتعلم الجديد بعد الفشل يعمل كما هو (الحفظ لا يُلغى التعلم في الذاكرة).
            WebSiteAdapter.learn("web_any", "after.example.com")
            assertEquals(setOf("after.example.com"), WebSiteAdapter.learnedFor("web_any"))
        } finally {
            WebSiteAdapter.resetLearnedForTest()
        }
    }

    @Test fun genericFallbackSelectorsSurviveInBuiltAdapters() {
        // LION-CHAT-KEEP-4: المحددات العامة الاحتياطية المضافة تبقى مدموجة بمحددات كل موقع.
        assertTrue(requireNotNull(WebSiteAdapters.get("zai_web")).answer.contains("[class*='markdown']"))
        assertTrue(requireNotNull(WebSiteAdapters.get("claude_web")).answer.contains("[class*='claude-response']"))
        assertTrue(requireNotNull(WebSiteAdapters.get("meta_web")).answer.contains("[class*='assistant']"))
        assertTrue(requireNotNull(WebSiteAdapters.get("perplexity_web")).answer.contains("[class*='markdown']"))
        // والمواقع الحساسة لم تتسع بلا قصد: بلا التقاط احتياطي بنص الصفحة كما كان.
        assertFalse(requireNotNull(WebSiteAdapters.get("deepseek_web")).fallback)
        assertFalse(requireNotNull(WebSiteAdapters.get("mistral_web")).fallback)
    }
}
