package com.lion.ai.tools

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import com.lion.ai.data.FileDelivery
import org.json.JSONObject
import java.io.File
import kotlin.math.max

/**
 * الخطوط العربية المرفقة + أداة `arabic_text` لكتابة نص عربي منسّق (صحيح الاتجاه ومتشابك
 * الحروف) على خلفية لونية أو شفافة أو صورة — للمخطوطات والشعارات والبوستات، بلا إنترنت.
 *
 * لماذا أداة مستقلة: image_edit يكتب النص بخط النظام فقط، فلا يستطيع المزود اختيار خط
 * نسخ/كوفي/رقعة لشعار أو مخطوطة. هنا يجد المزود قائمة الخطوط بأسمائها ويولّد PNG جاهزاً
 * في media/ يُعرض في الدردشة ويُزال ويُشارَك بأزرار البطاقة نفسها.
 */
object ArabicText {

    data class Face(
        val id: String,
        val label: String,
        val asset: String,
        val style: String,
        val use: String
    )

    /** خطوط SIL OFL مرفقة في assets/fonts (الترخيص في assets/fonts/OFL.txt). */
    val FACES: List<Face> = listOf(
        Face("cairo", "القاهرة (Cairo)", "fonts/Cairo.ttf", "حديث هندسي", "بوستات وشعارات وواجهات"),
        Face("tajawal", "تجوال (Tajawal)", "fonts/Tajawal-Regular.ttf", "هندسي حديث", "عناوين وبوستات"),
        Face("tajawal-bold", "تجوال عريض", "fonts/Tajawal-Bold.ttf", "هندسي عريض", "شعارات وعناوين بارزة"),
        Face("almarai", "المراعي (Almarai)", "fonts/Almarai-Regular.ttf", "حديث واضح", "نصوص طويلة وبوستات"),
        Face("amiri", "أميري (Amiri)", "fonts/Amiri-Regular.ttf", "نسخ كلاسيكي", "مخطوطات وكتب وشعر"),
        Face("amiri-bold", "أميري عريض", "fonts/Amiri-Bold.ttf", "نسخ عريض", "عناوين المخطوطات"),
        Face("noto-naskh", "نوتو نسخ (Noto Naskh)", "fonts/NotoNaskhArabic.ttf", "نسخ حديث", "قراءة مريحة للنصوص الطويلة"),
        Face("noto-kufi", "نوتو كوفي (Noto Kufi)", "fonts/NotoKufiArabic.ttf", "كوفي هندسي", "شعارات ولوحات"),
        Face("reemkufi", "ريم كوفي (Reem Kufi)", "fonts/ReemKufi.ttf", "كوفي معاصر", "شعارات وهويات"),
        Face("arefruqaa", "عارف رقعة (Aref Ruqaa)", "fonts/ArefRuqaa-Regular.ttf", "رقعة فنية", "شعارات ودعوات"),
        Face("scheherazade", "شهرزاد (Scheherazade)", "fonts/ScheherazadeNew-Regular.ttf", "نسخ تقليدي", "مخطوطات وكتب"),
        Face("lateef", "لطيف (Lateef)", "fonts/Lateef-Regular.ttf", "نسخ خفيف", "كتب ومتون طويلة")
    )

    fun find(name: String): Face? {
        val key = name.trim().lowercase()
        if (key.isBlank()) return null
        return FACES.firstOrNull { it.id == key }
            ?: FACES.firstOrNull { it.label.substringBefore(" (").trim().lowercase() == key }
            ?: FACES.firstOrNull { it.id.replace("-", " ").contains(key) || it.label.lowercase().contains(key) }
    }

    fun listText(): String = buildString {
        append("🖋 خطوط عربية جاهزة (${FACES.size}) — استعمل معرّف الخط في حقل font:\n")
        FACES.forEach { append("· ${it.id}: ${it.label} — ${it.style} · مناسب لـ${it.use}\n") }
        append("مثال: {\"text\":\"بسم الله الرحمن الرحيم\",\"font\":\"amiri\",\"size\":110,\"background\":\"#F5E6C8\",\"color\":\"#3B2A1A\"}")
    }.trim()

    private fun parseColor(raw: String, fallback: Int): Int {
        val value = raw.trim()
        if (value.isEmpty()) return fallback
        if (value.equals("transparent", true) || value.equals("none", true)) return Color.TRANSPARENT
        return runCatching { Color.parseColor(if (value.startsWith("#") || value.startsWith("0x")) value else "#$value") }
            .getOrDefault(fallback)
    }

    /** يحمّل الخط من assets/fonts. */
    fun typeface(context: android.content.Context, face: Face): Typeface? = runCatching {
        Typeface.createFromAsset(context.assets, face.asset)
    }.getOrNull()

    fun run(ctx: ToolContext, args: JSONObject): String {
        if (args.optBoolean("list", false)) return listText()
        val text = args.optString("text").trim().ifBlank {
            args.optString("questions").trim()
        }
        if (text.isEmpty()) {
            return "حدّد text (النص العربي) أو list=true لعرض الخطوط المتاحة.\n\n" + listText()
        }
        if (text.length > 4000) throw IllegalArgumentException("النص طويل جداً (الحد 4000 حرف).")
        if (!ctx.allowWrite) return "⚠️ توليد الصورة يحتاج السماح بالكتابة."
        val context = ctx.context
        val requested = args.optString("font").trim()
        val face = find(requested) ?: FACES.first()
        val tf = typeface(context, face) ?: return "❌ تعذّر تحميل الخط ${face.id}."
        val bold = args.optBoolean("bold", false)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = if (bold) Typeface.create(tf, Typeface.BOLD) else tf
            textSize = args.optInt("size", 96).coerceIn(10, 500).toFloat()
            color = parseColor(args.optString("color"), Color.WHITE)
            textAlign = Paint.Align.LEFT
        }
        val padding = args.optInt("padding", 72).coerceIn(0, 600)
        val align = when (args.optString("align", "center").trim().lowercase()) {
            "right", "end", "يمين" -> Layout.Alignment.ALIGN_OPPOSITE
            "left", "start", "يسار" -> Layout.Alignment.ALIGN_NORMAL
            else -> Layout.Alignment.ALIGN_CENTER
        }
        val lineSpacing = args.optDouble("line_spacing", 1.2).toFloat().coerceIn(0.8f, 3.0f)
        val fixedWidth = args.optInt("width", 0).let { if (it > 0) it.coerceIn(64, 4096) else 0 }
        val fixedHeight = args.optInt("height", 0).let { if (it > 0) it.coerceIn(64, 4096) else 0 }
        val maxWidth = if (fixedWidth > 0) (fixedWidth - 2 * padding).coerceAtLeast(32) else 960
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxWidth)
            .setAlignment(align)
            .setTextDirection(TextDirectionHeuristics.RTL)
            .setLineSpacing(0f, lineSpacing)
            .setIncludePad(true)
            .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
            .build()
        val measuredWidth = if (fixedWidth > 0) fixedWidth else {
            val longest = text.split('\n').maxOfOrNull { paint.measureText(it) } ?: 0f
            (longest.toInt() + 2 * padding).coerceIn(160, 4096)
        }
        val width = if (fixedWidth > 0) fixedWidth else measuredWidth
        val height = if (fixedHeight > 0) fixedHeight else (layout.height + 2 * padding).coerceAtLeast(64)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val background = args.optString("background").trim()
        val imagePath = args.optString("image").trim()
        val bgBitmap = if (imagePath.isNotBlank()) {
            runCatching { FileTools.file(context, imagePath) }.getOrNull()?.let { BitmapFactory.decodeFile(it.absolutePath) }
        } else null
        if (bgBitmap != null) {
            drawCover(canvas, bgBitmap, width, height)
        } else {
            canvas.drawColor(parseColor(background, Color.rgb(17, 17, 17)))
        }
        canvas.save()
        val top = if (fixedHeight > 0) ((height - layout.height) / 2).coerceAtLeast(0) else padding
        canvas.translate(padding.toFloat(), top.toFloat())
        layout.draw(canvas)
        canvas.restore()

        val dir = File(FileTools.root(context).toString(), "media").apply { mkdirs() }
        val file = File(dir, "arabic-text-${System.currentTimeMillis()}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bgBitmap?.recycle()
        bitmap.recycle()
        val relative = FileTools.relative(context, file)
        return buildString {
            append("✅ كُتب النص بخط ${face.label} (${face.style}) — صورة PNG بمقاس ${width}×${height}\n")
            append("الملف: $relative\n")
            append(FileDelivery.marker(relative)).append("\n")
            append("يمكن تعديله بـ image_edit أو دمج النص مع صورة عبر حقل image في arabic_text. ")
            append("الخطوط المتاحة: ").append(FACES.joinToString("، ") { it.id })
        }
    }

    /** يرسم صورة الخلفية بملء الإطار مع قصّ الأطراف الزائدة (center-crop). */
    private fun drawCover(canvas: Canvas, source: Bitmap, width: Int, height: Int) {
        val sw = source.width.toFloat()
        val sh = source.height.toFloat()
        val scale = max(width / sw, height / sh)
        val visibleW = width / scale
        val visibleH = height / scale
        val left = (sw - visibleW) / 2f
        val top = (sh - visibleH) / 2f
        val src = Rect(left.toInt(), top.toInt(), (left + visibleW).toInt(), (top + visibleH).toInt())
        val dst = RectF(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawBitmap(source, src, dst, Paint(Paint.FILTER_BITMAP_FLAG))
    }
}
