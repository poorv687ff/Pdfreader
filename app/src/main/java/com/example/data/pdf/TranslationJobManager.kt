package com.example.data.pdf

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.data.model.PdfBookEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class TranslationJobStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED
}

data class TranslationJob(
    val jobId: String,
    val sourceBookId: Long,
    val sourceTitle: String,
    val sourceFileName: String,
    val totalPages: Int,
    val completedPages: Int = 0,
    val progressPercent: Int = 0,
    val etaSeconds: Int = 0,
    val detail: String = "Queued",
    val status: TranslationJobStatus = TranslationJobStatus.QUEUED,
    val completedHindiTitle: String? = null,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Persistent queue manager backing multi-PDF background Hindi translation.
 * Stores job state atomically in `filesDir/translation_jobs/queue.json` and per-page
 * translated checkpoints in `filesDir/translation_jobs/job_<jobId>/` so work survives
 * app swipe-away, OS kills, and phone restarts without losing completed pages.
 */
class TranslationJobManager private constructor(private val appContext: Context) {

    private val lock = Any()
    private val jobsRootDir: File = File(appContext.filesDir, "translation_jobs").apply { mkdirs() }
    private val queueFile: File = File(jobsRootDir, "queue.json")

    private val _jobs = MutableStateFlow<List<TranslationJob>>(emptyList())
    val jobs: StateFlow<List<TranslationJob>> = _jobs.asStateFlow()

    @Volatile
    private var pausedOrCancelledJobId: String? = null

    init {
        val loaded = loadQueueFromDisk().map { job ->
            // If process died or phone restarted mid-job, turn RUNNING back into QUEUED preserving exact page progress.
            if (job.status == TranslationJobStatus.RUNNING) {
                job.copy(
                    status = TranslationJobStatus.QUEUED,
                    detail = if (job.completedPages > 0) {
                        "Will resume from page ${job.completedPages + 1} of ${job.totalPages}"
                    } else {
                        "Waiting to resume..."
                    }
                )
            } else {
                job
            }
        }
        _jobs.value = loaded
        persistQueueLocked(loaded)
    }

    fun getJobDir(jobId: String): File = File(jobsRootDir, "job_$jobId")

    /** Returns `true` if newly added, `false` if this PDF is already active/queued. */
    fun enqueue(book: PdfBookEntity): Boolean {
        val added: Boolean
        synchronized(lock) {
            val current = _jobs.value
            val existingActive = current.any {
                it.sourceBookId == book.id &&
                    (it.status == TranslationJobStatus.QUEUED || it.status == TranslationJobStatus.RUNNING)
            }
            if (existingActive) {
                added = false
            } else {
                val jobId = UUID.randomUUID().toString().replace("-", "").take(12)
                val newJob = TranslationJob(
                    jobId = jobId,
                    sourceBookId = book.id,
                    sourceTitle = book.title,
                    sourceFileName = book.fileName,
                    totalPages = book.pageCount.coerceAtLeast(1),
                    completedPages = 0,
                    progressPercent = 0,
                    etaSeconds = ((book.pageCount * 480L) / 1000L).toInt().coerceAtLeast(1),
                    detail = "Queued — waiting to start...",
                    status = TranslationJobStatus.QUEUED
                )
                val updated = current + newJob
                _jobs.value = updated
                persistQueueLocked(updated)
                added = true
            }
        }
        if (added) {
            startForegroundServiceIfNeeded()
        }
        return added
    }

    fun pauseJob(jobId: String) {
        synchronized(lock) {
            val updated = _jobs.value.map { job ->
                if (job.jobId == jobId && (job.status == TranslationJobStatus.RUNNING || job.status == TranslationJobStatus.QUEUED)) {
                    if (job.status == TranslationJobStatus.RUNNING) {
                        pausedOrCancelledJobId = jobId
                    }
                    job.copy(
                        status = TranslationJobStatus.PAUSED,
                        detail = if (job.completedPages > 0) {
                            "Paused at page ${job.completedPages} of ${job.totalPages}"
                        } else {
                            "Paused"
                        }
                    )
                } else {
                    job
                }
            }
            _jobs.value = updated
            persistQueueLocked(updated)
        }
    }

    fun resumeJob(jobId: String) {
        var shouldStart = false
        synchronized(lock) {
            if (pausedOrCancelledJobId == jobId) {
                pausedOrCancelledJobId = null
            }
            val updated = _jobs.value.map { job ->
                if (job.jobId == jobId &&
                    (job.status == TranslationJobStatus.PAUSED || job.status == TranslationJobStatus.FAILED)
                ) {
                    shouldStart = true
                    job.copy(
                        status = TranslationJobStatus.QUEUED,
                        errorMessage = null,
                        detail = if (job.completedPages > 0) {
                            "Queued to resume from page ${job.completedPages + 1}..."
                        } else {
                            "Queued — waiting to start..."
                        }
                    )
                } else {
                    job
                }
            }
            _jobs.value = updated
            persistQueueLocked(updated)
        }
        if (shouldStart) {
            startForegroundServiceIfNeeded()
        }
    }

    fun cancelAndRemoveJob(jobId: String) {
        synchronized(lock) {
            val target = _jobs.value.firstOrNull { it.jobId == jobId }
            if (target?.status == TranslationJobStatus.RUNNING) {
                pausedOrCancelledJobId = jobId
            }
            val updated = _jobs.value.filterNot { it.jobId == jobId }
            _jobs.value = updated
            persistQueueLocked(updated)
        }
        runCatching { getJobDir(jobId).deleteRecursively() }
    }

    fun dismissCompleted(jobId: String) {
        synchronized(lock) {
            val updated = _jobs.value.filterNot {
                it.jobId == jobId && it.status == TranslationJobStatus.COMPLETED
            }
            _jobs.value = updated
            persistQueueLocked(updated)
        }
    }

    /** Called on app launch so interrupted/queued jobs resume right where they stopped. */
    fun resumePendingIfAny() {
        val hasPending = synchronized(lock) {
            _jobs.value.any {
                it.status == TranslationJobStatus.QUEUED || it.status == TranslationJobStatus.RUNNING
            }
        }
        if (hasPending) {
            startForegroundServiceIfNeeded()
        }
    }

    internal fun shouldStopJob(jobId: String): Boolean {
        return synchronized(lock) {
            pausedOrCancelledJobId == jobId || _jobs.value.none {
                it.jobId == jobId && it.status == TranslationJobStatus.RUNNING
            }
        }
    }

    internal fun takeNextQueuedJob(): TranslationJob? {
        synchronized(lock) {
            val current = _jobs.value
            val running = current.firstOrNull { it.status == TranslationJobStatus.RUNNING }
            if (running != null) return running
            val next = current.firstOrNull { it.status == TranslationJobStatus.QUEUED } ?: return null
            val started = next.copy(
                status = TranslationJobStatus.RUNNING,
                errorMessage = null,
                detail = if (next.completedPages > 0) {
                    "Resuming from page ${next.completedPages + 1} of ${next.totalPages}..."
                } else {
                    "Preparing \"${next.sourceTitle}\"..."
                }
            )
            pausedOrCancelledJobId = null
            val updated = current.map { if (it.jobId == next.jobId) started else it }
            _jobs.value = updated
            persistQueueLocked(updated)
            return started
        }
    }

    internal fun countRemainingPending(excludeJobId: String? = null): Int {
        return _jobs.value.count {
            it.jobId != excludeJobId && it.status == TranslationJobStatus.QUEUED
        }
    }

    internal fun updateProgress(
        jobId: String,
        completedPages: Int,
        progressPct: Int,
        etaSeconds: Int,
        detail: String
    ) {
        synchronized(lock) {
            val updated = _jobs.value.map { job ->
                if (job.jobId == jobId && job.status == TranslationJobStatus.RUNNING) {
                    job.copy(
                        completedPages = completedPages,
                        progressPercent = progressPct,
                        etaSeconds = etaSeconds,
                        detail = detail
                    )
                } else {
                    job
                }
            }
            _jobs.value = updated
            // Persist checkpoint on every finished page so sudden power loss keeps exact progress.
            persistQueueLocked(updated)
        }
    }

    internal fun markPaused(jobId: String, completedPages: Int) {
        synchronized(lock) {
            if (pausedOrCancelledJobId == jobId) {
                pausedOrCancelledJobId = null
            }
            // If user cancelled (removed), keep it removed.
            val exists = _jobs.value.any { it.jobId == jobId }
            if (!exists) return
            val updated = _jobs.value.map { job ->
                if (job.jobId == jobId) {
                    job.copy(
                        completedPages = completedPages,
                        progressPercent = if (job.totalPages > 0) {
                            ((completedPages.toFloat() / job.totalPages.toFloat()) * 94f).toInt().coerceIn(0, 94)
                        } else 0,
                        status = TranslationJobStatus.PAUSED,
                        detail = if (completedPages > 0) {
                            "Paused at page $completedPages of ${job.totalPages}"
                        } else {
                            "Paused"
                        }
                    )
                } else {
                    job
                }
            }
            _jobs.value = updated
            persistQueueLocked(updated)
        }
    }

    internal fun markCompleted(jobId: String, hindiTitle: String) {
        synchronized(lock) {
            val updated = _jobs.value.map { job ->
                if (job.jobId == jobId) {
                    job.copy(
                        completedPages = job.totalPages,
                        progressPercent = 100,
                        etaSeconds = 0,
                        status = TranslationJobStatus.COMPLETED,
                        completedHindiTitle = hindiTitle,
                        detail = "Saved in My Books!",
                        errorMessage = null
                    )
                } else {
                    job
                }
            }
            _jobs.value = updated
            persistQueueLocked(updated)
        }
    }

    internal fun markFailed(jobId: String, errorMessage: String, completedPages: Int) {
        synchronized(lock) {
            if (pausedOrCancelledJobId == jobId) {
                pausedOrCancelledJobId = null
            }
            val exists = _jobs.value.any { it.jobId == jobId }
            if (!exists) return
            val updated = _jobs.value.map { job ->
                if (job.jobId == jobId) {
                    job.copy(
                        completedPages = completedPages,
                        status = TranslationJobStatus.FAILED,
                        errorMessage = errorMessage,
                        detail = errorMessage
                    )
                } else {
                    job
                }
            }
            _jobs.value = updated
            persistQueueLocked(updated)
        }
    }

    private fun startForegroundServiceIfNeeded() {
        runCatching {
            val intent = Intent(appContext, TranslationForegroundService::class.java).apply {
                action = TranslationForegroundService.ACTION_START_QUEUE
            }
            ContextCompat.startForegroundService(appContext, intent)
        }
    }

    private fun loadQueueFromDisk(): List<TranslationJob> {
        if (!queueFile.exists()) return emptyList()
        return runCatching {
            val array = JSONArray(queueFile.readText())
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val status = runCatching {
                        TranslationJobStatus.valueOf(obj.optString("status", TranslationJobStatus.QUEUED.name))
                    }.getOrDefault(TranslationJobStatus.QUEUED)
                    add(
                        TranslationJob(
                            jobId = obj.getString("jobId"),
                            sourceBookId = obj.getLong("sourceBookId"),
                            sourceTitle = obj.getString("sourceTitle"),
                            sourceFileName = obj.getString("sourceFileName"),
                            totalPages = obj.optInt("totalPages", 1).coerceAtLeast(1),
                            completedPages = obj.optInt("completedPages", 0).coerceAtLeast(0),
                            progressPercent = obj.optInt("progressPercent", 0).coerceIn(0, 100),
                            etaSeconds = obj.optInt("etaSeconds", 0).coerceAtLeast(0),
                            detail = obj.optString("detail", ""),
                            status = status,
                            completedHindiTitle = obj.optString("completedHindiTitle").takeIf { it.isNotBlank() },
                            errorMessage = obj.optString("errorMessage").takeIf { it.isNotBlank() },
                            createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persistQueueLocked(list: List<TranslationJob>) {
        val array = JSONArray()
        list.forEach { job ->
            val obj = JSONObject()
                .put("jobId", job.jobId)
                .put("sourceBookId", job.sourceBookId)
                .put("sourceTitle", job.sourceTitle)
                .put("sourceFileName", job.sourceFileName)
                .put("totalPages", job.totalPages)
                .put("completedPages", job.completedPages)
                .put("progressPercent", job.progressPercent)
                .put("etaSeconds", job.etaSeconds)
                .put("detail", job.detail)
                .put("status", job.status.name)
                .put("completedHindiTitle", job.completedHindiTitle ?: "")
                .put("errorMessage", job.errorMessage ?: "")
                .put("createdAt", job.createdAt)
            array.put(obj)
        }
        val tmp = File(jobsRootDir, "queue.json.tmp")
        runCatching {
            tmp.writeText(array.toString())
            if (!tmp.renameTo(queueFile)) {
                tmp.copyTo(queueFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    companion object {
        @Volatile
        private var INSTANCE: TranslationJobManager? = null

        fun getInstance(context: Context): TranslationJobManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: TranslationJobManager(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
