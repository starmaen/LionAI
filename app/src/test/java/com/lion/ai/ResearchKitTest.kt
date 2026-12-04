package com.lion.ai

import com.lion.ai.web.ResearchKit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * اختبارات حزمة البحث المعرفي — كل المحلّلات نقية فتُختبر على JVM بلا شبكة.
 * النماذج هنا مختصرة من شكل الاستجابات الحقيقية لكل واجهة (arXiv Atom، وSemantic Scholar،
 * وCrossref، وOpen Library، وWikidata).
 */
class ResearchKitTest {

    @Test
    fun arxivAtomParsesEntries() {
        val atom = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <id>http://arxiv.org/abs/1706.03762v7</id>
                <title type="html">Attention Is All You <b>Need</b></title>
                <summary>  The dominant sequence
                  transduction models are based on RNNs.  </summary>
                <published>2017-06-12T17:57:34Z</published>
                <author><name>Vaswani</name></author>
                <author><name>Shazeer</name></author>
              </entry>
            </feed>
        """.trimIndent()
        val hits = ResearchKit.parseArxiv(atom, 5)
        assertEquals(1, hits.size)
        val hit = hits[0]
        assertEquals("Attention Is All You Need", hit.title)
        assertEquals("2017", hit.year)
        assertEquals("Vaswani, Shazeer", hit.authors)
        assertTrue(hit.snippet.startsWith("The dominant sequence"))
        assertTrue(hit.url.contains("arxiv.org/abs/1706.03762"))
        assertEquals("arXiv", hit.source)
    }

    @Test
    fun arxivAtomWithoutEntriesReturnsEmpty() {
        assertTrue(ResearchKit.parseArxiv("<feed></feed>", 5).isEmpty())
    }

    @Test
    fun scholarJsonParsesPapers() {
        val json = """
            {"data":[
              {"title":"Language Models are Few-Shot Learners","year":"2020",
               "authors":[{"name":"Brown"},{"name":"Kaplan"}],
               "url":"https://semanticscholar.org/paper/1",
               "abstract":"GPT-3 shows that large language models...",
               "externalIds":{"DOI":"10.1234/gpt3"}}
            ]}
        """.trimIndent()
        val hits = ResearchKit.parseScholar(json, 5)
        assertEquals(1, hits.size)
        assertEquals("Language Models are Few-Shot Learners", hits[0].title)
        assertEquals("Brown, Kaplan", hits[0].authors)
        assertEquals("2020", hits[0].year)
        assertTrue(hits[0].snippet.contains("GPT-3"))
        assertEquals("Semantic Scholar", hits[0].source)
    }

    @Test
    fun scholarMissingUrlFallsBackToDoi() {
        val json = """
            {"data":[{"title":"A Paper","externalIds":{"DOI":"10.5555/x"},"url":""}]}
        """.trimIndent()
        val hit = ResearchKit.parseScholar(json, 1)[0]
        assertEquals("https://doi.org/10.5555/x", hit.url)
    }

    @Test
    fun crossrefJsonParsesWorks() {
        val json = """
            {"status":"ok","message":{"items":[
              {"title":["Deep Residual Learning"],"DOI":"10.1109/CVPR.2016.90",
               "author":[{"given":"Kaiming","family":"He"},{"given":"Xiangyu","family":"Zhang"}],
               "issued":{"date-parts":[[2015,12]]}}
            ]}}
        """.trimIndent()
        val hits = ResearchKit.parseCrossref(json, 5)
        assertEquals(1, hits.size)
        assertEquals("Deep Residual Learning", hits[0].title)
        assertEquals("https://doi.org/10.1109/CVPR.2016.90", hits[0].url)
        assertEquals("Kaiming He, Xiangyu Zhang", hits[0].authors)
        assertEquals("2015", hits[0].year)
    }

    @Test
    fun crossrefJatsAbstractIsStripped() {
        val json = """
            {"message":{"items":[
              {"title":["With Abstract"],"DOI":"10.1/x",
               "abstract":"<jats:p>We propose <jats:italic>deep</jats:italic> nets.</jats:p>"}
            ]}}
        """.trimIndent()
        val hit = ResearchKit.parseCrossref(json, 1)[0]
        assertEquals("We propose deep nets.", hit.snippet)
    }

    @Test
    fun crossrefWithoutDoiIsSkipped() {
        val json = """
            {"message":{"items":[{"title":["No DOI here"],"DOI":""}]}}
        """.trimIndent()
        assertTrue(ResearchKit.parseCrossref(json, 5).isEmpty())
    }

    @Test
    fun booksJsonParsesDocs() {
        val json = """
            {"numFound":100,"docs":[
              {"title":"الأصول الثلاثة","author_name":["ابن باز"],"first_publish_year":1980,
               "key":"/works/OL123W"}
            ]}
        """.trimIndent()
        val hits = ResearchKit.parseBooks(json, 5)
        assertEquals(1, hits.size)
        assertEquals("الأصول الثلاثة", hits[0].title)
        assertEquals("ابن باز", hits[0].authors)
        assertEquals("1980", hits[0].year)
        assertEquals("https://openlibrary.org/works/OL123W", hits[0].url)
    }

    @Test
    fun wikidataJsonParsesEntities() {
        val json = """
            {"search":[
              {"id":"Q36600","label":"أنديز","description":"سلسلة جبال في أمريكا الجنوبية",
               "concepturi":"http://www.wikidata.org/entity/Q36600"}
            ]}
        """.trimIndent()
        val hits = ResearchKit.parseWikidata(json, "ar", 5)
        assertEquals(1, hits.size)
        assertEquals("أنديز", hits[0].title)
        assertTrue(hits[0].snippet.contains("سلسلة جبال"))
        assertEquals("http://www.wikidata.org/entity/Q36600", hits[0].url)
    }

    @Test
    fun academicDetectionArabicAndEnglish() {
        assertTrue(ResearchKit.looksAcademic("اريد ورقه بحثيه عن الشبكات العصبيه"))
        assertTrue(ResearchKit.looksAcademic("حدثني عن دراسات التغير المناخي"))
        assertTrue(ResearchKit.looksAcademic("find papers about transformers arxiv"))
        assertTrue(ResearchKit.looksAcademic("ما هو doi هذا البحث"))
        assertTrue(ResearchKit.looksAcademic("رساله ماجستير في الذكاء الاصطناعي"))
        assertTrue(ResearchKit.looksAcademic("أريد مراجع وكتب عن الفيزياء"))
        assertTrue(ResearchKit.looksAcademic("peer reviewed study about sleep"))
    }

    @Test
    fun nonAcademicDetection() {
        assertTrue(!ResearchKit.looksAcademic("مرحبا كيف حالك"))
        assertTrue(!ResearchKit.looksAcademic("اكتب لي تطبيق اندرويد بسيط"))
        // «بحث» وحدها (بحث في الملفات مثلاً) لا تجعل السؤال أكاديمياً.
        assertTrue(!ResearchKit.looksAcademic("بحث عن كلمة في المشروع"))
    }

    @Test
    fun pickSourcesExplicitOverridesAuto() {
        assertEquals(listOf("books"), ResearchKit.pickSources("BOOKS", "أي نص"))
        assertEquals(listOf("arxiv"), ResearchKit.pickSources(" arxiv ", "أي نص"))
    }

    @Test
    fun pickSourcesAutoAcademicFirst() {
        val academic = ResearchKit.pickSources("auto", "ورقه بحثيه عن الشبكات العصبيه")
        assertEquals(listOf("arxiv", "crossref", "scholar"), academic)
    }

    @Test
    fun pickSourcesAutoGeneralFallsToBooksAndFacts() {
        val general = ResearchKit.pickSources("auto", "ما هي عاصمة اليابان")
        assertEquals(listOf("books", "wikidata", "scholar"), general)
    }

    @Test
    fun renderNumbersHitsAndGroupsBySource() {
        val groups = listOf(
            listOf(
                ResearchKit.Hit("ورقة أولى", "https://arxiv.org/abs/1", "ملخص قصير", "أحمد", "2024", "arXiv"),
                ResearchKit.Hit("ورقة ثانية", "https://arxiv.org/abs/2", "", "", "", "arXiv")
            ),
            listOf(
                ResearchKit.Hit("كتاب", "https://openlibrary.org/OL1", "", "مؤلف", "2010", "Open Library")
            )
        )
        val text = ResearchKit.render("التحولات", groups, 5)
        assertTrue(text.startsWith("🎓 نتائج بحث معرفي عن: التحولات"))
        assertTrue(text.contains("— arXiv —"))
        assertTrue(text.contains("— Open Library —"))
        assertTrue(text.contains("1) ورقة أولى  (2024 · أحمد)"))
        assertTrue(text.contains("2) ورقة ثانية"))
        assertTrue(text.contains("3) كتاب  (2010 · مؤلف)"))
        assertTrue(text.contains("الرابط: https://arxiv.org/abs/1"))
    }

    @Test
    fun renderEmptySnippetOmitsLine() {
        val text = ResearchKit.render(
            "سؤال",
            listOf(listOf(ResearchKit.Hit("عنوان", "https://a.b", "", "", "", "Wikidata"))),
            5
        )
        assertTrue(!text.contains("عنوان\n   \n"))
        assertTrue(text.contains("الرابط: https://a.b"))
    }

    @Test
    fun snippetTruncatesLongAbstracts() {
        val long = "كلمة ".repeat(200)
        val s = ResearchKit.snippet(long)
        assertTrue(s.length < 420)
        assertTrue(s.endsWith("…"))
    }

    @Test
    fun firstTagHandlesAttributesAndMissing() {
        val body = "<title type=\"html\">Hi</title><other>x</other>"
        assertEquals("Hi", ResearchKit.firstTag(body, "title"))
        assertEquals("", ResearchKit.firstTag(body, "missing"))
    }

    @Test
    fun xmlTextStripsTagsAndEntities() {
        assertEquals("A < B & C 'x'", ResearchKit.xmlText("<i>A</i> &lt; B &amp; C &#x27;x&#x27;"))
    }

    @Test
    fun urlsAreWellFormed() {
        val q = "attention is all you need"
        assertTrue(ResearchKit.arxivUrl(q, 5).startsWith("https://export.arxiv.org/api/query?search_query=all%3A"))
        assertTrue(ResearchKit.scholarUrl(q, 3).contains("api.semanticscholar.org/graph/v1/paper/search"))
        assertTrue(ResearchKit.crossrefUrl(q, 4).contains("api.crossref.org/works"))
        assertTrue(ResearchKit.booksUrl(q, 4).contains("openlibrary.org/search.json"))
        assertTrue(ResearchKit.wikidataUrl("أنديز", "ar", 4).contains("wbsearchentities"))
        assertTrue(ResearchKit.wikidataUrl("أنديز", "ar", 4).contains("language=ar"))
    }
}
