package com.example.data.cloud

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp
import java.security.MessageDigest

@Keep
@IgnoreExtraProperties
data class CloudUserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String? = null,
    val email: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudBookProgress(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val fileName: String = "",
    val pageCount: Int = 1,
    val lastPage: Int = 1,
    val lastReadAt: Long = 0L,
    val bookmarkPage: Int? = null,
    val bookmarkX: Double = 0.5,
    val bookmarkY: Double = 0.5,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudReaderPreferences(
    @DocumentId val id: String = "",
    val userId: String = "",
    val dimLightLevel: Int = 0,
    val eyeCareLevel: Int = 0,
    val readingType: String = "BOOK",
    val themeMode: String = "DARK",
    val soundEnabled: Boolean = true,
    val readerLandscape: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

/**
 * Generates a deterministic, rules-safe Firestore document ID (matches `^[a-zA-Z0-9_-]{1,128}$`)
 * based on normalized book title and page count so reading progress survives reinstall and
 * matches across devices even when local PDF UUID filenames differ.
 */
fun computeBookSyncKey(title: String, pageCount: Int): String {
    val normalized = "${title.trim().lowercase()}|${pageCount.coerceAtLeast(1)}"
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(normalized.toByteArray(Charsets.UTF_8))
    val hex = digest.take(12).joinToString("") { "%02x".format(it) }
    return "b_$hex"
}
