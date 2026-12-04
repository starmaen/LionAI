package com.lion.ai.tools

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import androidx.exifinterface.media.ExifInterface
import com.lion.ai.data.FileDelivery
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * أداة `image_edit`: تعديل صورة من مساحة العمل بسلسلة عمليات وحفظ النتيجة في media/ (الأصل لا يُمسّ)،
 * وتُعرض في الدردشة بطاقةً قابلة للتنزيل والمشاركة. متاحة لكل المزودين بلا خطة.
 * العمليات: resize, crop, rotate, flip, grayscale, brightness, contrast, text.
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

    private fun apply(src: Bitmap, op: JSONObject): Bitmap = when (val name = op.optString("op").lowercase()) {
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
        else -> throw IllegalArgumentException("عملية غير معروفة: $name — المتاح: resize, crop, rotate, flip, grayscale, brightness, contrast, text")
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
        for (i in 0 until ops.length()) bmp = apply(bmp, ops.getJSONObject(i))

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
