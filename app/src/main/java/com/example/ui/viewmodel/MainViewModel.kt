package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.cloud.CloudBookProgress
import com.example.data.cloud.CloudReaderPreferences
import com.example.data.cloud.CloudSyncRepository
import com.example.data.cloud.attemptAutoSignIn
import com.example.data.cloud.computeBookSyncKey
import com.example.data.cloud.performGoogleSignOut
import com.example.data.local.FlipShelfDatabase
import com.example.data.local.SettingsRepository
import com.example.data.model.AppSettings
import com.example.data.model.FolderEntity
import com.example.data.model.PdfBookEntity
import com.example.data.model.ReadingType
import com.example.data.model.ThemeMode
import com.example.data.pdf.BackupManager
import com.example.data.pdf.PageFlipSoundPlayer
import com.example.data.pdf.PdfPageEngine
import com.example.data.pdf.TranslationJob
import com.example.data.pdf.TranslationJobManager
import com.example.data.repository.LibraryRepository
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class MainTab {
    UPLOAD,
    TRANSLATE,
    MY_BOOKS
}

data class TransferProgressState(
    val isActive: Boolean = false,
    val title: String = "",
    val detail: String = "",
    val progress: Int = 0
)

data class CloudSyncUiState(
    val userId: String? = null,
    val displayName: String? = null,
    val email: String? = null,
    val isSigningIn: Boolean = false,
    val isSyncing: Boolean = false,
    val statusText: String = "Not signed in",
    val errorMessage: String? = null
) {
    val isSignedIn: Boolean get() = !userId.isNullOrBlank()
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val database = FlipShelfDatabase.getInstance(application)
    val pdfPageEngine = PdfPageEngine(application)
    val soundPlayer = PageFlipSoundPlayer(application)
    private val settingsRepository = SettingsRepository(application)
    private val libraryRepository = LibraryRepository(
        context = application,
        folderDao = database.folderDao(),
        pdfBookDao = database.pdfBookDao(),
        pdfPageEngine = pdfPageEngine
    )
    private val backupManager = BackupManager(application, pdfPageEngine)
    private val translationJobManager = TranslationJobManager.getInstance(application)
    private val lastScreenPrefs = application.getSharedPreferences("flipshelf_last_screen", Context.MODE_PRIVATE)
    private val firebaseAuth: FirebaseAuth? = runCatching { FirebaseAuth.getInstance() }.getOrNull()
    private val cloudSyncRepository = runCatching {
        firebaseAuth?.let { CloudSyncRepository(application, it) }
    }.getOrNull()
    private var progressListenerJob: Job? = null
    private var prefsListenerJob: Job? = null
    private var activeCloudUid: String? = null
    private var authStateListener: FirebaseAuth.AuthStateListener? = null
    private val _cloudSyncState = MutableStateFlow(CloudSyncUiState())
    val cloudSyncState: StateFlow<CloudSyncUiState> = _cloudSyncState.asStateFlow()

    private val initialSavedTab: MainTab = runCatching {
        MainTab.valueOf(lastScreenPrefs.getString("last_tab", MainTab.MY_BOOKS.name) ?: MainTab.MY_BOOKS.name)
    }.getOrDefault(MainTab.MY_BOOKS)
    private val initialSavedFolderId: Long? = lastScreenPrefs.getLong("last_folder_id", -1L).takeIf { it > 0L }
    private val initialSavedBookId: Long? = lastScreenPrefs.getLong("last_book_id", -1L).takeIf { it > 0L }
    private val initialSavedBookPage: Int? = lastScreenPrefs.getInt("last_book_page", -1).takeIf { it > 0 }

    val settings: StateFlow<AppSettings> = settingsRepository.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = AppSettings()
    )

    val folders: StateFlow<List<FolderEntity>> = libraryRepository.allFolders.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val allBooks: StateFlow<List<PdfBookEntity>> = libraryRepository.allBooks.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val filteredUnfiledBooks: StateFlow<List<PdfBookEntity>> = combine(
        libraryRepository.allBooks,
        _searchQuery
    ) { books, query ->
        val trimmed = query.trim().lowercase()
        if (trimmed.isEmpty()) {
            books.filter { it.folderId == null }
        } else {
            // Search across all PDFs by name so user always finds their book
            books.filter { it.title.lowercase().contains(trimmed) }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val folderCounts: StateFlow<Map<Long, Int>> = allBooks.combine(folders) { books, folderList ->
        val counts = mutableMapOf<Long, Int>()
        folderList.forEach { counts[it.id] = 0 }
        books.forEach { book ->
            book.folderId?.let { fId ->
                counts[fId] = (counts[fId] ?: 0) + 1
            }
        }
        counts
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyMap()
    )

    private val _selectedTab = MutableStateFlow(initialSavedTab)
    val selectedTab: StateFlow<MainTab> = _selectedTab.asStateFlow()

    private val _isDragModeEnabled = MutableStateFlow(false)
    val isDragModeEnabled: StateFlow<Boolean> = _isDragModeEnabled.asStateFlow()

    private val _openedFolderId = MutableStateFlow<Long?>(initialSavedFolderId)
    val openedFolderId: StateFlow<Long?> = _openedFolderId.asStateFlow()

    private val _activeReaderBookId = MutableStateFlow<Long?>(initialSavedBookId)
    val activeReaderBookId: StateFlow<Long?> = _activeReaderBookId.asStateFlow()

    private val _restoredBookInitialPage = MutableStateFlow<Int?>(initialSavedBookPage)
    val restoredBookInitialPage: StateFlow<Int?> = _restoredBookInitialPage.asStateFlow()

    private val _isRestoringScreen = MutableStateFlow(initialSavedBookId != null || initialSavedFolderId != null)
    val isRestoringScreen: StateFlow<Boolean> = _isRestoringScreen.asStateFlow()

    val activeReaderBook: StateFlow<PdfBookEntity?> = combine(
        allBooks,
        _activeReaderBookId
    ) { books, id ->
        if (id == null) null else books.find { it.id == id }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    val openedFolder: StateFlow<FolderEntity?> = combine(
        folders,
        _openedFolderId
    ) { list, id ->
        if (id == null) null else list.find { it.id == id }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    val openedFolderBooks: StateFlow<List<PdfBookEntity>> = combine(
        allBooks,
        _openedFolderId
    ) { books, folderId ->
        if (folderId == null) emptyList()
        else books.filter { it.folderId == folderId }.sortedWith(compareBy({ it.orderIndex }, { it.createdAt }))
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _isSettingsOpen = MutableStateFlow(false)
    val isSettingsOpen: StateFlow<Boolean> = _isSettingsOpen.asStateFlow()

    private val _transferProgress = MutableStateFlow(TransferProgressState())
    val transferProgress: StateFlow<TransferProgressState> = _transferProgress.asStateFlow()

    private val _isSelectingForTranslate = MutableStateFlow(false)
    val isSelectingForTranslate: StateFlow<Boolean> = _isSelectingForTranslate.asStateFlow()

    val translationJobs: StateFlow<List<TranslationJob>> = translationJobManager.jobs

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private fun persistLastScreen(
        tab: MainTab = _selectedTab.value,
        folderId: Long? = _openedFolderId.value,
        bookId: Long? = _activeReaderBookId.value,
        bookPage: Int? = _restoredBookInitialPage.value,
        sync: Boolean = false
    ) {
        val editor = lastScreenPrefs.edit()
            .putString("last_tab", tab.name)
            .putLong("last_folder_id", folderId ?: -1L)
            .putLong("last_book_id", bookId ?: -1L)
            .putInt("last_book_page", bookPage ?: -1)
        if (sync) editor.commit() else editor.apply()
    }

    init {
        viewModelScope.launch {
            // Ensure Dark Mode is turned ON by default (one-time migration; user can still switch to Light anytime).
            settingsRepository.ensureDefaultDarkOnce()

            // Remove the 3 previously bundled starter PDFs once without touching user-uploaded or translated books.
            if (!settingsRepository.hasRemovedStarterPdfs()) {
                val starterFileNames = listOf(
                    "sample_morning_stories.pdf",
                    "sample_quiet_poems.pdf",
                    "sample_reading_notes.pdf"
                )
                libraryRepository.removeBooksByFileNames(starterFileNames)
                settingsRepository.markStarterPdfsRemoved()
            }
        }
        // Release the restoring gate as soon as Room emits the saved book/folder (or quickly falls back if deleted).
        if (_isRestoringScreen.value) {
            viewModelScope.launch {
                val savedBooks = libraryRepository.getAllBooksOnce()
                val savedFolders = libraryRepository.getAllFoldersOnce()
                val targetBookId = _activeReaderBookId.value
                val targetFolderId = _openedFolderId.value
                if (targetFolderId != null && savedFolders.none { it.id == targetFolderId }) {
                    _openedFolderId.value = null
                    persistLastScreen(folderId = null)
                }
                if (targetBookId != null && savedBooks.none { it.id == targetBookId }) {
                    _activeReaderBookId.value = null
                    _restoredBookInitialPage.value = null
                    persistLastScreen(bookId = null, bookPage = null)
                }
                _isRestoringScreen.value = false
            }
        }
        // Automatically resume any pending/interrupted background Hindi PDF translation jobs!
        translationJobManager.resumePendingIfAny()

        // Observe Firebase Auth state; attach Firestore listeners strictly when signed in.
        firebaseAuth?.let { auth ->
            val listener = FirebaseAuth.AuthStateListener { currentAuth ->
                handleAuthUserChanged(currentAuth.currentUser)
            }
            authStateListener = listener
            auth.addAuthStateListener(listener)
        }
    }

    private fun handleAuthUserChanged(user: FirebaseUser?) {
        if (user == null || user.uid.isBlank()) {
            detachCloudListeners()
            _cloudSyncState.value = CloudSyncUiState()
            return
        }
        if (activeCloudUid == user.uid) {
            _cloudSyncState.value = _cloudSyncState.value.copy(
                userId = user.uid,
                displayName = user.displayName,
                email = user.email,
                isSigningIn = false,
                errorMessage = null
            )
            return
        }
        activeCloudUid = user.uid
        _cloudSyncState.value = CloudSyncUiState(
            userId = user.uid,
            displayName = user.displayName,
            email = user.email,
            isSigningIn = false,
            isSyncing = true,
            statusText = "Syncing..."
        )
        attachCloudListeners(user)
    }

    private fun attachCloudListeners(user: FirebaseUser) {
        detachCloudListeners()
        activeCloudUid = user.uid
        val repo = cloudSyncRepository ?: run {
            _cloudSyncState.value = _cloudSyncState.value.copy(
                isSyncing = false,
                statusText = "Cloud sync unavailable"
            )
            return
        }
        val uid = user.uid

        viewModelScope.launch {
            repo.upsertUserProfile(user)
                .onFailure { e ->
                    Log.w("CloudSync", "Profile upsert failed: ${e.message}")
                }
            val currentBooks = libraryRepository.getAllBooksOnce()
            val currentSettings = settingsRepository.getSettingsOnce()
            val booksResult = repo.syncAllBooksProgress(currentBooks)
            val prefsResult = repo.syncPreferences(currentSettings)
            if (activeCloudUid == uid) {
                val failure = booksResult.exceptionOrNull() ?: prefsResult.exceptionOrNull()
                _cloudSyncState.value = _cloudSyncState.value.copy(
                    isSyncing = false,
                    statusText = if (failure == null) "Synced" else "Sync paused",
                    errorMessage = failure?.message
                )
            }
        }

        progressListenerJob = viewModelScope.launch {
            repo.observeBookProgress(uid)
                .catch { e ->
                    if (e !is CancellationException) {
                        _cloudSyncState.value = _cloudSyncState.value.copy(
                            isSyncing = false,
                            errorMessage = e.message
                        )
                    }
                }
                .collect { remoteList ->
                    mergeRemoteBookProgress(remoteList)
                }
        }

        prefsListenerJob = viewModelScope.launch {
            repo.observePreferences(uid)
                .catch { e ->
                    if (e !is CancellationException) {
                        Log.w("CloudSync", "Preferences listener error: ${e.message}")
                    }
                }
                .collect { remotePrefs ->
                    if (remotePrefs != null) {
                        applyRemotePreferences(remotePrefs)
                    }
                }
        }
    }

    private fun detachCloudListeners() {
        activeCloudUid = null
        progressListenerJob?.cancel()
        progressListenerJob = null
        prefsListenerJob?.cancel()
        prefsListenerJob = null
    }

    private suspend fun mergeRemoteBookProgress(remoteList: List<CloudBookProgress>) {
        if (remoteList.isEmpty()) return
        val localBooks = libraryRepository.getAllBooksOnce()
        if (localBooks.isEmpty()) return
        val byKey = localBooks.associateBy { computeBookSyncKey(it.title, it.pageCount) }
        val byFile = localBooks.associateBy { it.fileName }
        for (remote in remoteList) {
            val local = byKey[remote.id] ?: byFile[remote.fileName] ?: continue
            if (remote.lastReadAt > local.lastReadAt) {
                libraryRepository.applyCloudProgressAndBookmark(
                    bookId = local.id,
                    lastPage = remote.lastPage.coerceIn(1, local.pageCount.coerceAtLeast(1)),
                    lastReadAt = remote.lastReadAt,
                    bookmarkPage = remote.bookmarkPage?.coerceIn(1, local.pageCount.coerceAtLeast(1)),
                    bookmarkX = remote.bookmarkX.toFloat().coerceIn(0f, 1f),
                    bookmarkY = remote.bookmarkY.toFloat().coerceIn(0f, 1f)
                )
            }
        }
    }

    private suspend fun applyRemotePreferences(remote: CloudReaderPreferences) {
        val current = settingsRepository.getSettingsOnce()
        val readingType = runCatching { ReadingType.valueOf(remote.readingType) }.getOrDefault(current.readingType)
        val themeMode = runCatching { ThemeMode.valueOf(remote.themeMode) }.getOrDefault(current.themeMode)
        val merged = AppSettings(
            dimLightLevel = remote.dimLightLevel.coerceIn(-5, 5),
            eyeCareLevel = remote.eyeCareLevel.coerceIn(0, 5),
            readingType = readingType,
            themeMode = themeMode,
            isSoundEnabled = remote.soundEnabled,
            isReaderLandscape = remote.readerLandscape
        )
        if (merged != current) {
            settingsRepository.applyAll(merged)
        }
    }

    fun tryAutoGoogleSignIn(context: Context) {
        val auth = firebaseAuth ?: return
        if (auth.currentUser != null) return
        viewModelScope.launch {
            attemptAutoSignIn(context, auth)?.let { user ->
                handleAuthUserChanged(user)
            }
        }
    }

    fun setSigningIn(loading: Boolean, error: String? = null) {
        _cloudSyncState.value = _cloudSyncState.value.copy(
            isSigningIn = loading,
            errorMessage = error
        )
    }

    fun onGoogleSignInSuccess(user: FirebaseUser) {
        handleAuthUserChanged(user)
        _messages.tryEmit("Signed in as ${user.displayName ?: user.email ?: "Google User"}")
    }

    fun syncNow() {
        val repo = cloudSyncRepository ?: return
        val uid = activeCloudUid ?: return
        if (uid.isBlank()) return
        viewModelScope.launch {
            _cloudSyncState.value = _cloudSyncState.value.copy(
                isSyncing = true,
                statusText = "Syncing...",
                errorMessage = null
            )
            val books = libraryRepository.getAllBooksOnce()
            val prefs = settingsRepository.getSettingsOnce()
            val booksResult = repo.syncAllBooksProgress(books)
            val prefsResult = repo.syncPreferences(prefs)
            val failure = booksResult.exceptionOrNull() ?: prefsResult.exceptionOrNull()
            _cloudSyncState.value = _cloudSyncState.value.copy(
                isSyncing = false,
                statusText = if (failure == null) "Synced" else "Sync failed",
                errorMessage = failure?.message
            )
            _messages.tryEmit(if (failure == null) "Cloud sync complete" else "Cloud sync failed")
        }
    }

    fun signOutGoogle(context: Context) {
        val auth = firebaseAuth ?: return
        viewModelScope.launch {
            performGoogleSignOut(context, auth) {
                detachCloudListeners()
            }
            _cloudSyncState.value = CloudSyncUiState()
            _messages.tryEmit("Signed out")
        }
    }

    private fun pushBookToCloudIfSignedIn(bookId: Long) {
        val repo = cloudSyncRepository ?: return
        val uid = activeCloudUid ?: return
        if (uid.isBlank()) return
        viewModelScope.launch {
            val book = libraryRepository.getAllBooksOnce().find { it.id == bookId } ?: return@launch
            repo.syncBookProgress(book).onFailure { e ->
                Log.w("CloudSync", "Book sync skipped: ${e.message}")
            }
        }
    }

    private fun pushSettingsToCloudIfSignedIn() {
        val repo = cloudSyncRepository ?: return
        val uid = activeCloudUid ?: return
        if (uid.isBlank()) return
        viewModelScope.launch {
            val latest = settingsRepository.getSettingsOnce()
            repo.syncPreferences(latest).onFailure { e ->
                Log.w("CloudSync", "Prefs sync skipped: ${e.message}")
            }
        }
    }

    fun selectTab(tab: MainTab) {
        if (tab != MainTab.MY_BOOKS) {
            _isSelectingForTranslate.value = false
        }
        _selectedTab.value = tab
        persistLastScreen(tab = tab)
    }

    fun startSelectPdfForTranslation() {
        _isDragModeEnabled.value = false
        _openedFolderId.value = null
        _isSelectingForTranslate.value = true
        _selectedTab.value = MainTab.MY_BOOKS
    }

    fun cancelSelectForTranslation() {
        _isSelectingForTranslate.value = false
    }

    fun translateBookToHindi(book: PdfBookEntity) {
        _isSelectingForTranslate.value = false
        _openedFolderId.value = null
        _selectedTab.value = MainTab.TRANSLATE
        persistLastScreen(tab = MainTab.TRANSLATE, folderId = null)

        val added = translationJobManager.enqueue(book)
        if (added) {
            _messages.tryEmit("Added \"${book.title}\" to translation queue")
        } else {
            _messages.tryEmit("\"${book.title}\" is already in the queue")
        }
    }

    fun pauseTranslationJob(jobId: String) {
        translationJobManager.pauseJob(jobId)
    }

    fun resumeTranslationJob(jobId: String) {
        translationJobManager.resumeJob(jobId)
    }

    fun cancelTranslationJob(jobId: String) {
        translationJobManager.cancelAndRemoveJob(jobId)
    }

    fun dismissCompletedTranslationJob(jobId: String) {
        translationJobManager.dismissCompleted(jobId)
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun toggleDragMode() {
        _isDragModeEnabled.value = !_isDragModeEnabled.value
    }

    fun setDragMode(enabled: Boolean) {
        _isDragModeEnabled.value = enabled
    }

    fun openFolder(folderId: Long) {
        _isDragModeEnabled.value = false
        _openedFolderId.value = folderId
        persistLastScreen(folderId = folderId)
    }

    fun closeFolder() {
        _openedFolderId.value = null
        persistLastScreen(folderId = null)
    }

    fun openReader(bookId: Long) {
        _isDragModeEnabled.value = false
        val bookPage = allBooks.value.find { it.id == bookId }?.lastPage ?: 1
        _restoredBookInitialPage.value = bookPage
        _activeReaderBookId.value = bookId
        persistLastScreen(bookId = bookId, bookPage = bookPage, sync = true)
    }

    fun closeReader(lastPageToSave: Int? = null) {
        val bookId = _activeReaderBookId.value
        if (bookId != null && lastPageToSave != null) {
            viewModelScope.launch {
                libraryRepository.saveReadingProgress(bookId, lastPageToSave)
            }
        }
        _activeReaderBookId.value = null
        _restoredBookInitialPage.value = null
        persistLastScreen(bookId = null, bookPage = null, sync = true)
    }

    fun saveReadingProgress(bookId: Long, page: Int, flushSync: Boolean = false) {
        if (_activeReaderBookId.value == bookId) {
            _restoredBookInitialPage.value = page
            persistLastScreen(bookId = bookId, bookPage = page, sync = flushSync)
        }
        viewModelScope.launch {
            libraryRepository.saveReadingProgress(bookId, page)
            pushBookToCloudIfSignedIn(bookId)
        }
    }

    fun saveBookmark(bookId: Long, page: Int?, x: Float, y: Float) {
        viewModelScope.launch {
            libraryRepository.saveBookmark(bookId, page, x, y)
            pushBookToCloudIfSignedIn(bookId)
        }
    }

    fun openSettings() {
        _isSettingsOpen.value = true
    }

    fun closeSettings() {
        _isSettingsOpen.value = false
    }

    // Folder actions
    fun createFolder(name: String) {
        viewModelScope.launch {
            libraryRepository.createFolder(name)
            _messages.tryEmit("Folder created")
        }
    }

    fun renameFolder(folderId: Long, newName: String) {
        viewModelScope.launch {
            libraryRepository.renameFolder(folderId, newName)
            _messages.tryEmit("Folder renamed")
        }
    }

    fun tryDeleteFolder(folderId: Long, closeIfDeleted: Boolean = false) {
        viewModelScope.launch {
            val deleted = libraryRepository.tryDeleteFolder(folderId)
            if (deleted) {
                if (closeIfDeleted && _openedFolderId.value == folderId) {
                    _openedFolderId.value = null
                }
                _messages.tryEmit("Folder deleted")
            } else {
                _messages.tryEmit("Folder cannot be deleted while it contains PDFs")
            }
        }
    }

    // Book actions
    fun importPdfs(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _transferProgress.value = TransferProgressState(
                isActive = true,
                title = "Importing PDFs",
                detail = "Starting...",
                progress = 2
            )
            val count = libraryRepository.importPdfs(uris) { done, total, title ->
                val pct = if (total <= 0) 100 else ((done.toFloat() / total.toFloat()) * 100f).toInt().coerceIn(5, 100)
                _transferProgress.value = TransferProgressState(
                    isActive = true,
                    title = "Importing PDFs ($done/$total)",
                    detail = title,
                    progress = pct
                )
            }
            _transferProgress.value = TransferProgressState()
            if (count > 0) {
                _messages.tryEmit(if (count == 1) "Added 1 PDF to My Books" else "Added $count PDFs to My Books")
                _selectedTab.value = MainTab.MY_BOOKS
            } else {
                _messages.tryEmit("Could not import the selected PDF file(s)")
            }
        }
    }

    fun renameBook(bookId: Long, newTitle: String) {
        viewModelScope.launch {
            libraryRepository.renameBook(bookId, newTitle)
            _messages.tryEmit("PDF renamed")
        }
    }

    fun deleteBook(bookId: Long) {
        viewModelScope.launch {
            libraryRepository.deleteBook(bookId)
            _messages.tryEmit("PDF deleted")
        }
    }

    fun deleteBooks(bookIds: List<Long>) {
        if (bookIds.isEmpty()) return
        viewModelScope.launch {
            libraryRepository.deleteBooks(bookIds)
            _messages.tryEmit(if (bookIds.size == 1) "1 PDF deleted" else "${bookIds.size} PDFs deleted")
        }
    }

    fun moveBookToFolder(bookId: Long, folderId: Long?, folderName: String? = null) {
        viewModelScope.launch {
            libraryRepository.moveBookToFolder(bookId, folderId)
            val msg = if (folderId == null) {
                "Moved PDF to My Books"
            } else {
                "Moved PDF to ${folderName ?: "folder"}"
            }
            _messages.tryEmit(msg)
        }
    }

    fun moveBooksToFolder(bookIds: List<Long>, folderId: Long?, folderName: String? = null) {
        if (bookIds.isEmpty()) return
        viewModelScope.launch {
            libraryRepository.moveBooksToFolder(bookIds, folderId)
            val count = bookIds.size
            val msg = if (folderId == null) {
                if (count == 1) "Moved 1 PDF to My Shelf" else "Moved $count PDFs to My Shelf"
            } else {
                if (count == 1) "Added 1 PDF to ${folderName ?: "folder"}"
                else "Added $count PDFs to ${folderName ?: "folder"}"
            }
            _messages.tryEmit(msg)
        }
    }

    fun saveFolderOrder(orderedBookIds: List<Long>) {
        viewModelScope.launch {
            libraryRepository.reorderBooks(orderedBookIds)
            _messages.tryEmit("Order saved")
        }
    }

    fun saveUnfiledOrder(orderedBookIds: List<Long>) {
        viewModelScope.launch {
            libraryRepository.reorderBooks(orderedBookIds)
        }
    }

    // Settings
    fun setDimLightLevel(level: Int) {
        viewModelScope.launch {
            settingsRepository.setDimLightLevel(level)
            pushSettingsToCloudIfSignedIn()
        }
    }

    fun setEyeCareLevel(level: Int) {
        viewModelScope.launch {
            settingsRepository.setEyeCareLevel(level)
            pushSettingsToCloudIfSignedIn()
        }
    }

    fun setReadingType(type: ReadingType) {
        viewModelScope.launch {
            settingsRepository.setReadingType(type)
            pushSettingsToCloudIfSignedIn()
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            settingsRepository.setThemeMode(mode)
            pushSettingsToCloudIfSignedIn()
        }
    }

    fun setSoundEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setSoundEnabled(enabled)
            pushSettingsToCloudIfSignedIn()
        }
    }

    fun setReaderLandscape(landscape: Boolean) {
        viewModelScope.launch {
            settingsRepository.setReaderLandscape(landscape)
            pushSettingsToCloudIfSignedIn()
        }
    }

    // Backup / Restore
    fun saveBackup(targetUri: Uri) {
        viewModelScope.launch {
            _transferProgress.value = TransferProgressState(
                isActive = true,
                title = "Saving Backup",
                detail = "Preparing...",
                progress = 1
            )
            val currentFolders = libraryRepository.getAllFoldersOnce()
            val currentBooks = libraryRepository.getAllBooksOnce()
            val currentSettings = settingsRepository.getSettingsOnce()

            val result = backupManager.saveBackup(
                targetUri = targetUri,
                folders = currentFolders,
                books = currentBooks,
                settings = currentSettings
            ) { pct, status ->
                _transferProgress.value = TransferProgressState(
                    isActive = true,
                    title = "Saving Backup ($pct%)",
                    detail = status,
                    progress = pct
                )
            }
            _transferProgress.value = TransferProgressState()
            if (result.isSuccess) {
                _messages.tryEmit("Backup saved successfully")
            } else {
                _messages.tryEmit("Backup failed: ${result.exceptionOrNull()?.message ?: "unknown error"}")
            }
        }
    }

    fun loadBackup(sourceUri: Uri) {
        viewModelScope.launch {
            _transferProgress.value = TransferProgressState(
                isActive = true,
                title = "Loading Backup",
                detail = "Opening archive...",
                progress = 2
            )
            val result = backupManager.loadBackup(sourceUri) { pct, status ->
                _transferProgress.value = TransferProgressState(
                    isActive = true,
                    title = "Restoring Backup ($pct%)",
                    detail = status,
                    progress = pct
                )
            }
            val data = result.getOrNull()
            if (data != null) {
                libraryRepository.restoreFromBackup(data.folders, data.books)
                settingsRepository.applyAll(data.settings)
                _transferProgress.value = TransferProgressState()
                _messages.tryEmit("Restored ${data.books.size} PDFs and ${data.folders.size} folders")
                _selectedTab.value = MainTab.MY_BOOKS
            } else {
                _transferProgress.value = TransferProgressState()
                _messages.tryEmit("Restore failed: ${result.exceptionOrNull()?.message ?: "invalid backup"}")
            }
        }
    }

    fun getCoverFilePath(coverFileName: String?): String? {
        if (coverFileName.isNullOrBlank()) return null
        val file = pdfPageEngine.getCoverFile(coverFileName)
        return if (file.exists()) file.absolutePath else null
    }

    override fun onCleared() {
        super.onCleared()
        authStateListener?.let { listener ->
            firebaseAuth?.removeAuthStateListener(listener)
        }
        detachCloudListeners()
        soundPlayer.release()
        pdfPageEngine.close()
    }
}
