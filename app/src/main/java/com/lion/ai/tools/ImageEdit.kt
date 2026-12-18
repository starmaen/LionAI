package com.lion.ai.tools

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Typeface
import androidx.exifinterface.media.ExifInterface
import com.lion.ai.data.FileDelivery
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * أداة `image_edit`: تعديل صورة من مساحة العمل بسلسلة عمليات وحفظ النتيجة في media/ (الأصل لا يُمسّ)،
 * وتُعرض في الدردشة بطاقةً قابلة للتنزيل والمشاركة. متاحة لكل المزودين بلا خطة.
 * العمليات: resize, crop, rotate, flip, grayscale, brightness, contrast, text,
 * blur, sharpen, sepia, invert, round, border, overlay, merge, flatten.
 * الإخراج: output = {format: jpg|png|webp, quality: 1-100}.
 */
object ImageEdit {
    private const val MAX_SIDE = 4096
    private const val MAX_OPS = 12
    private val FORMATS = setOf("jpg", "jpeg", "png", "webp")

    fun clampPercent(v: Int): Int = v.coerceIn(-100, 100)

    /** الحجم الهدف: أحد البعدين يُشتق بالنسبة إن غاب الآخر، وmax_side يحدّ الأطول؛ كله ضمن [1, MAX_SIDE]. */
    fun targetSize(w: Int, h: Int, reqW: Int, reqH: Int, maxSide: Int): Pair<Int, Int> {
        var tw = w
        var th = h
        when {
            reqW > 0 && reqH > 0 -> { tw = reqW; th = reqH }
            reqW > 0 -> { tw = reqW; th = (h.toLong() * reqW / w).toInt() }
            reqH > 0 -> { th = reqH; tw = (w.toLong() * reqH / h).toInt() }
        }
        if (maxSide > 0 && maxOf(tw, th) > maxSide) {
            val f = maxSide.toFloat() / maxOf(tw, th)
            tw = (tw * f).toInt()
            th = (th * f).toInt()
        }
        return tw.coerceIn(1, MAX_SIDE) to th.coerceIn(1, MAX_SIDE)
    }

    private fun decode(file: File): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "ليست صورة قابلة للقراءة: ${file.name}" }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IllegalArgumentException("تعذر فك الصورة: ${file.name}")
        val deg = runCatching {
            when (ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        }.getOrDefault(0)
        return if (deg == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg.toFloat()) }, true)
    }

    private fun filtered(src: Bitmap, matrix: ColorMatrix): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) })
        return out
    }

    /** تقريب صندوقي أفقي ثم عمودي (متوسط ناعم بلا مكتبات خارجية). */
    private fun blurPixels(src: Bitmap, radius: Int): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val tmp = IntArray(w * h)
        val out = IntArray(w * h)
        val r = radius.coerceIn(1, 60)
        val div = 2 * r + 1
        for (y in 0 until h) {
            val base = y * w
            var sa = 0; var sr = 0; var sg = 0; var sb = 0
            for (i in -r..r) {
                val c = pixels[base + i.coerceIn(0, w - 1)]
                sa += (c ushr 24) and 0xff; sr += (c ushr 16) and 0xff
                sg += (c ushr 8) and 0xff; sb += c and 0xff
            }
            for (x in 0 until w) {
                tmp[base + x] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val add = pixels[base + (x + r + 1).coerceAtMost(w - 1)]
                val sub = pixels[base + (x - r).coerceAtLeast(0)]
                sa += ((add ushr 24) and 0xff) - ((sub ushr 24) and 0xff)
                sr += ((add ushr 16) and 0xff) - ((sub ushr 16) and 0xff)
                sg += ((add ushr 8) and 0xff) - ((sub ushr 8) and 0xff)
                sb += (add and 0xff) - (sub and 0xff)
            }
        }
        for (x in 0 until w) {
            var sa = 0; var sr = 0; var sg = 0; var sb = 0
            for (i in -r..r) {
                val c = tmp[i.coerceIn(0, h - 1) * w + x]
                sa += (c ushr 24) and 0xff; sr += (c ushr 16) and 0xff
                sg += (c ushr 8) and 0xff; sb += c and 0xff
            }
            for (y in 0 until h) {
                out[y * w + x] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val add = tmp[(y + r + 1).coerceAtMost(h - 1) * w + x]
                val sub = tmp[(y - r).coerceAtLeast(0) * w + x]
                sa += ((add ushr 24) and 0xff) - ((sub ushr 24) and 0xff)
                sr += ((add ushr 16) and 0xff) - ((sub ushr 16) and 0xff)
                sg += ((add ushr 8) and 0xff) - ((sub ushr 8) and 0xff)
                sb += (add and 0xff) - (sub and 0xff)
            }
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(out, 0, w, 0, 0, w, h)
        return bmp
    }

    /** حدّة بسيطة (Unsharp 3×3): المركز + الجيران. */
    private fun sharpenPixels(src: Bitmap, strength: Float): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        val center = 1f + 4f * strength
        val side = -strength
        fun clamp(v: Float): Int = v.toInt().coerceIn(0, 255)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = pixels[y * w + x]
                val up = pixels[(y - 1).coerceAtLeast(0) * w + x]
                val down = pixels[(y + 1).coerceAtMost(h - 1) * w + x]
                val left = pixels[y * w + (x - 1).coerceAtLeast(0)]
                val right = pixels[y * w + (x + 1).coerceAtMost(w - 1)]
                fun ch(shift: Int): Int {
                    val v = ((c ushr shift) and 0xff) * center +
                        ((up ushr shift) and 0xff) * side + ((down ushr shift) and 0xff) * side +
                        ((left ushr shift) and 0xff) * side + ((right ushr shift) and 0xff) * side
                    return clamp(v)
                }
                out[y * w + x] = (((c ushr 24) and 0xff) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
            }
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(out, 0, w, 0, 0, w, h)
        return bmp
    }

    /** صورة ثانية من مساحة العمل لعملية overlay/merge. */
    private fun loadSecond(ctx: ToolContext, op: JSONObject): Bitmap {
        val arg = op.optString("image").ifBlank { op.optString("path") }.trim()
        require(arg.isNotBlank()) { "عملية ${op.optString("op")} تحتاج حقل image (مسار الصورة الثانية في مساحة العمل)" }
        val file = AiTools.resolveWorkspace(ctx, arg)
        require(file.isFile) { "غير موجود: $arg" }
        return decode(file)
    }

    private fun apply(ctx: ToolContext, src: Bitmap, op: JSONObject): Bitmap = when (val name = op.optString("op").lowercase()) {
        "resize" -> {
            val (w, h) = targetSize(src.width, src.height, op.optInt("width", 0), op.optInt("height", 0), op.optInt("max_side", 0))
            Bitmap.createScaledBitmap(src, w, h, true)
        }
        "crop" -> {
            val x = op.optInt("x", 0).coerceIn(0, src.width - 1)
            val y = op.optInt("y", 0).coerceIn(0, src.height - 1)
            val w = op.optInt("width", src.width - x).coerceIn(1, src.width - x)
            val h = op.optInt("height", src.height - y).coerceIn(1, src.height - y)
            Bitmap.createBitmap(src, x, y, w, h)
        }
        "rotate" -> Bitmap.createBitmap(
            src, 0, 0, src.width, src.height,
            Matrix().apply { postRotate(op.optDouble("degrees", 90.0).toFloat()) }, true
        )
        "flip" -> Bitmap.createBitmap(
            src, 0, 0, src.width, src.height,
            Matrix().apply { if (op.optString("axis", "h").startsWith("v")) preScale(1f, -1f) else preScale(-1f, 1f) }, true
        )
        "grayscale" -> filtered(src, ColorMatrix().apply { setSaturation(0f) })
        "brightness" -> {
            val add = clampPercent(op.optInt("value", 0)) * 2.55f
            filtered(src, ColorMatrix(floatArrayOf(1f, 0f, 0f, 0f, add, 0f, 1f, 0f, 0f, add, 0f, 0f, 1f, 0f, add, 0f, 0f, 0f, 1f, 0f)))
        }
        "contrast" -> {
            val scale = (100 + clampPercent(op.optInt("value", 0))) / 100f
            val shift = 128f * (1 - scale)
            filtered(src, ColorMatrix(floatArrayOf(scale, 0f, 0f, 0f, shift, 0f, scale, 0f, 0f, shift, 0f, 0f, scale, 0f, shift, 0f, 0f, 0f, 1f, 0f)))
        }
        "text" -> {
            val text = op.optString("text")
            require(text.isNotBlank()) { "عملية text تحتاج حقل text" }
            val out = src.copy(Bitmap.Config.ARGB_8888, true)
            val size = op.optInt("size", maxOf(24, src.width / 20)).coerceIn(8, 400).toFloat()
            val color = runCatching { Color.parseColor(op.optString("color", "#FFFFFF")) }.getOrDefault(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                textSize = size
                typeface = if (op.optBoolean("bold", true)) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setShadowLayer(size / 8f, 0f, 0f, Color.BLACK)
            }
            Canvas(out).drawText(text, op.optInt("x", (size / 2).toInt()).toFloat(), op.optInt("y", (size * 1.4f).toInt()).toFloat(), paint)
            out
        }
        "blur" -> blurPixels(src, op.optInt("radius", 8))
        "sharpen" -> sharpenPixels(src, op.optDouble("strength", 1.0).toFloat().coerceIn(0f, 3f))
        "sepia" -> filtered(src, ColorMatrix(floatArrayOf(
            0.393f, 0.769f, 0.189f, 0f, 0f,
            0.349f, 0.686f, 0.168f, 0f, 0f,
            0.272f, 0.534f, 0.131f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )))
        "invert" -> filtered(src, ColorMatrix(floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f
        )))
        "round" -> {
            val size = minOf(src.width, src.height)
            val square = Bitmap.createBitmap(src, (src.width - size) / 2, (src.height - size) / 2, size, size)
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(square, 0f, 0f, paint)
            out
        }
        "border" -> {
            val width = op.optInt("width", 12).coerceIn(1, 200)
            val color = runCatching { Color.parseColor(op.optString("color", "#FFFFFF")) }.getOrDefault(Color.WHITE)
            val out = Bitmap.createBitmap(src.width + width * 2, src.height + width * 2, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(color)
            canvas.drawBitmap(src, width.toFloat(), width.toFloat(), null)
            out
        }
        "flatten" -> {
            val color = runCatching { Color.parseColor(op.optString("color", "#FFFFFF")) }.getOrDefault(Color.WHITE)
            val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(color)
            canvas.drawBitmap(src, 0f, 0f, null)
            out
        }
        "overlay" -> {
            val second = loadSecond(ctx, op)
            val targetW = op.optInt("width", 0).coerceIn(0, src.width * 4).let { if (it > 0) it else second.width }
            val scaled = if (targetW != second.width) {
                Bitmap.createScaledBitmap(second, targetW, (second.height.toLong() * targetW / second.width).toInt().coerceAtLeast(1), true)
            } else second
            val x = op.optInt("x", 20).coerceIn(0, maxOf(0, src.width - 1))
            val y = op.optInt("y", 20).coerceIn(0, maxOf(0, src.height - 1))
            val alphaInt = (op.optDouble("opacity", 1.0).coerceIn(0.0, 1.0) * 255).toInt()
            val out = src.copy(Bitmap.Config.ARGB_8888, true)
            Canvas(out).drawBitmap(scaled, x.toFloat(), y.toFloat(), Paint(Paint.ANTI_ALIAS_FLAG).apply { alpha = alphaInt })
            out
        }
        "merge" -> {
            val second = loadSecond(ctx, op)
            val layout = op.optString("layout", "side").lowercase()
            if (layout == "vertical" || layout == "stack") {
                val w = maxOf(src.width, second.width)
                val h = src.height + second.height
                val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                canvas.drawBitmap(src, (w - src.width) / 2f, 0f, null)
                canvas.drawBitmap(second, (w - second.width) / 2f, src.height.toFloat(), null)
                out
            } else if (layout == "overlay" || layout == "pip") {
                val out = src.copy(Bitmap.Config.ARGB_8888, true)
                Canvas(out).drawBitmap(second, ((src.width - second.width) / 2).coerceAtLeast(0).toFloat(), ((src.height - second.height) / 2).coerceAtLeast(0).toFloat(), null)
                out
            } else {
                val w = src.width + second.width
                val h = maxOf(src.height, second.height)
                val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                canvas.drawBitmap(src, 0f, ((h - src.height) / 2).toFloat(), null)
                canvas.drawBitmap(second, src.width.toFloat(), ((h - second.height) / 2).toFloat(), null)
                out
            }
        }
        else -> throw IllegalArgumentException("عملية غير معروفة: $name — المتاح: resize, crop, rotate, flip, grayscale, brightness, contrast, text, blur, sharpen, sepia, invert, round, border, overlay, merge, flatten")
    }

    /** حاجب: يُستدعى من خيط الأدوات لا الرئيسي. */
    fun run(ctx: ToolContext, args: JSONObject): String {
        val path = args.optString("path").trim()
        require(path.isNotEmpty()) { "حدّد path لصورة في مساحة العمل (مثل uploads/photo.jpg)" }
        val file = AiTools.resolveWorkspace(ctx, path)
        require(file.isFile) { "غير موجود: $path" }
        val ops = args.optJSONArray("ops") ?: JSONArray()
        require(ops.length() in 0..MAX_OPS) { "الحد الأقصى $MAX_OPS عمليات في الاستدعاء" }
        val output = args.optJSONObject("output") ?: JSONObject()
        val format = output.optString("format", "jpg").lowercase().removePrefix(".")
        require(format in FORMATS) { "صيغة غير مدعومة: $format — المتاح: jpg, png, webp" }
        require(ops.length() > 0 || args.has("output")) { "حدّد ops (عمليات) أو output (تحويل صيغة)" }

        var bmp = decode(file)
        for (i in 0 until ops.length()) bmp = apply(ctx, bmp, ops.getJSONObject(i))

        val dir = File(FileTools.root(ctx.context).toString(), "media").apply { mkdirs() }
        val ext = if (format == "jpeg") "jpg" else format
        val out = File(dir, "edit-${System.currentTimeMillis()}.$ext")
        val compress = when (ext) {
            "png" -> Bitmap.CompressFormat.PNG
            "webp" -> @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
            else -> Bitmap.CompressFormat.JPEG
        }
        val flat = if (ext == "jpg" && bmp.hasAlpha()) {
            Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888).also {
                Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(bmp, 0f, 0f, null) }
            }
        } else bmp
        out.outputStream().use { flat.compress(compress, output.optInt("quality", 90).coerceIn(1, 100), it) }
        val rel = FileTools.relative(ctx.context, out)
        return "✅ حُفظت الصورة المعدّلة (${flat.width}×${flat.height}) في $rel — الأصل لم يتغيّر\n" + FileDelivery.marker(rel)
    }
}
