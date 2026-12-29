package com.crontel.split7zstudio

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Keeps a job going while the user does something else: without it Android would end the app, or
 * let the phone sleep. It shows how far the job is. The job itself is in [Studio].
 */
class Keeper : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val awake by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "split7z:job") }
    private var shown = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) Studio.job?.stop()
        // Android wants this at once, even if the job is over by now
        runCatching {
            ServiceCompat.startForeground(this, RUNNING, progress(this),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        }
        running = this
        if (Studio.job == null) end() else if (!awake.isHeld) { awake.acquire(LONGEST); tick() }
        return START_NOT_STICKY
    }

    private fun tick() {
        if (running !== this) return
        val job = Studio.job
        val now = "${((job?.step?.share ?: 0f) * 200).toInt()} ${job?.step?.index} ${job?.left} ${job?.stopping}"
        if (job != null && now != shown) { shown = now; notify(this, RUNNING, progress(this)) }
        main.postDelayed(::tick, 1000)
    }

    /** Android allows six hours a day for this. After that the job goes on whenever the app is open. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        end()
        notify(this, DONE, message(this, getString(R.string.paused), getString(R.string.paused_text)))
    }

    private fun end() {
        running = null
        if (awake.isHeld) awake.release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running = null
        if (awake.isHeld) awake.release()
    }

    companion object {
        private const val STOP = "stop"
        private const val RUNNING = 1
        private const val DONE = 2
        private const val LONGEST = 6 * 60 * 60 * 1000L
        @SuppressLint("StaticFieldLeak")        // cleared when the service ends
        private var running: Keeper? = null

        /** [uris]: what other apps shared. They may only be read as long as somebody holds on to them. */
        fun start(ctx: Context, uris: List<Uri>) {
            val manager = NotificationManagerCompat.from(ctx)
            manager.cancel(DONE)
            manager.createNotificationChannel(NotificationChannelCompat.Builder("$RUNNING", NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(ctx.getString(R.string.channel_running)).setShowBadge(false).build())
            manager.createNotificationChannel(NotificationChannelCompat.Builder("$DONE", NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(ctx.getString(R.string.channel_done)).build())
            fun go(flags: Int): Boolean = runCatching {
                val intent = Intent(ctx, Keeper::class.java)
                if (flags != 0 && uris.isNotEmpty()) {
                    val clip = ClipData.newRawUri("", uris[0])
                    for (uri in uris.drop(1).take(500)) clip.addItem(ClipData.Item(uri))
                    intent.clipData = clip
                    intent.addFlags(flags)
                }
                ContextCompat.startForegroundService(ctx, intent)
            }.isSuccess
            val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
            // without the service the job runs all the same, as long as the app is open
            go(read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) || go(read) || go(0)
        }

        /** The job is over. A service that is only just starting finds that out by itself. */
        fun stop(ctx: Context) {
            running?.end()
            if (!Studio.visible) notify(ctx, DONE, finished(ctx) ?: return)
        }

        fun seen(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(DONE)

        fun allowed(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        @SuppressLint("MissingPermission")      // checked right here
        private fun notify(ctx: Context, id: Int, what: Notification) {
            if (allowed(ctx)) runCatching { NotificationManagerCompat.from(ctx).notify(id, what) }
        }

        private fun open(ctx: Context) = PendingIntent.getActivity(ctx, 0,
            Intent(ctx, MainActivity::class.java).setAction(MainActivity.SHOW), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private fun progress(ctx: Context): Notification {
            val job = Studio.job
            val step = job?.step
            val title = when {
                job == null || job.stopping -> ctx.getString(R.string.stopping)
                job.kind == Kind.PACK -> ctx.getString(R.string.packing_name, job.what)
                job.kind == Kind.TEST -> ctx.getString(R.string.testing_name, job.what)
                else -> ctx.getString(R.string.extracting_name, job.what)
            }
            val text = listOfNotNull(ctx.getString(R.string.percent, job?.percent ?: 0),
                step?.takeIf { it.count > 1 }?.let { ctx.getString(R.string.of, it.index, it.count) }, job?.left?.ifEmpty { null }).joinToString(" · ")
            return NotificationCompat.Builder(ctx, "$RUNNING")
                .setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
                .setProgress(100, job?.percent ?: 0, step == null)
                .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open(ctx))
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(0, ctx.getString(R.string.stop),
                    PendingIntent.getService(ctx, 1, Intent(ctx, Keeper::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE))
                .build()
        }

        private fun message(ctx: Context, title: String, text: String): Notification =
            NotificationCompat.Builder(ctx, "$DONE").setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
                .setAutoCancel(true).setContentIntent(open(ctx)).build()

        private fun finished(ctx: Context): Notification? = when (Studio.result ?: Studio.page) {
            Page.MADE -> Studio.made?.takeUnless { it.stopped }?.let { made ->
                message(ctx, ctx.getString(if (made.ok) R.string.made_title else R.string.made_failed), made.message.ifEmpty { made.name })
            }
            Page.EXTRACTED -> summary(ctx.resources, Studio.rows, Studio.test).takeUnless { it.stopped }?.let { message(ctx, it.title, it.text) }
            else -> null
        }
    }
}
