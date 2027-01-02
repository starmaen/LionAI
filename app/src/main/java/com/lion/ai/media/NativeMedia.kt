@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.lion.ai.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** استخراج الصوت وصناعة الفيديو بمرمّزات أندرويد (Media3). حاجب: من خيط خلفي فقط. */
object NativeMedia {
    fun extractAudio(context: Context, source: File, out: File) {
        val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(source))).setRemoveVideo(true).build()
        export(context, Composition.Builder(listOf(EditedMediaItemSequence(listOf(item)))).build(), out)
    }

    /** صورة (مع صوت اختياري) إلى mp4. seconds=0 يعني طول الصوت، أو 5 ثوانٍ بلا صوت. */
    fun stillVideo(context: Context, images: List<File>, audio: File?, seconds: Int, out: File): Int {
        val length = when {
            seconds > 0 -> seconds
            audio != null -> (durationMs(audio) / 1000L).toInt().coerceIn(1, 300)
            else -> 5
        }
        // عدة صور تتقاسم المدة بالتساوي فتصير عرضاً متتابعاً.
        val pictures = images.map { image ->
            EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(image)))
                .setDurationUs(length * 1_000_000L / images.size)
                .setFrameRate(24)
                .setEffects(
                    Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(1280, 720, Presentation.LAYOUT_SCALE_TO_FIT)))
                )
                .build()
        }
        val sequences = mutableListOf(EditedMediaItemSequence(pictures))
        if (audio != null) {
            val sound = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(audio))).setRemoveVideo(true).build()
            sequences.add(EditedMediaItemSequence(listOf(sound), true))
        }
        export(context, Composition.Builder(sequences).build(), out)
        return length
    }

    private fun durationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            retriever.release()
        }
    }

    private fun export(context: Context, composition: Composition, out: File) {
        check(Looper.myLooper() != Looper.getMainLooper()) { "لا يُستدعى من الخيط الرئيسي" }
        val done = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)
        val running = AtomicReference<Transformer?>(null)
        val main = Handler(Looper.getMainLooper())
        main.post {
            runCatching {
                val transformer = Transformer.Builder(context.applicationContext)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            done.countDown()
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            failure.set(exportException)
                            done.countDown()
                        }
                    })
                    .build()
                running.set(transformer)
                transformer.start(composition, out.absolutePath)
            }.onFailure {
                failure.set(it)
                done.countDown()
            }
        }
        var finished = false
        try {
            finished = done.await(6, TimeUnit.MINUTES)
        } finally {
            if (!finished) main.post { runCatching { running.get()?.cancel() } }
        }
        val error = failure.get()
        if (!finished || error != null || out.length() == 0L) {
            out.delete()
            error("فشلت المعالجة: ${error?.message ?: "انتهت المهلة"}")
        }
    }
}
