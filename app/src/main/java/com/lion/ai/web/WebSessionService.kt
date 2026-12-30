package com.lion.ai.web
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * خدمة أمامية خفيفة تعمل فقط أثناء وجود طلب جارٍ إلى صفحة ويب.
 *
 * السبب: عند مغادرة التطبيق كان النظام يخنق الـ WebView أو يقتل العملية، فينقطع الرد في منتصفه.
 * الخدمة لا تفتح شبكة ولا تلمس البيانات؛ هي فقط تُبقي العملية «أمامية» ما دام الطلب جارياً.
 * تُشغَّل من AndroidWebSessionHost عند بدء الطلب وتُوقَف عند انتهاء الطابور.
 */
class WebSessionService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    /** قفل CPU جزئي: يمنع سبات المعالج من إيقاف الصفحة وهي تولّد ردّاً طويلاً والشاشة مطفأة. */
    private fun acquireWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LionAI:webSession").apply {
                setReferenceCounted(false)
                acquire(65 * 60_000L)
            }
        }
    }

    override fun onDestroy() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Lion AI")
            .setContentText("مهمة تعمل — بانتظار الرد")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
        try {
            // specialUse لا يخضع لمهلة 6 ساعات المفروضة على dataSync منذ أندرويد 15.
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(ID, notification)
            }
        } catch (_: Throwable) {
            // لا نكسر الطلب إن رفض النظام الخدمة الأمامية (مثلاً التطبيق في الخلفية البحتة).
            synchronized(WebSessionService) { starting = false; stopRequested = false }
            stopSelf()
            return START_NOT_STICKY
        }
        synchronized(WebSessionService) {
            starting = false
            // طُلب الإيقاف قبل وصولنا إلى هنا: نتوقف الآن بعد startForeground لا قبلها.
            if (stopRequested) {
                stopRequested = false
                stopSelf()
                return START_NOT_STICKY
            }
        }
        acquireWakeLock()
        return START_NOT_STICKY
    }

    /** مهلة النظام: التوقف فوراً وإلا أُسقط التطبيق بـ ForegroundServiceDidNotStopInTimeException. */
    override fun onTimeout(startId: Int) = quit()

    override fun onTimeout(startId: Int, fgsType: Int) = quit()

    private fun quit() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "جلسات الويب", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    companion object {
        private const val CHANNEL = "lion_web_session"
        private const val ID = 7411

        private var webActive = false
        private var agentHolds = 0
        private var starting = false
        private var stopRequested = false

        /** إبقاء التطبيق حياً أثناء عمل وكيل طويل، حتى والشاشة مطفأة. */
        @Synchronized
        fun hold(context: Context) {
            agentHolds++
            launch(context)
        }

        @Synchronized
        fun release(context: Context) {
            if (agentHolds > 0) agentHolds--
            if (agentHolds == 0 && !webActive) halt(context)
        }

        @Synchronized
        fun start(context: Context) {
            webActive = true
            launch(context)
        }

        @Synchronized
        fun stop(context: Context) {
            webActive = false
            if (agentHolds == 0) halt(context)
        }

        private fun launch(context: Context) {
            stopRequested = false
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, WebSessionService::class.java))
                starting = true
            }
        }

        private fun halt(context: Context) {
            // إيقاف خدمة لم تستدعِ startForeground بعد يُسقط التطبيق.
            if (starting) stopRequested = true
            else runCatching { context.stopService(Intent(context, WebSessionService::class.java)) }
        }
    }
}
