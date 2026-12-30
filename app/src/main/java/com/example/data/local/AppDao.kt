package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.example.data.model.FolderEntity
import com.example.data.model.PdfBookEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY orderIndex ASC, createdAt ASC")
    fun observeAllFolders(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders ORDER BY orderIndex ASC, createdAt ASC")
    suspend fun getAllFoldersOnce(): List<FolderEntity>

    @Query("SELECT COALESCE(MAX(orderIndex), -1) FROM folders")
    suspend fun getMaxOrderIndex(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFolder(folder: FolderEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFolders(folders: List<FolderEntity>)

    @Query("UPDATE folders SET name = :newName WHERE id = :folderId")
    suspend fun renameFolder(folderId: Long, newName: String)

    @Query("DELETE FROM folders WHERE id = :folderId")
    suspend fun deleteFolderById(folderId: Long)

    @Query("DELETE FROM folders")
    suspend fun clearAllFolders()
}

@Dao
interface PdfBookDao {
    @Query("SELECT * FROM pdf_books ORDER BY folderId IS NOT NULL, orderIndex ASC, createdAt DESC")
    fun observeAllBooks(): Flow<List<PdfBookEntity>>

    @Query("SELECT * FROM pdf_books WHERE folderId IS NULL ORDER BY orderIndex ASC, createdAt DESC")
    fun observeUnfiledBooks(): Flow<List<PdfBookEntity>>

    @Query("SELECT * FROM pdf_books WHERE folderId = :folderId ORDER BY orderIndex ASC, createdAt ASC")
    fun observeBooksInFolder(folderId: Long): Flow<List<PdfBookEntity>>

    @Query("SELECT * FROM pdf_books ORDER BY createdAt ASC")
    suspend fun getAllBooksOnce(): List<PdfBookEntity>

    @Query("SELECT * FROM pdf_books WHERE id = :bookId LIMIT 1")
    suspend fun getBookById(bookId: Long): PdfBookEntity?

    @Query("SELECT COUNT(*) FROM pdf_books WHERE folderId = :folderId")
    suspend fun countBooksInFolder(folderId: Long): Int

    @Query("SELECT COALESCE(MAX(orderIndex), -1) FROM pdf_books WHERE folderId = :folderId")
    suspend fun getMaxOrderInFolder(folderId: Long): Int

    @Query("SELECT COALESCE(MAX(orderIndex), -1) FROM pdf_books WHERE folderId IS NULL")
    suspend fun getMaxOrderUnfiled(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBook(book: PdfBookEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBooks(books: List<PdfBookEntity>)

    @Query("UPDATE pdf_books SET title = :newTitle WHERE id = :bookId")
    suspend fun renameBook(bookId: Long, newTitle: String)

    @Query("UPDATE pdf_books SET folderId = :folderId, orderIndex = :orderIndex WHERE id = :bookId")
    suspend fun moveBookToFolder(bookId: Long, folderId: Long?, orderIndex: Int)

    @Query("UPDATE pdf_books SET orderIndex = :orderIndex WHERE id = :bookId")
    suspend fun updateBookOrder(bookId: Long, orderIndex: Int)

    @Transaction
    suspend fun updateBooksOrder(orderedIds: List<Long>) {
        orderedIds.forEachIndexed { index, id ->
            updateBookOrder(id, index)
        }
    }

    @Query("UPDATE pdf_books SET lastPage = :page, lastReadAt = :timestamp WHERE id = :bookId")
    suspend fun updateReadingProgress(bookId: Long, page: Int, timestamp: Long = System.currentTimeMillis())

    @Query("UPDATE pdf_books SET bookmarkPage = :page, bookmarkX = :x, bookmarkY = :y WHERE id = :bookId")
    suspend fun updateBookmark(bookId: Long, page: Int?, x: Float, y: Float)

    @Query("DELETE FROM pdf_books WHERE id = :bookId")
    suspend fun deleteBookById(bookId: Long)

    @Query("SELECT * FROM pdf_books WHERE fileName IN (:fileNames)")
    suspend fun getBooksByFileNames(fileNames: List<String>): List<PdfBookEntity>

    @Query("DELETE FROM pdf_books WHERE fileName IN (:fileNames)")
    suspend fun deleteBooksByFileNames(fileNames: List<String>)

    @Query("DELETE FROM pdf_books")
    suspend fun clearAllBooks()
}
