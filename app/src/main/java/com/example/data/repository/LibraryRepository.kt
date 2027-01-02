package com.example.data.repository

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.local.FolderDao
import com.example.data.local.PdfBookDao
import com.example.data.model.FolderEntity
import com.example.data.model.PdfBookEntity
import com.example.data.pdf.PdfPageEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.FileOutputStream
import java.util.UUID

class LibraryRepository(
    private val context: Context,
    private val folderDao: FolderDao,
    private val pdfBookDao: PdfBookDao,
    private val pdfPageEngine: PdfPageEngine
) {
    val allFolders: Flow<List<FolderEntity>> = folderDao.observeAllFolders()
    val allBooks: Flow<List<PdfBookEntity>> = pdfBookDao.observeAllBooks()
    val unfiledBooks: Flow<List<PdfBookEntity>> = pdfBookDao.observeUnfiledBooks()

    fun booksInFolder(folderId: Long): Flow<List<PdfBookEntity>> = pdfBookDao.observeBooksInFolder(folderId)

    suspend fun getAllFoldersOnce(): List<FolderEntity> = folderDao.getAllFoldersOnce()
    suspend fun getAllBooksOnce(): List<PdfBookEntity> = pdfBookDao.getAllBooksOnce()

    suspend fun createFolder(name: String): Long = withContext(Dispatchers.IO) {
        val nextOrder = folderDao.getMaxOrderIndex() + 1
        folderDao.insertFolder(
            FolderEntity(
                name = name.trim().ifEmpty { "New Folder" },
                orderIndex = nextOrder
            )
        )
    }

    suspend fun renameFolder(folderId: Long, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isNotEmpty()) {
            folderDao.renameFolder(folderId, trimmed)
        }
    }

    /** Returns true if deleted, false if blocked because folder still has PDFs. */
    suspend fun tryDeleteFolder(folderId: Long): Boolean {
        val count = pdfBookDao.countBooksInFolder(folderId)
        if (count > 0) return false
        folderDao.deleteFolderById(folderId)
        return true
    }

    suspend fun importPdfs(
        uris: List<Uri>,
        onProgress: (done: Int, total: Int, title: String) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        var imported = 0
        val baseOrder = pdfBookDao.getMaxOrderUnfiled() + 1
        uris.forEachIndexed { idx, uri ->
            val rawName = resolveDisplayName(uri) ?: "Document ${idx + 1}.pdf"
            val title = rawName.removeSuffix(".pdf").removeSuffix(".PDF").trim().ifEmpty { "PDF ${idx + 1}" }
            onProgress(idx, uris.size, title)

            val uniqueId = UUID.randomUUID().toString().replace("-", "").take(12)
            val pdfFileName = "book_${uniqueId}.pdf"
            val coverFileName = "cover_${uniqueId}.jpg"
            val destFile = pdfPageEngine.getPdfFile(pdfFileName)

            runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(destFile).use { output ->
                        input.copyTo(output)
                    }
                } ?: return@runCatching

                val (pageCount, savedCover) = pdfPageEngine.extractMetadataAndCover(destFile, coverFileName)
                pdfBookDao.insertBook(
                    PdfBookEntity(
                        title = title,
                        fileName = pdfFileName,
                        coverFileName = savedCover,
                        pageCount = pageCount,
                        lastPage = 1,
                        folderId = null,
                        orderIndex = baseOrder + imported,
                        lastReadAt = 0L
                    )
                )
                imported++
            }.onFailure {
                destFile.delete()
            }
        }
        onProgress(uris.size, uris.size, "Done")
        imported
    }

    suspend fun renameBook(bookId: Long, newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isNotEmpty()) {
            pdfBookDao.renameBook(bookId, trimmed)
        }
    }

    suspend fun moveBookToFolder(bookId: Long, folderId: Long?) = withContext(Dispatchers.IO) {
        val nextOrder = if (folderId == null) {
            pdfBookDao.getMaxOrderUnfiled() + 1
        } else {
            pdfBookDao.getMaxOrderInFolder(folderId) + 1
        }
        pdfBookDao.moveBookToFolder(bookId, folderId, nextOrder)
    }

    suspend fun moveBooksToFolder(bookIds: List<Long>, folderId: Long?) = withContext(Dispatchers.IO) {
        var nextOrder = if (folderId == null) {
            pdfBookDao.getMaxOrderUnfiled() + 1
        } else {
            pdfBookDao.getMaxOrderInFolder(folderId) + 1
        }
        bookIds.forEach { id ->
            pdfBookDao.moveBookToFolder(id, folderId, nextOrder++)
        }
    }

    suspend fun reorderBooks(orderedIds: List<Long>) {
        pdfBookDao.updateBooksOrder(orderedIds)
    }

    suspend fun saveReadingProgress(bookId: Long, page: Int) {
        pdfBookDao.updateReadingProgress(bookId, page.coerceAtLeast(1), System.currentTimeMillis())
    }

    suspend fun saveBookmark(bookId: Long, page: Int?, x: Float, y: Float) {
        pdfBookDao.updateBookmark(bookId, page, x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
    }

    suspend fun applyCloudProgressAndBookmark(
        bookId: Long,
        lastPage: Int,
        lastReadAt: Long,
        bookmarkPage: Int?,
        bookmarkX: Float,
        bookmarkY: Float
    ) {
        pdfBookDao.updateReadingProgress(bookId, lastPage.coerceAtLeast(1), lastReadAt)
        pdfBookDao.updateBookmark(bookId, bookmarkPage, bookmarkX.coerceIn(0f, 1f), bookmarkY.coerceIn(0f, 1f))
    }

    suspend fun insertTranslatedBook(book: PdfBookEntity): Long = withContext(Dispatchers.IO) {
        val nextOrder = pdfBookDao.getMaxOrderUnfiled() + 1
        pdfBookDao.insertBook(book.copy(folderId = null, orderIndex = nextOrder))
    }

    suspend fun deleteBook(bookId: Long) = withContext(Dispatchers.IO) {
        val book = pdfBookDao.getBookById(bookId)
        if (book != null) {
            pdfPageEngine.evictFileCache(book.fileName)
            pdfPageEngine.getPdfFile(book.fileName).delete()
            book.coverFileName?.let { pdfPageEngine.getCoverFile(it).delete() }
        }
        pdfBookDao.deleteBookById(bookId)
    }

    suspend fun deleteBooks(bookIds: List<Long>) = withContext(Dispatchers.IO) {
        bookIds.forEach { id ->
            val book = pdfBookDao.getBookById(id)
            if (book != null) {
                pdfPageEngine.evictFileCache(book.fileName)
                pdfPageEngine.getPdfFile(book.fileName).delete()
                book.coverFileName?.let { pdfPageEngine.getCoverFile(it).delete() }
            }
            pdfBookDao.deleteBookById(id)
        }
    }

    suspend fun restoreFromBackup(folders: List<FolderEntity>, books: List<PdfBookEntity>) {
        folderDao.clearAllFolders()
        pdfBookDao.clearAllBooks()
        folderDao.insertFolders(folders)
        pdfBookDao.insertBooks(books)
    }

    suspend fun removeBooksByFileNames(fileNames: List<String>) = withContext(Dispatchers.IO) {
        val books = pdfBookDao.getBooksByFileNames(fileNames)
        books.forEach { book ->
            pdfPageEngine.evictFileCache(book.fileName)
            pdfPageEngine.getPdfFile(book.fileName).delete()
            book.coverFileName?.let { pdfPageEngine.getCoverFile(it).delete() }
        }
        if (books.isNotEmpty()) {
            pdfBookDao.deleteBooksByFileNames(fileNames)
        }
    }

    suspend fun insertStarterBooks(books: List<PdfBookEntity>) {
        pdfBookDao.insertBooks(books)
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val colIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (colIdx >= 0) cursor.getString(colIdx) else null
                } else null
            }
        }.getOrNull()
    }
}
