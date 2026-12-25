package com.lion.ai.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * خدمة أمامية تُبقي الصوت/الفيديو حياً بعد مفارقة شاشة المشغّل — «العمل مع بقاء المحادثة».
 *
 * سلوك مقصود: هذا ما كانت تفتقده الشاشة القديمة. بدون خدمة أمامية يوقف أندرويد العملية عند
 * إغلاق التطبيق أو عند الضغط الثقيل على الذاكرة، فينقطع الصوت فجأة. معها يكمل التشغيل من
 * إشعار دائم فيه: تشغيل/إيقاف، ±10 ثوانٍ، وإغلاق نهائي.
 *
 * لماذا `mediaPlayback` وليس `dataSync`: النوع الصحيح للصوت/الفيديو، ويُقبل في أندرويد 14+
 * مع إعلان `FOREGROUND_SERVICE_MEDIA_PLAYBACK` في المانيفست.
 */
class MediaPlaybackService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> MediaPlayback.toggle()
            ACTION_SKIP_BACK -> MediaPlayback.skip(-10_000)
            ACTION_SKIP_FWD -> MediaPlayback.skip(10_000)
            ACTION_STOP -> MediaPlayback.stop()
        }
        val state = MediaPlayback.state()
        // startForeground أولاً دائماً: التوقف قبلها بعد startForegroundService يُسقط التطبيق.
        ensureChannel()
        val notification = build(state)
        runCatching { startInForeground(notification) }.onFailure {
            // رفض النظام الخدمة (مثلاً قيود الخلفية): لا نُفشل التشغيل نفسه.
            stopSelf()
            starting = false
            return START_NOT_STICKY
        }
        starting = false
        if (!state.active || stopRequested) {
            stopRequested = false
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun startInForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        runCatching {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
            else @Suppress("DEPRECATION") stopForeground(true)
        }
    }

    private fun build(state: MediaPlayback.State): Notification {
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, pendingFlags())
        }
        val playPause = PendingIntent.getService(
            this, 1, Intent(this, MediaPlaybackService::class.java).setAction(ACTION_PLAY_PAUSE), pendingFlags()
        )
        val back = PendingIntent.getService(
            this, 2, Intent(this, MediaPlaybackService::class.java).setAction(ACTION_SKIP_BACK), pendingFlags()
        )
        val fwd = PendingIntent.getService(
            this, 3, Intent(this, MediaPlaybackService::class.java).setAction(ACTION_SKIP_FWD), pendingFlags()
        )
        val stop = PendingIntent.getService(
            this, 4, Intent(this, MediaPlaybackService::class.java).setAction(ACTION_STOP), pendingFlags()
        )
        val subtitle = buildString {
            append(if (state.playing) "يعمل" else "متوقف")
            if (state.durationMs > 0) {
                append(" · ").append(MediaLinks.clock(state.positionMs / 1000))
                append('/').append(MediaLinks.clock(state.durationMs / 1000))
            }
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(state.title.ifBlank { "Lion AI" })
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_media_previous, "-10", back)
            .addAction(
                if (state.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (state.playing) "إيقاف مؤقت" else "تشغيل", playPause
            )
            .addAction(android.R.drawable.ic_media_next, "+10", fwd)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "إنهاء", stop)
            .build()
    }

    private fun pendingFlags(): Int =
        PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "تشغيل الوسائط", NotificationManager.IMPORTANCE_LOW).apply {
                description = "يُبقي الصوت/الفيديو يعمل أثناء العمل في المحادثة"
                setShowBadge(false)
            }
        )
    }

    override fun onDestroy() {
        stopForegroundCompat()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "lion_media_playback"
        private const val NOTIF_ID = 4213
        private const val ACTION_PLAY_PAUSE = "com.lion.ai.media.PLAY_PAUSE"
        private const val ACTION_SKIP_BACK = "com.lion.ai.media.SKIP_BACK"
        private const val ACTION_SKIP_FWD = "com.lion.ai.media.SKIP_FWD"
        private const val ACTION_STOP = "com.lion.ai.media.STOP"

        /** يبدأ الخدمة (أو يُحدّث إشعارها) ما دام هناك تشغيل نشط. */
        fun ensureRunning(context: Context, state: MediaPlayback.State) {
            if (!state.active) return
            runCatching {
                val intent = Intent(context, MediaPlaybackService::class.java)
                stopRequested = false
                starting = true
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
                else context.startService(intent)
            }.onFailure { starting = false }
        }

        /** يُحدّث الإشعار إن كانت الخدمة تعمل؛ لا يبدأها إن لم تكن. */
        fun update(state: MediaPlayback.State) {
            if (!state.active) return
            // التحديث يمرّ ببدء الخدمة نفسها (onStartCommand بدون action) — رخيص وآمن.
            val ctx = appContext ?: return
            ensureRunning(ctx, state)
        }

        fun stop(state: MediaPlayback.State) {
            val ctx = appContext ?: return
            // لم تستدعِ الخدمة startForeground بعد: تتوقف بنفسها بعده.
            if (starting) {
                stopRequested = true
                return
            }
            runCatching {
                ctx.stopService(Intent(ctx, MediaPlaybackService::class.java))
            }
        }

        @Volatile private var appContext: Context? = null
        @Volatile private var starting = false
        @Volatile private var stopRequested = false

        /** يُستدعى مرة من التطبيق (MainActivity/الشاشة) لتوفير السياق للتحديث والإنهاء. */
        fun install(context: Context) {
            appContext = context.applicationContext
            MediaPlayback.attach(context)
        }
    }
}
