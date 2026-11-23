package com.lion.ai.core
/**
 * ضغط مخرج قراءة قديم بلا فقدان خريطة الأدلة: بدل أول سطرين فقط، نُبقي ترويسة النطاق ومعها بنية الملف
 * (الأسطر التي تُعرّف فئات ودوال، برقم كل سطر) فيستطيع المزود أن يحيل «ملف:سطر» ويعرف أين يعيد القراءة
 * دون أن يضيع التحليل أو يضطر لإعادة قراءة الملف كله.
 */
internal object EvidenceDigest {
    private const val MIN_NUMBERED = 20
    private const val MAX_ENTRIES = 30
    private const val MAX_LINE = 110
    private val NUMBERED = Regex("^(\\d{1,6}): (.*)$")
    private val DECL = Regex(
        "^\\s*(?:(?:public|private|protected|internal|open|abstract|override|suspend|static|final|export|default|async|" +
            "data|sealed|enum|inline)\\s+)*(?:class|interface|object|fun|function|def|func|struct|trait|impl|type)\\b"
    )
    private const val MARK = " … [مخرج قديم مضغوط توفيراً للسياق]"

    /** نص الدور المضغوط: كما كان (أول سطرين) إن لم يكن المخرج قراءة مرقّمة، وإلا مع بنية الملف. */
    fun compress(content: String): String {
        val lines = content.lines()
        val head = lines.take(2).joinToString(" ").take(200)
        val numbered = lines.mapNotNull { NUMBERED.find(it) }
        if (numbered.size < MIN_NUMBERED) return head + MARK
        val range = lines.firstOrNull { it.contains("(الأسطر") && !head.contains(it.take(60)) }?.trim()?.take(160)
        val skeleton = numbered
            .filter { DECL.containsMatchIn(it.groupValues[2]) }
            .take(MAX_ENTRIES)
            .joinToString("\n") { it.groupValues[1] + ": " + it.groupValues[2].trim().take(MAX_LINE) }
        if (skeleton.isBlank()) return head + MARK
        return head + (if (range != null) "\n$range" else "") +
            "\n[بنية الملف المحفوظة — السطر: التصريح]\n" + skeleton + "\n…" + MARK.trim()
    }
}
