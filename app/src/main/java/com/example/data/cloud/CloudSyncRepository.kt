package com.example.data.cloud

import android.content.Context
import android.util.Log
import com.example.data.model.AppSettings
import com.example.data.model.PdfBookEntity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

private const val SYNC_TAG = "CloudSyncRepo"
private const val READER_PREF_DOC_ID = "reader"

class CloudSyncRepository(
    context: Context,
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {
    private val appContext = context.applicationContext

    private val databaseId: String? = runCatching {
        val resId = appContext.resources.getIdentifier(
            "firestore_database_id",
            "string",
            appContext.packageName
        )
        if (resId == 0) null
        else appContext.getString(resId).trim().takeIf { it.isNotEmpty() }
    }.getOrNull()

    private val firestore: FirebaseFirestore? by lazy {
        val dbId = databaseId ?: run {
            Log.e(SYNC_TAG, "Missing firestore_database_id resource")
            return@lazy null
        }
        runCatching {
            FirebaseFirestore.getInstance(dbId)
        }.onFailure { e ->
            Log.e(SYNC_TAG, "Failed to initialize Firestore for database '$dbId'", e)
        }.getOrNull()
    }

    private fun requireDb(): FirebaseFirestore =
        firestore ?: throw IllegalStateException("Cloud sync database is not configured.")

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        check(!uid.isNullOrBlank()) { "User must be signed in before syncing." }
        return uid
    }

    suspend fun upsertUserProfile(user: FirebaseUser): Result<Unit> {
        val path = "users/${user.uid}"
        return try {
            val db = requireDb()
            val ref = db.collection("users").document(user.uid)
            val snapshot = ref.get().await()
            val cleanName = user.displayName?.trim()?.take(120)
            val cleanEmail = user.email?.trim()?.take(254)
            if (!snapshot.exists()) {
                val payload = mapOf<String, Any?>(
                    "userId" to user.uid,
                    "displayName" to cleanName,
                    "email" to cleanEmail,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                ref.set(payload).await()
            } else {
                val updates = mutableMapOf<String, Any>(
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                if (cleanName != null) updates["displayName"] = cleanName
                if (cleanEmail != null) updates["email"] = cleanEmail
                ref.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun syncBookProgress(book: PdfBookEntity): Result<Unit> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val bookKey = computeBookSyncKey(book.title, book.pageCount)
        val path = "users/$uid/bookProgress/$bookKey"
        return try {
            val db = requireDb()
            val ref = db.collection("users")
                .document(uid)
                .collection("bookProgress")
                .document(bookKey)

            val safeTitle = book.title.trim().ifEmpty { "Untitled PDF" }.take(300)
            val safeFileName = book.fileName.trim().ifEmpty { "document.pdf" }.take(255)
            val safePageCount = book.pageCount.coerceIn(1, 50000)
            val safeLastPage = book.lastPage.coerceIn(1, safePageCount)
            val safeBookmarkPage = book.bookmarkPage?.coerceIn(1, safePageCount)
            val safeBookmarkX = book.bookmarkX.toDouble().let { if (it.isFinite()) it.coerceIn(0.0, 1.0) else 0.5 }
            val safeBookmarkY = book.bookmarkY.toDouble().let { if (it.isFinite()) it.coerceIn(0.0, 1.0) else 0.5 }
            val safeLastReadAt = book.lastReadAt.coerceAtLeast(0L)

            val existing = ref.get().await()
            if (!existing.exists()) {
                val payload = mapOf<String, Any?>(
                    "userId" to uid,
                    "title" to safeTitle,
                    "fileName" to safeFileName,
                    "pageCount" to safePageCount,
                    "lastPage" to safeLastPage,
                    "lastReadAt" to safeLastReadAt,
                    "bookmarkPage" to safeBookmarkPage,
                    "bookmarkX" to safeBookmarkX,
                    "bookmarkY" to safeBookmarkY,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                ).filterValues { it != null }
                ref.set(payload).await()
            } else {
                val updates = mapOf<String, Any?>(
                    "title" to safeTitle,
                    "fileName" to safeFileName,
                    "pageCount" to safePageCount,
                    "lastPage" to safeLastPage,
                    "lastReadAt" to safeLastReadAt,
                    "bookmarkPage" to safeBookmarkPage,
                    "bookmarkX" to safeBookmarkX,
                    "bookmarkY" to safeBookmarkY,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                ref.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun syncAllBooksProgress(books: List<PdfBookEntity>): Result<Int> {
        var synced = 0
        for (book in books) {
            val result = syncBookProgress(book)
            if (result.isSuccess) {
                synced++
            } else {
                return Result.failure(result.exceptionOrNull() ?: IllegalStateException("Sync failed"))
            }
        }
        return Result.success(synced)
    }

    fun observeBookProgress(userId: String): Flow<List<CloudBookProgress>> = callbackFlow {
        if (userId.isBlank() || auth.currentUser?.uid != userId) {
            close()
            return@callbackFlow
        }
        val db = firestore ?: run {
            close(IllegalStateException("Cloud sync database is not configured."))
            return@callbackFlow
        }
        val path = "users/$userId/bookProgress"
        val registration: ListenerRegistration = db.collection("users")
            .document(userId)
            .collection("bookProgress")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    handleFirestoreError(error, OperationType.LIST, path)
                    close(error)
                    return@addSnapshotListener
                }
                val items = snapshot?.documents?.mapNotNull { doc ->
                    runCatching {
                        doc.toObject(CloudBookProgress::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    }.getOrNull()
                }.orEmpty()
                trySend(items)
            }
        awaitClose { registration.remove() }
    }

    suspend fun syncPreferences(settings: AppSettings): Result<Unit> {
        val uid = runCatching { requireUserId() }.getOrElse { return Result.failure(it) }
        val path = "users/$uid/preferences/$READER_PREF_DOC_ID"
        return try {
            val db = requireDb()
            val ref = db.collection("users")
                .document(uid)
                .collection("preferences")
                .document(READER_PREF_DOC_ID)

            val existing = ref.get().await()
            if (!existing.exists()) {
                val payload = mapOf<String, Any>(
                    "userId" to uid,
                    "dimLightLevel" to settings.dimLightLevel.coerceIn(-5, 5),
                    "eyeCareLevel" to settings.eyeCareLevel.coerceIn(0, 5),
                    "readingType" to settings.readingType.name,
                    "themeMode" to settings.themeMode.name,
                    "soundEnabled" to settings.isSoundEnabled,
                    "readerLandscape" to settings.isReaderLandscape,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                ref.set(payload).await()
            } else {
                val updates = mapOf<String, Any>(
                    "dimLightLevel" to settings.dimLightLevel.coerceIn(-5, 5),
                    "eyeCareLevel" to settings.eyeCareLevel.coerceIn(0, 5),
                    "readingType" to settings.readingType.name,
                    "themeMode" to settings.themeMode.name,
                    "soundEnabled" to settings.isSoundEnabled,
                    "readerLandscape" to settings.isReaderLandscape,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                ref.update(updates).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observePreferences(userId: String): Flow<CloudReaderPreferences?> = callbackFlow {
        if (userId.isBlank() || auth.currentUser?.uid != userId) {
            close()
            return@callbackFlow
        }
        val db = firestore ?: run {
            close(IllegalStateException("Cloud sync database is not configured."))
            return@callbackFlow
        }
        val path = "users/$userId/preferences/$READER_PREF_DOC_ID"
        val registration: ListenerRegistration = db.collection("users")
            .document(userId)
            .collection("preferences")
            .document(READER_PREF_DOC_ID)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    handleFirestoreError(error, OperationType.GET, path)
                    close(error)
                    return@addSnapshotListener
                }
                val prefs = snapshot?.takeIf { it.exists() }?.let { doc ->
                    runCatching {
                        doc.toObject(CloudReaderPreferences::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    }.getOrNull()
                }
                trySend(prefs)
            }
        awaitClose { registration.remove() }
    }
}
