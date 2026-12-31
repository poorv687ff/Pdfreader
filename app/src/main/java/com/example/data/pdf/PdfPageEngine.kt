package com.example.data.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Thread-safe PDF page renderer powered by Android's native [PdfRenderer].
 * Caches rendered full pages and thumbnails in an in-memory [LruCache].
 */
class PdfPageEngine(private val context: Context) {

    private val mutex = Mutex()
    private val maxCacheKb = (Runtime.getRuntime().maxMemory() / 1024L / 6L).toInt().coerceIn(8192, 65536)
    private val pageCache = object : LruCache<String, Bitmap>(maxCacheKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    private var currentFilePath: String? = null
    private var fileDescriptor: ParcelFileDescriptor? = null
    private var pdfRenderer: PdfRenderer? = null

    fun pdfsDir(): File = File(context.filesDir, "pdfs").apply { mkdirs() }
    fun coversDir(): File = File(context.filesDir, "covers").apply { mkdirs() }

    fun getPdfFile(fileName: String): File = File(pdfsDir(), fileName)
    fun getCoverFile(coverFileName: String): File = File(coversDir(), coverFileName)

    /**
     * Opens a PDF file briefly to extract total page count and save a crisp cover PNG for Page 1.
     */
    suspend fun extractMetadataAndCover(pdfFile: File, coverFileName: String): Pair<Int, String?> =
        withContext(Dispatchers.IO) {
            var pfd: ParcelFileDescriptor? = null
            var renderer: PdfRenderer? = null
            try {
                pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
                renderer = PdfRenderer(pfd)
                val count = renderer.pageCount.coerceAtLeast(1)
                val coverFile = getCoverFile(coverFileName)
                if (renderer.pageCount > 0) {
                    val page = renderer.openPage(0)
                    try {
                        val targetWidth = 420
                        val aspect = page.height.toFloat() / page.width.toFloat().coerceAtLeast(1f)
                        val targetHeight = (targetWidth * aspect).toInt().coerceIn(300, 760)
                        val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                        Canvas(bitmap).drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        FileOutputStream(coverFile).use { out ->
                            bitmap.compress(Bitmap.CompressFormat.JPEG, 86, out)
                        }
                        bitmap.recycle()
                    } finally {
                        page.close()
                    }
                    count to coverFileName
                } else {
                    count to null
                }
            } catch (_: Exception) {
                1 to null
            } finally {
                runCatching { renderer?.close() }
                runCatching { pfd?.close() }
            }
        }

    /**
     * Renders a single 1-indexed page to a crisp [Bitmap].
     * Uses white background fill since PDF pages often have transparent backgrounds.
     */
    suspend fun renderPage(
        fileName: String,
        pageNumber: Int,
        targetWidth: Int,
        isThumbnail: Boolean = false
    ): Bitmap? = withContext(Dispatchers.IO) {
        val clampedWidth = targetWidth.coerceIn(120, 1800)
        val bucketWidth = if (isThumbnail) 240 else ((clampedWidth + 159) / 160) * 160
        val cacheKey = "${fileName}_${pageNumber}_${if (isThumbnail) "t" else "f"}_$bucketWidth"

        pageCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return@withContext it }

        val pdfFile = getPdfFile(fileName)
        if (!pdfFile.exists()) return@withContext null

        mutex.withLock {
            pageCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return@withLock it }

            try {
                ensureRendererLocked(pdfFile)
                val renderer = pdfRenderer ?: return@withLock null
                val zeroIdx = (pageNumber - 1).coerceIn(0, (renderer.pageCount - 1).coerceAtLeast(0))
                if (renderer.pageCount <= 0) return@withLock null

                val page = renderer.openPage(zeroIdx)
                try {
                    val aspect = page.height.toFloat() / page.width.toFloat().coerceAtLeast(1f)
                    val renderWidth = bucketWidth
                    val renderHeight = (renderWidth * aspect).toInt().coerceIn(100, 2600)
                    val bitmap = Bitmap.createBitmap(renderWidth, renderHeight, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bitmap)
                    canvas.drawColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    pageCache.put(cacheKey, bitmap)
                    bitmap
                } finally {
                    page.close()
                }
            } catch (_: Exception) {
                closeRendererLocked()
                null
            }
        }
    }

    fun getCachedPageSync(fileName: String, pageNumber: Int, targetWidth: Int): Bitmap? {
        val clampedWidth = targetWidth.coerceIn(120, 1800)
        val bucketWidth = ((clampedWidth + 159) / 160) * 160
        val key = "${fileName}_${pageNumber}_f_$bucketWidth"
        return pageCache.get(key)?.takeIf { !it.isRecycled }
    }

    suspend fun getCachedPageOrNull(fileName: String, pageNumber: Int, targetWidth: Int): Bitmap? =
        getCachedPageSync(fileName, pageNumber, targetWidth)

    /**
     * Renders a single 1-indexed page into a fresh, uncached [Bitmap] suitable for OCR/translation.
     * Caller owns and should recycle the returned bitmap after use.
     */
    suspend fun renderPageForOcr(
        fileName: String,
        pageNumber: Int,
        targetWidth: Int = 960
    ): Bitmap? = withContext(Dispatchers.IO) {
        val pdfFile = getPdfFile(fileName)
        if (!pdfFile.exists()) return@withContext null

        mutex.withLock {
            try {
                ensureRendererLocked(pdfFile)
                val renderer = pdfRenderer ?: return@withLock null
                if (renderer.pageCount <= 0) return@withLock null
                val zeroIdx = (pageNumber - 1).coerceIn(0, renderer.pageCount - 1)
                val page = renderer.openPage(zeroIdx)
                try {
                    val renderWidth = targetWidth.coerceIn(480, 1280)
                    val aspect = page.height.toFloat() / page.width.toFloat().coerceAtLeast(1f)
                    val renderHeight = (renderWidth * aspect).toInt().coerceIn(320, 1800)
                    val bitmap = Bitmap.createBitmap(renderWidth, renderHeight, Bitmap.Config.ARGB_8888)
                    Canvas(bitmap).drawColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                } finally {
                    page.close()
                }
            } catch (_: Exception) {
                closeRendererLocked()
                null
            }
        }
    }

    /**
     * Returns the native (widthPt, heightPt) of the given 1-indexed page, defaulting to A4 (595x842).
     */
    suspend fun getPageDimensionsPt(
        fileName: String,
        pageNumber: Int
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val pdfFile = getPdfFile(fileName)
        if (!pdfFile.exists()) return@withContext 595 to 842
        mutex.withLock {
            try {
                ensureRendererLocked(pdfFile)
                val renderer = pdfRenderer ?: return@withLock 595 to 842
                if (renderer.pageCount <= 0) return@withLock 595 to 842
                val zeroIdx = (pageNumber - 1).coerceIn(0, renderer.pageCount - 1)
                val page = renderer.openPage(zeroIdx)
                try {
                    page.width.coerceIn(200, 1400) to page.height.coerceIn(200, 1800)
                } finally {
                    page.close()
                }
            } catch (_: Exception) {
                595 to 842
            }
        }
    }

    fun getAspectRatioOrDefault(fileName: String, defaultRatio: Float = 0.707f): Float {
        return defaultRatio
    }

    suspend fun evictFileCache(fileName: String) = mutex.withLock {
        val prefix = "${fileName}_"
        val snapshot = pageCache.snapshot()
        snapshot.keys.filter { it.startsWith(prefix) }.forEach { pageCache.remove(it) }
        if (currentFilePath == getPdfFile(fileName).absolutePath) {
            closeRendererLocked()
        }
    }

    fun close() {
        runCatching { pdfRenderer?.close() }
        runCatching { fileDescriptor?.close() }
        pdfRenderer = null
        fileDescriptor = null
        currentFilePath = null
        pageCache.evictAll()
    }

    private fun ensureRendererLocked(file: File) {
        if (currentFilePath == file.absolutePath && pdfRenderer != null) return
        closeRendererLocked()
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(pfd)
        fileDescriptor = pfd
        pdfRenderer = renderer
        currentFilePath = file.absolutePath
    }

    private fun closeRendererLocked() {
        runCatching { pdfRenderer?.close() }
        runCatching { fileDescriptor?.close() }
        pdfRenderer = null
        fileDescriptor = null
        currentFilePath = null
    }
}
