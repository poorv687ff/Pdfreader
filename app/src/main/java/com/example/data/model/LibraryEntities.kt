package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val orderIndex: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "pdf_books")
data class PdfBookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val fileName: String,
    val coverFileName: String? = null,
    val pageCount: Int = 1,
    val lastPage: Int = 1,
    val folderId: Long? = null,
    val orderIndex: Int = 0,
    val lastReadAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    // Persisted single draggable bookmark location (normalized 0f..1f on page)
    val bookmarkPage: Int? = null,
    val bookmarkX: Float = 0.5f,
    val bookmarkY: Float = 0.5f
) {
    /** Rounded integer reading progress percentage (0..100, no decimals). */
    val progressPercent: Int
        get() {
            if (pageCount <= 0) return 0
            if (lastReadAt == 0L && lastPage <= 1) return 0
            val clamped = lastPage.coerceIn(1, pageCount)
            if (clamped == 1 && pageCount > 1 && lastReadAt == 0L) return 0
            return ((clamped.toDouble() / pageCount.toDouble()) * 100.0)
                .let { Math.round(it).toInt() }
                .coerceIn(0, 100)
        }
}
