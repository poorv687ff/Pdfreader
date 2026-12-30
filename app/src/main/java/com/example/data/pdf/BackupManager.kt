package com.example.data.pdf

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.R
import com.example.data.model.AppSettings
import com.example.data.model.BackupFolder
import com.example.data.model.BackupManifest
import com.example.data.model.BackupPdf
import com.example.data.model.BackupSettings
import com.example.data.model.FolderEntity
import com.example.data.model.PdfBookEntity
import com.example.data.model.ReadingType
import com.example.data.model.ThemeMode
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class RestoredBackupData(
    val folders: List<FolderEntity>,
    val books: List<PdfBookEntity>,
    val settings: AppSettings
)

/**
 * Handles streaming ZIP backup export and restore via Android Storage Access Framework (SAF),
 * reporting live progress to both the app UI and a system notification progress bar.
 */
class BackupManager(
    private val context: Context,
    private val pdfPageEngine: PdfPageEngine
) {
    private val channelId = "flipshelf_backup_channel"
    private val notificationId = 7102

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()
    private val manifestAdapter = moshi.adapter(BackupManifest::class.java)

    init {
        ensureNotificationChannel()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                context.getString(R.string.backup_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.backup_channel_desc)
                setShowBadge(false)
            }
            val nm = context.getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun postProgressNotification(title: String, text: String, progress: Int, indeterminate: Boolean = false, finished: Boolean = false) {
        runCatching {
            val builder = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.stat_sys_download.takeIf { !finished } ?: android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOnlyAlertOnce(true)
                .setOngoing(!finished)
                .setAutoCancel(finished)

            if (!finished) {
                builder.setProgress(100, progress.coerceIn(0, 100), indeterminate)
            } else {
                builder.setProgress(0, 0, false)
            }

            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        }
    }

    suspend fun saveBackup(
        targetUri: Uri,
        folders: List<FolderEntity>,
        books: List<PdfBookEntity>,
        settings: AppSettings,
        onProgress: (progress: Int, statusText: String) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            onProgress(2, "Preparing backup manifest...")
            postProgressNotification("Saving FlipShelf Backup", "Preparing files...", 2, true)

            val manifest = BackupManifest(
                version = 1,
                createdAt = System.currentTimeMillis(),
                folders = folders.map {
                    BackupFolder(it.id, it.name, it.orderIndex, it.createdAt)
                },
                pdfs = books.map {
                    BackupPdf(
                        id = it.id,
                        title = it.title,
                        fileName = it.fileName,
                        coverFileName = it.coverFileName,
                        pageCount = it.pageCount,
                        lastPage = it.lastPage,
                        folderId = it.folderId,
                        orderIndex = it.orderIndex,
                        lastReadAt = it.lastReadAt,
                        createdAt = it.createdAt,
                        bookmarkPage = it.bookmarkPage,
                        bookmarkX = it.bookmarkX,
                        bookmarkY = it.bookmarkY
                    )
                },
                settings = BackupSettings(
                    dimLightLevel = settings.dimLightLevel,
                    eyeCareLevel = settings.eyeCareLevel,
                    readingType = settings.readingType.name,
                    themeMode = settings.themeMode.name,
                    isSoundEnabled = settings.isSoundEnabled,
                    isReaderLandscape = settings.isReaderLandscape
                )
            )

            val manifestBytes = manifestAdapter.toJson(manifest).toByteArray(Charsets.UTF_8)
            val filesToPack = mutableListOf<Pair<String, File>>()
            books.forEach { book ->
                val pdf = pdfPageEngine.getPdfFile(book.fileName)
                if (pdf.exists()) filesToPack.add("pdfs/${book.fileName}" to pdf)
                book.coverFileName?.let { coverName ->
                    val cover = pdfPageEngine.getCoverFile(coverName)
                    if (cover.exists()) filesToPack.add("covers/$coverName" to cover)
                }
            }

            val totalBytes = manifestBytes.size.toLong() + filesToPack.sumOf { it.second.length().coerceAtLeast(1L) }
            var writtenBytes = 0L
            val buffer = ByteArray(16 * 1024)

            val rawOut = context.contentResolver.openOutputStream(targetUri)
                ?: throw IllegalStateException("Could not open backup destination.")

            ZipOutputStream(BufferedOutputStream(rawOut)).use { zipOut ->
                zipOut.putNextEntry(ZipEntry("backup_manifest.json"))
                zipOut.write(manifestBytes)
                zipOut.closeEntry()
                writtenBytes += manifestBytes.size

                filesToPack.forEachIndexed { idx, (entryName, file) ->
                    zipOut.putNextEntry(ZipEntry(entryName))
                    BufferedInputStream(FileInputStream(file)).use { input ->
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            zipOut.write(buffer, 0, read)
                            writtenBytes += read
                            val pct = ((writtenBytes.toDouble() / totalBytes.toDouble()) * 100.0).toInt().coerceIn(5, 99)
                            val label = "Packing file ${idx + 1} of ${filesToPack.size} ($pct%)"
                            onProgress(pct, label)
                            postProgressNotification("Saving FlipShelf Backup", label, pct)
                        }
                    }
                    zipOut.closeEntry()
                }
                zipOut.finish()
            }

            onProgress(100, "Backup saved successfully!")
            postProgressNotification("FlipShelf Backup Saved", "Saved ${books.size} PDFs and ${folders.size} folders.", 100, finished = true)
        }.onFailure { err ->
            postProgressNotification("Backup Failed", err.message ?: "Unable to save backup.", 0, finished = true)
        }
    }

    suspend fun loadBackup(
        sourceUri: Uri,
        onProgress: (progress: Int, statusText: String) -> Unit
    ): Result<RestoredBackupData> = withContext(Dispatchers.IO) {
        runCatching {
            onProgress(5, "Reading backup archive...")
            postProgressNotification("Restoring FlipShelf Backup", "Reading archive...", 5, true)

            val tempDir = File(context.cacheDir, "restore_tmp_${System.currentTimeMillis()}").apply { mkdirs() }
            try {
                val rawIn = context.contentResolver.openInputStream(sourceUri)
                    ?: throw IllegalStateException("Could not open selected backup file.")

                val buffer = ByteArray(16 * 1024)
                var extractedCount = 0

                ZipInputStream(BufferedInputStream(rawIn)).use { zipIn ->
                    var entry: ZipEntry? = zipIn.nextEntry
                    while (entry != null) {
                        val safeName = entry.name.replace("\\", "/")
                        if (!safeName.contains("..") && !entry.isDirectory) {
                            val outFile = File(tempDir, safeName)
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { out ->
                                var read: Int
                                while (zipIn.read(buffer).also { read = it } != -1) {
                                    out.write(buffer, 0, read)
                                }
                            }
                            extractedCount++
                            val pct = (10 + (extractedCount * 8)).coerceAtMost(75)
                            onProgress(pct, "Extracted $extractedCount files...")
                            postProgressNotification("Restoring FlipShelf Backup", "Extracted $extractedCount files...", pct)
                        }
                        zipIn.closeEntry()
                        entry = zipIn.nextEntry
                    }
                }

                val manifestFile = File(tempDir, "backup_manifest.json")
                if (!manifestFile.exists()) {
                    throw IllegalStateException("Selected file is not a valid FlipShelf backup.")
                }

                val manifest = manifestAdapter.fromJson(manifestFile.readText(Charsets.UTF_8))
                    ?: throw IllegalStateException("Backup manifest could not be read.")

                onProgress(82, "Restoring library files...")
                postProgressNotification("Restoring FlipShelf Backup", "Restoring PDFs & covers...", 82)

                val pdfDestDir = pdfPageEngine.pdfsDir()
                val coverDestDir = pdfPageEngine.coversDir()

                val restoredPdfsDir = File(tempDir, "pdfs")
                if (restoredPdfsDir.exists()) {
                    restoredPdfsDir.listFiles()?.forEach { src ->
                        src.copyTo(File(pdfDestDir, src.name), overwrite = true)
                    }
                }

                val restoredCoversDir = File(tempDir, "covers")
                if (restoredCoversDir.exists()) {
                    restoredCoversDir.listFiles()?.forEach { src ->
                        src.copyTo(File(coverDestDir, src.name), overwrite = true)
                    }
                }

                val folders = manifest.folders.map {
                    FolderEntity(
                        id = it.id,
                        name = it.name,
                        orderIndex = it.orderIndex,
                        createdAt = it.createdAt
                    )
                }

                val books = manifest.pdfs.map {
                    PdfBookEntity(
                        id = it.id,
                        title = it.title,
                        fileName = it.fileName,
                        coverFileName = it.coverFileName,
                        pageCount = it.pageCount,
                        lastPage = it.lastPage,
                        folderId = it.folderId,
                        orderIndex = it.orderIndex,
                        lastReadAt = it.lastReadAt,
                        createdAt = it.createdAt,
                        bookmarkPage = it.bookmarkPage,
                        bookmarkX = it.bookmarkX,
                        bookmarkY = it.bookmarkY
                    )
                }

                val s = manifest.settings
                val restoredSettings = AppSettings(
                    dimLightLevel = s.dimLightLevel.coerceIn(-5, 5),
                    eyeCareLevel = s.eyeCareLevel.coerceIn(0, 5),
                    readingType = runCatching { ReadingType.valueOf(s.readingType) }.getOrDefault(ReadingType.BOOK),
                    themeMode = runCatching { ThemeMode.valueOf(s.themeMode) }.getOrDefault(ThemeMode.LIGHT),
                    isSoundEnabled = s.isSoundEnabled,
                    isReaderLandscape = s.isReaderLandscape
                )

                onProgress(100, "Restore complete!")
                postProgressNotification("FlipShelf Restored", "Restored ${books.size} PDFs and ${folders.size} folders.", 100, finished = true)
                RestoredBackupData(folders, books, restoredSettings)
            } finally {
                tempDir.deleteRecursively()
            }
        }.onFailure { err ->
            postProgressNotification("Restore Failed", err.message ?: "Unable to restore backup.", 0, finished = true)
        }
    }
}
