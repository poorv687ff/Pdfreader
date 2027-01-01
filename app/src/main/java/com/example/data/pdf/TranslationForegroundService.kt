package com.example.data.pdf

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.data.local.FlipShelfDatabase
import com.example.data.repository.LibraryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Play-compliant `dataSync` Foreground Service that processes the persistent Hindi PDF
 * translation queue sequentially even after the user leaves or swipes away the app.
 *
 * Every finished page is saved immediately to disk by [HindiPdfTranslator.translateBookWithCheckpoints];
 * if Android or a phone shutdown stops this service mid-book, the next app launch automatically
 * resumes from the exact next page.
 */
class TranslationForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var jobManager: TranslationJobManager
    private lateinit var pdfPageEngine: PdfPageEngine
    private lateinit var libraryRepository: LibraryRepository
    private lateinit var translator: HindiPdfTranslator
    private lateinit var notificationManager: NotificationManager

    @Volatile
    private var isWorkerRunning = false
    private var lastNotifyMs = 0L

    override fun onCreate() {
        super.onCreate()
        jobManager = TranslationJobManager.getInstance(applicationContext)
        val db = FlipShelfDatabase.getInstance(applicationContext)
        pdfPageEngine = PdfPageEngine(applicationContext)
        libraryRepository = LibraryRepository(
            context = applicationContext,
            folderDao = db.folderDao(),
            pdfBookDao = db.pdfBookDao(),
            pdfPageEngine = pdfPageEngine
        )
        translator = HindiPdfTranslator(applicationContext)
        notificationManager = getSystemService(NotificationManager::class.java)
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundSafe(buildProgressNotification("Preparing Hindi translation...", "Starting queue...", 0))
        ensureWorkerLoop()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep queue state on disk & keep running when supported by Android OS
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        pdfPageEngine.close()
        super.onDestroy()
    }

    private fun ensureWorkerLoop() {
        if (isWorkerRunning) return
        isWorkerRunning = true

        serviceScope.launch {
            try {
                while (true) {
                    val job = jobManager.takeNextQueuedJob() ?: break
                    val queuedAfter = jobManager.countRemainingPending(excludeJobId = job.jobId)
                    val queueSuffix = if (queuedAfter > 0) " • +$queuedAfter queued" else ""

                    updateProgressNotification(
                        title = "Translating: ${job.sourceTitle}",
                        text = "${job.detail}$queueSuffix",
                        progress = job.progressPercent,
                        force = true
                    )

                    val result = translator.translateBookWithCheckpoints(
                        jobDir = jobManager.getJobDir(job.jobId),
                        sourceTitle = job.sourceTitle,
                        sourceFileName = job.sourceFileName,
                        totalPagesRaw = job.totalPages,
                        pdfPageEngine = pdfPageEngine,
                        shouldStop = { jobManager.shouldStopJob(job.jobId) },
                        onProgress = { completedPages, pct, etaSec, detail ->
                            jobManager.updateProgress(job.jobId, completedPages, pct, etaSec, detail)
                            val rem = jobManager.countRemainingPending(excludeJobId = job.jobId)
                            val suffix = if (rem > 0) " • +$rem queued" else ""
                            val etaLabel = if (etaSec > 0) " • ~${formatEta(etaSec)}" else ""
                            updateProgressNotification(
                                title = "Translating: ${job.sourceTitle}",
                                text = "Page $completedPages/${job.totalPages} ($pct%)$etaLabel$suffix",
                                progress = pct,
                                force = false
                            )
                        }
                    )

                    when (result) {
                        is TranslationCheckpointResult.Completed -> {
                            libraryRepository.insertTranslatedBook(result.book)
                            jobManager.markCompleted(job.jobId, result.book.title)
                            postFinishedNotification(result.book.title)
                        }
                        is TranslationCheckpointResult.Paused -> {
                            jobManager.markPaused(job.jobId, result.completedPages)
                        }
                        is TranslationCheckpointResult.Failed -> {
                            jobManager.markFailed(job.jobId, result.errorMessage, result.completedPages)
                        }
                    }
                }
            } finally {
                isWorkerRunning = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun startForegroundSafe(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID_PROGRESS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID_PROGRESS, notification)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "PDF Translation",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows progress while translating PDFs into Hindi in the background"
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun openAppPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildProgressNotification(title: String, text: String, progress: Int): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openAppPendingIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress.coerceIn(0, 100), progress <= 0)
            .build()
    }

    private fun updateProgressNotification(title: String, text: String, progress: Int, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotifyMs < 750L) return
        lastNotifyMs = now
        runCatching {
            notificationManager.notify(
                NOTIFICATION_ID_PROGRESS,
                buildProgressNotification(title, text, progress)
            )
        }
    }

    private fun postFinishedNotification(hindiTitle: String) {
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Hindi PDF Ready")
            .setContentText("Saved \"$hindiTitle\" in My Books")
            .setContentIntent(openAppPendingIntent())
            .setAutoCancel(true)
            .build()
        runCatching {
            notificationManager.notify(
                NOTIFICATION_ID_DONE_BASE + (hindiTitle.hashCode() and 0x0FFF),
                notif
            )
        }
    }

    private fun formatEta(seconds: Int): String {
        return if (seconds < 60) "${seconds}s" else "${seconds / 60}m ${seconds % 60}s"
    }

    companion object {
        const val ACTION_START_QUEUE = "com.example.action.START_TRANSLATION_QUEUE"
        private const val CHANNEL_ID = "peroflip_translation_channel"
        private const val NOTIFICATION_ID_PROGRESS = 4201
        private const val NOTIFICATION_ID_DONE_BASE = 4300
    }
}
