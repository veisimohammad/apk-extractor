package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.data.UiMessage
import com.example.ui.MainViewModel
import com.example.ui.components.AppDetailsBottomSheet
import com.example.ui.components.ArchiveInspectorSheet
import com.example.ui.components.ExtractionProgressDialog
import com.example.ui.screens.AppsScreen
import com.example.ui.screens.ExtractedScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.ApkManagerTheme
import com.example.util.LocaleHelper

private const val ROUTE_APPS = "apps"
private const val ROUTE_EXTRACTED = "extracted"
private const val ROUTE_SETTINGS = "settings"

private data class NavDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ApkManagerRoot()
        }
    }
}

@Composable
private fun ApkManagerRoot(viewModel: MainViewModel = viewModel()) {
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val appsState by viewModel.appsUiState.collectAsStateWithLifecycle()
    val extractedState by viewModel.extractedUiState.collectAsStateWithLifecycle()
    val extractionProgress by viewModel.extractionProgress.collectAsStateWithLifecycle()

    val baseContext = LocalContext.current
    val activeLocale = remember(preferences.language) {
        LocaleHelper.resolveLocale(preferences.language)
    }
    val localizedContext = remember(baseContext, activeLocale) {
        LocaleHelper.createLocalizedContext(baseContext, activeLocale)
    }
    val localizedConfig = remember(localizedContext) {
        localizedContext.resources.configuration
    }
    val localizedResources = remember(localizedContext) {
        localizedContext.resources
    }
    val isPersian = LocaleHelper.isPersianLocale(activeLocale)
    val layoutDirection = LocaleHelper.layoutDirectionFor(activeLocale)

    // Must be registered with the real Activity context/ActivityResultRegistryOwner.
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                baseContext.contentResolver.takePersistableUriPermission(uri, flags)
            } catch (_: SecurityException) {
                // Persistable grant may vary by provider
            }
            val docId = try {
                DocumentsContract.getTreeDocumentId(uri)
            } catch (_: Exception) {
                uri.lastPathSegment ?: uri.toString()
            }
            val friendly = docId.substringAfter(':').ifBlank { docId }
            viewModel.setCustomFolder(uri.toString(), friendly)
        }
    }

    CompositionLocalProvider(
        LocalConfiguration provides localizedConfig,
        LocalResources provides localizedResources,
        LocalLayoutDirection provides layoutDirection,
    ) {
        ApkManagerTheme(
            themeMode = preferences.themeMode,
            accentColor = preferences.accentColor,
            useDynamicColor = preferences.useDynamicColor,
            isPersian = isPersian,
        ) {
            val snackbarHostState = remember { SnackbarHostState() }
            val navController = rememberNavController()
            val navBackStackEntry by navController.currentBackStackEntryAsState()
            val currentRoute = navBackStackEntry?.destination?.route ?: ROUTE_APPS

            // Collect localized snackbar messages
            LaunchedEffect(localizedContext) {
                viewModel.messages.collect { msg ->
                    val text = when (msg) {
                        is UiMessage.IconSaved -> localizedContext.getString(R.string.msg_icon_saved, msg.fileName)
                        UiMessage.IconSaveFailed -> localizedContext.getString(R.string.error_save_icon)
                        UiMessage.PathCopied -> localizedContext.getString(R.string.msg_path_copied)
                        UiMessage.FileDeleted -> localizedContext.getString(R.string.msg_file_deleted)
                        UiMessage.DeleteFailed -> localizedContext.getString(R.string.error_delete_failed)
                        UiMessage.ShareFailed -> localizedContext.getString(R.string.error_share_failed)
                        UiMessage.OpenAppFailed -> localizedContext.getString(R.string.error_open_app)
                        UiMessage.PlayStoreFailed -> localizedContext.getString(R.string.error_play_store)
                        UiMessage.SystemUninstallHint -> localizedContext.getString(R.string.error_uninstall_system)
                        UiMessage.FolderUpdated -> localizedContext.getString(R.string.msg_folder_updated)
                        UiMessage.FolderReset -> localizedContext.getString(R.string.msg_folder_reset)
                        is UiMessage.ExtractionSaved -> localizedContext.getString(R.string.msg_extraction_saved, msg.fileName)
                        UiMessage.SharePreparing -> localizedContext.getString(R.string.msg_share_preparing)
                    }
                    snackbarHostState.showSnackbar(text)
                }
            }

            // Launch system share chooser when FileProvider URI is ready
            LaunchedEffect(baseContext) {
                viewModel.shareIntents.collect { shareIntent ->
                    val chooser = Intent.createChooser(
                        shareIntent,
                        localizedContext.getString(R.string.action_share),
                    ).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    try {
                        baseContext.startActivity(chooser)
                    } catch (_: Exception) {
                        snackbarHostState.showSnackbar(
                            localizedContext.getString(R.string.error_share_failed)
                        )
                    }
                }
            }

            val destinations = remember {
                listOf(
                    NavDestination(
                        route = ROUTE_APPS,
                        labelRes = R.string.nav_apps,
                        selectedIcon = Icons.Rounded.Apps,
                        unselectedIcon = Icons.Outlined.Apps,
                        testTag = "nav_apps",
                    ),
                    NavDestination(
                        route = ROUTE_EXTRACTED,
                        labelRes = R.string.nav_extracted,
                        selectedIcon = Icons.Rounded.FolderZip,
                        unselectedIcon = Icons.Outlined.FolderZip,
                        testTag = "nav_extracted",
                    ),
                    NavDestination(
                        route = ROUTE_SETTINGS,
                        labelRes = R.string.nav_settings,
                        selectedIcon = Icons.Rounded.Settings,
                        unselectedIcon = Icons.Outlined.Settings,
                        testTag = "nav_settings",
                    ),
                )
            }

            fun navigateTo(route: String) {
                navController.navigate(route) {
                    popUpTo(navController.graph.findStartDestination().id) {
                        saveState = true
                    }
                    launchSingleTop = true
                    restoreState = true
                }
            }

            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val useNavRail = maxWidth >= 600.dp

                Scaffold(
                    containerColor = MaterialTheme.colorScheme.background,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                    bottomBar = {
                        if (!useNavRail) {
                            NavigationBar(
                                windowInsets = WindowInsets.navigationBars,
                                containerColor = MaterialTheme.colorScheme.surface,
                                tonalElevation = 3.dp,
                            ) {
                                destinations.forEach { dest ->
                                    val selected = currentRoute == dest.route
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { navigateTo(dest.route) },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                                contentDescription = stringResource(dest.labelRes),
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = stringResource(dest.labelRes),
                                                maxLines = 1,
                                            )
                                        },
                                        modifier = Modifier.testTag(dest.testTag),
                                    )
                                }
                            }
                        }
                    },
                ) { innerPadding ->
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding),
                    ) {
                        if (useNavRail) {
                            NavigationRail(
                                containerColor = MaterialTheme.colorScheme.surface,
                            ) {
                                destinations.forEach { dest ->
                                    val selected = currentRoute == dest.route
                                    NavigationRailItem(
                                        selected = selected,
                                        onClick = { navigateTo(dest.route) },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                                contentDescription = stringResource(dest.labelRes),
                                            )
                                        },
                                        label = { Text(stringResource(dest.labelRes)) },
                                        modifier = Modifier.testTag(dest.testTag),
                                    )
                                }
                            }
                        }

                        NavHost(
                            navController = navController,
                            startDestination = ROUTE_APPS,
                            modifier = Modifier.weight(1f),
                        ) {
                            composable(ROUTE_APPS) {
                                AppsScreen(
                                    state = appsState,
                                    iconCache = viewModel.iconCache,
                                    onTabSelected = viewModel::setActiveTab,
                                    onSearchChange = viewModel::setSearchQuery,
                                    onSortSelected = viewModel::selectSortOption,
                                    onToggleSortDirection = viewModel::toggleSortDirection,
                                    onRefresh = viewModel::refreshApps,
                                    onAppClick = viewModel::openDetails,
                                    onAppLongClick = { viewModel.toggleSelection(it.packageName) },
                                    onExtractSingle = viewModel::extractSingle,
                                    onSelectAll = viewModel::selectAllVisible,
                                    onClearSelection = viewModel::clearSelection,
                                    onExtractSelected = viewModel::extractSelected,
                                )
                            }
                            composable(ROUTE_EXTRACTED) {
                                ExtractedScreen(
                                    state = extractedState,
                                    preferences = preferences,
                                    activeLocale = activeLocale,
                                    onRefresh = viewModel::refreshExtractedFiles,
                                    onBrowseApps = { navigateTo(ROUTE_APPS) },
                                    onInspect = viewModel::inspectArchive,
                                    onShare = viewModel::shareExtractedFile,
                                    onOpenPlayStore = viewModel::openPlayStore,
                                    onRequestDelete = viewModel::requestDeleteExtracted,
                                    onConfirmDelete = viewModel::confirmDeleteExtracted,
                                    onCancelDelete = viewModel::cancelDeleteExtracted,
                                )
                            }
                            composable(ROUTE_SETTINGS) {
                                SettingsScreen(
                                    preferences = preferences,
                                    sampleFileName = viewModel.sampleFileName(preferences.fileNameTokens),
                                    onLanguageSelected = viewModel::setLanguage,
                                    onThemeSelected = viewModel::setThemeMode,
                                    onAccentSelected = viewModel::setAccentColor,
                                    onDynamicColorChange = viewModel::setDynamicColor,
                                    onChooseFolder = { folderPickerLauncher.launch(null) },
                                    onResetFolder = viewModel::resetCustomFolder,
                                    onToggleFileNameToken = viewModel::toggleFileNameToken,
                                )
                            }
                        }
                    }
                }
            }

            // App details bottom sheet
            appsState.detailApp?.let { app ->
                AppDetailsBottomSheet(
                    app = app,
                    iconCache = viewModel.iconCache,
                    activeLocale = activeLocale,
                    onDismiss = viewModel::closeDetails,
                    onExtract = { viewModel.extractSingle(app) },
                    onShare = { viewModel.shareApp(app) },
                    onSaveIcon = { viewModel.saveAppIcon(app) },
                    onOpen = { viewModel.launchApp(app) },
                    onUninstall = { viewModel.uninstallApp(app) },
                    onAppInfo = { viewModel.openAppInfo(app) },
                    onPlayStore = { viewModel.openPlayStore(app.packageName) },
                    onCopyPath = viewModel::copyApkPath,
                )
            }

            // Archive inspector bottom sheet
            extractedState.inspection?.let { inspection ->
                ArchiveInspectorSheet(
                    state = inspection,
                    onDismiss = viewModel::dismissInspection,
                )
            }

            // Extraction progress & results dialog
            ExtractionProgressDialog(
                progress = extractionProgress,
                onCancel = viewModel::cancelExtraction,
                onDismiss = viewModel::dismissExtractionDialog,
            )
        }
    }
}
