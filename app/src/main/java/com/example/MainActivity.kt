package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ai.configureAppCheck
import com.example.data.cloud.onGoogleSignInClicked
import com.example.data.model.ThemeMode
import kotlinx.coroutines.launch
import com.example.ui.reader.PdfReaderScreen
import com.example.ui.screens.FolderDetailScreen
import com.example.ui.screens.MonochromeTranslateIcon
import com.example.ui.screens.MyBooksScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TranslateScreen
import com.example.ui.screens.UploadScreen
import com.example.ui.theme.FlipShelfTheme
import com.example.ui.viewmodel.MainTab
import com.example.ui.viewmodel.MainViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        setContent {
            FlipShelfApp(viewModel = viewModel)
        }
    }
}

@Composable
fun FlipShelfApp(viewModel: MainViewModel) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val folders by viewModel.folders.collectAsStateWithLifecycle()
    val allBooks by viewModel.allBooks.collectAsStateWithLifecycle()
    val filteredBooks by viewModel.filteredUnfiledBooks.collectAsStateWithLifecycle()
    val folderCounts by viewModel.folderCounts.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val isDragModeEnabled by viewModel.isDragModeEnabled.collectAsStateWithLifecycle()
    val isSelectingForTranslate by viewModel.isSelectingForTranslate.collectAsStateWithLifecycle()
    val translationJobs by viewModel.translationJobs.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val openedFolder by viewModel.openedFolder.collectAsStateWithLifecycle()
    val openedFolderBooks by viewModel.openedFolderBooks.collectAsStateWithLifecycle()
    val activeReaderBook by viewModel.activeReaderBook.collectAsStateWithLifecycle()
    val restoredBookInitialPage by viewModel.restoredBookInitialPage.collectAsStateWithLifecycle()
    val isRestoringScreen by viewModel.isRestoringScreen.collectAsStateWithLifecycle()
    val isSettingsOpen by viewModel.isSettingsOpen.collectAsStateWithLifecycle()
    val transferProgress by viewModel.transferProgress.collectAsStateWithLifecycle()
    val cloudSyncState by viewModel.cloudSyncState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    val isDark = settings.themeMode == ThemeMode.DARK
    val view = LocalView.current
    SideEffect {
        val window = (view.context as? ComponentActivity)?.window ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(window, view)
        val useLightStatusText = isDark || activeReaderBook != null
        controller.isAppearanceLightStatusBars = !useLightStatusText
        controller.isAppearanceLightNavigationBars = !useLightStatusText
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        viewModel.tryAutoGoogleSignIn(context)
        viewModel.messages.collect { msg -> snackbarHostState.showSnackbar(msg) }
    }

    val pdfPickerLauncher = rememberLauncherForActivityResult(
        contract = remember { OpenMultiplePdfsContract() }
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.importPdfs(uris)
    }

    var pendingActionAfterPermission by remember { mutableStateOf<(() -> Unit)?>(null) }
    val saveBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) viewModel.saveBackup(uri)
    }

    val loadBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.loadBackup(uri)
    }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        pendingActionAfterPermission?.invoke()
        pendingActionAfterPermission = null
    }

    fun runWithOptionalNotificationPermission(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) action() else {
                pendingActionAfterPermission = action
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            action()
        }
    }

    val activeReaderBookId by viewModel.activeReaderBookId.collectAsStateWithLifecycle()

    FlipShelfTheme(darkTheme = isDark) {
        if (isRestoringScreen || (activeReaderBookId != null && activeReaderBook == null)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            )
            return@FlipShelfTheme
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.navigationBars,
                snackbarHost = {
                    SnackbarHost(hostState = snackbarHostState) { data ->
                        Snackbar(
                            snackbarData = data,
                            containerColor = MaterialTheme.colorScheme.onSurface,
                            contentColor = MaterialTheme.colorScheme.surface
                        )
                    }
                },
                bottomBar = {
                    if (openedFolder == null && activeReaderBook == null) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            tonalElevation = 0.dp,
                            windowInsets = WindowInsets.navigationBars
                        ) {
                            NavigationBarItem(
                                selected = selectedTab == MainTab.UPLOAD,
                                onClick = { viewModel.selectTab(MainTab.UPLOAD) },
                                icon = {
                                    Icon(
                                        imageVector = Icons.Rounded.UploadFile,
                                        contentDescription = "Upload PDF"
                                    )
                                },
                                label = { Text("Upload PDF") },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag("nav_upload_pdf")
                            )
                            NavigationBarItem(
                                selected = selectedTab == MainTab.TRANSLATE,
                                onClick = { viewModel.selectTab(MainTab.TRANSLATE) },
                                icon = {
                                    Icon(
                                        imageVector = MonochromeTranslateIcon,
                                        contentDescription = "Translate to Hindi"
                                    )
                                },
                                label = { Text("Translate") },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag("nav_translate")
                            )
                            NavigationBarItem(
                                selected = selectedTab == MainTab.MY_BOOKS,
                                onClick = { viewModel.selectTab(MainTab.MY_BOOKS) },
                                icon = {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                                        contentDescription = "My Books"
                                    )
                                },
                                label = { Text("My Books") },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag("nav_my_books")
                            )
                        }
                    }
                }
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .statusBarsPadding()
                ) {
                    val folder = openedFolder
                    if (folder != null) {
                        FolderDetailScreen(
                            folder = folder,
                            books = openedFolderBooks,
                            isSelectingForTranslate = isSelectingForTranslate,
                            getCoverPath = viewModel::getCoverFilePath,
                            onBack = viewModel::closeFolder,
                            onOpenBook = viewModel::openReader,
                            onSelectForTranslate = { book ->
                                runWithOptionalNotificationPermission {
                                    viewModel.translateBookToHindi(book)
                                }
                            },
                            onRenameBook = viewModel::renameBook,
                            onDeleteBook = viewModel::deleteBook,
                            onDeleteBooks = viewModel::deleteBooks,
                            onMoveBookOut = { bookId -> viewModel.moveBookToFolder(bookId, null) },
                            onMoveBooksOut = { ids -> viewModel.moveBooksToFolder(ids, null) },
                            onSaveOrder = viewModel::saveFolderOrder
                        )
                    } else when (selectedTab) {
                        MainTab.UPLOAD -> {
                            UploadScreen(
                                hasAnyBooks = allBooks.isNotEmpty(),
                                transferProgress = transferProgress,
                                onPickPdfsClick = { pdfPickerLauncher.launch(arrayOf("application/pdf")) },
                                onSaveBackupClick = {
                                    runWithOptionalNotificationPermission {
                                        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                                        saveBackupLauncher.launch("PeroFlip_Backup_$stamp.zip")
                                    }
                                },
                                onLoadBackupClick = {
                                    runWithOptionalNotificationPermission {
                                        loadBackupLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                                    }
                                }
                            )
                        }

                        MainTab.TRANSLATE -> {
                            TranslateScreen(
                                jobs = translationJobs,
                                onSelectPdfClick = viewModel::startSelectPdfForTranslation,
                                onPauseJob = viewModel::pauseTranslationJob,
                                onResumeJob = viewModel::resumeTranslationJob,
                                onCancelJob = viewModel::cancelTranslationJob,
                                onDismissCompleted = viewModel::dismissCompletedTranslationJob
                            )
                        }

                        MainTab.MY_BOOKS -> {
                            MyBooksScreen(
                                folders = folders,
                                books = filteredBooks,
                                folderCounts = folderCounts,
                                searchQuery = searchQuery,
                                isDragModeEnabled = isDragModeEnabled,
                                isSelectingForTranslate = isSelectingForTranslate,
                                getCoverPath = viewModel::getCoverFilePath,
                                onSearchChange = viewModel::updateSearchQuery,
                                onToggleDragMode = viewModel::toggleDragMode,
                                onAddFolder = viewModel::createFolder,
                                onRenameFolder = viewModel::renameFolder,
                                onDeleteFolder = { id -> viewModel.tryDeleteFolder(id) },
                                onOpenFolder = viewModel::openFolder,
                                onOpenBook = viewModel::openReader,
                                onSelectForTranslate = { book ->
                                    runWithOptionalNotificationPermission {
                                        viewModel.translateBookToHindi(book)
                                    }
                                },
                                onCancelSelectTranslate = viewModel::cancelSelectForTranslation,
                                onRenameBook = viewModel::renameBook,
                                onDeleteBook = viewModel::deleteBook,
                                onDeleteBooks = viewModel::deleteBooks,
                                onMoveBookToFolder = { bookId, folderId, folderName ->
                                    viewModel.moveBookToFolder(bookId, folderId, folderName)
                                },
                                onMoveBooksToFolder = { ids, folderId, folderName ->
                                    viewModel.moveBooksToFolder(ids, folderId, folderName)
                                },
                                onSaveUnfiledOrder = viewModel::saveUnfiledOrder,
                                onOpenSettings = viewModel::openSettings
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = isSettingsOpen,
                enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
            ) {
                SettingsScreen(
                    settings = settings,
                    cloudSyncState = cloudSyncState,
                    onDimLightChange = viewModel::setDimLightLevel,
                    onEyeCareChange = viewModel::setEyeCareLevel,
                    onReadingTypeChange = viewModel::setReadingType,
                    onThemeModeChange = viewModel::setThemeMode,
                    onGoogleSignInClick = {
                        scope.launch {
                            viewModel.setSigningIn(loading = true, error = null)
                            val result = onGoogleSignInClicked(context)
                            result.onSuccess { user ->
                                viewModel.onGoogleSignInSuccess(user)
                            }.onFailure { e ->
                                val errorMsg = if (e is GetCredentialCancellationException) null else e.message
                                viewModel.setSigningIn(loading = false, error = errorMsg)
                            }
                        }
                    },
                    onSyncNowClick = viewModel::syncNow,
                    onSignOutClick = { viewModel.signOutGoogle(context) },
                    onBack = viewModel::closeSettings
                )
            }

            val readerBook = activeReaderBook
            if (readerBook != null) {
                PdfReaderScreen(
                    book = readerBook,
                    settings = settings,
                    pdfPageEngine = viewModel.pdfPageEngine,
                    soundPlayer = viewModel.soundPlayer,
                    initialPageOverride = restoredBookInitialPage,
                    onSaveAndExit = { lastPage -> viewModel.closeReader(lastPage) },
                    onSaveProgress = { lastPage, flushSync ->
                        viewModel.saveReadingProgress(readerBook.id, lastPage, flushSync)
                    },
                    onSaveBookmark = { page, x, y -> viewModel.saveBookmark(readerBook.id, page, x, y) },
                    onSoundToggle = viewModel::setSoundEnabled,
                    onLandscapeToggle = viewModel::setReaderLandscape
                )
            }
        }
    }
}

/**
 * Custom multi-PDF document picker contract that explicitly sets EXTRA_ALLOW_MULTIPLE,
 * reads ALL selected URIs from ClipData + single Data fallback, and deduplicates them
 * reliably across OEM Android file managers.
 */
private class OpenMultiplePdfsContract : ActivityResultContract<Array<String>, List<Uri>>() {
    override fun createIntent(context: Context, input: Array<String>): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/pdf"
            putExtra(Intent.EXTRA_MIME_TYPES, input)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> {
        if (resultCode != Activity.RESULT_OK || intent == null) return emptyList()
        val result = linkedSetOf<Uri>()
        val clip = intent.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { result.add(it) }
            }
        }
        intent.data?.let { result.add(it) }
        return result.toList()
    }
}
