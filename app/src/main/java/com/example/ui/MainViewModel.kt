package com.example.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AccentColor
import com.example.data.ApkExtractorEngine
import com.example.data.AppIconCache
import com.example.data.AppInfoModel
import com.example.data.AppTab
import com.example.data.ArchiveInspectionState
import com.example.data.ExtractedFileModel
import com.example.data.ExtractionProgress
import com.example.data.FileNameToken
import com.example.data.LanguageOption
import com.example.data.PackageRepository
import com.example.data.PreferencesRepository
import com.example.data.SortOption
import com.example.data.ThemeMode
import com.example.data.UiMessage
import com.example.data.UserPreferences
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AppsUiState(
    val isLoading: Boolean = true,
    val activeTab: AppTab = AppTab.INSTALLED,
    val searchQuery: String = "",
    val sortOption: SortOption = SortOption.NAME,
    val sortAscending: Boolean = true,
    val installedCount: Int = 0,
    val systemCount: Int = 0,
    val visibleApps: List<AppInfoModel> = emptyList(),
    val selectedPackages: Set<String> = emptySet(),
    val detailApp: AppInfoModel? = null,
) {
    val isMultiSelectActive: Boolean get() = selectedPackages.isNotEmpty()
}

data class ExtractedUiState(
    val isLoading: Boolean = false,
    val files: List<ExtractedFileModel> = emptyList(),
    val pendingDelete: ExtractedFileModel? = null,
    val inspection: ArchiveInspectionState? = null,
) {
    val totalSizeBytes: Long get() = files.sumOf { it.sizeBytes }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    val iconCache = AppIconCache(application)
    private val preferencesRepository = PreferencesRepository(application)
    private val packageRepository = PackageRepository(application)
    private val extractorEngine = ApkExtractorEngine(application)

    val preferences: StateFlow<UserPreferences> = preferencesRepository.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, UserPreferences())

    private val _allApps = MutableStateFlow<List<AppInfoModel>>(emptyList())
    private val _isLoadingApps = MutableStateFlow(true)
    private val _activeTab = MutableStateFlow(AppTab.INSTALLED)
    private val _searchQuery = MutableStateFlow("")
    private val _sortOption = MutableStateFlow(SortOption.NAME)
    private val _sortAscending = MutableStateFlow(true)
    private val _selectedPackages = MutableStateFlow<Set<String>>(emptySet())
    private val _detailApp = MutableStateFlow<AppInfoModel?>(null)

    private val _extractionProgress = MutableStateFlow(ExtractionProgress())
    val extractionProgress: StateFlow<ExtractionProgress> = _extractionProgress.asStateFlow()

    private val _extractedUiState = MutableStateFlow(ExtractedUiState())
    val extractedUiState: StateFlow<ExtractedUiState> = _extractedUiState.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 8)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    private val _shareIntents = MutableSharedFlow<Intent>(extraBufferCapacity = 4)
    val shareIntents: SharedFlow<Intent> = _shareIntents.asSharedFlow()

    private var extractionJob: Job? = null
    private var appsRefreshJob: Job? = null

    val appsUiState: StateFlow<AppsUiState> = combine(
        _allApps,
        _isLoadingApps,
        _activeTab,
        _searchQuery,
        _sortOption,
        _sortAscending,
        _selectedPackages,
        _detailApp,
    ) { args ->
        @Suppress("UNCHECKED_CAST")
        val allApps = args[0] as List<AppInfoModel>
        val isLoading = args[1] as Boolean
        val tab = args[2] as AppTab
        val query = args[3] as String
        val sort = args[4] as SortOption
        val ascending = args[5] as Boolean
        @Suppress("UNCHECKED_CAST")
        val selected = args[6] as Set<String>
        val detail = args[7] as AppInfoModel?

        val installed = allApps.filter { !it.isSystemApp }
        val system = allApps.filter { it.isSystemApp }
        val tabApps = if (tab == AppTab.INSTALLED) installed else system
        val trimmed = query.trim()
        val filtered = if (trimmed.isEmpty()) {
            tabApps
        } else {
            tabApps.filter {
                it.label.contains(trimmed, ignoreCase = true) ||
                    it.packageName.contains(trimmed, ignoreCase = true)
            }
        }
        val comparator = when (sort) {
            SortOption.NAME -> compareBy<AppInfoModel, String>(String.CASE_INSENSITIVE_ORDER) { it.label }
            SortOption.SIZE -> compareBy<AppInfoModel> { it.totalSizeBytes }
            SortOption.INSTALL_DATE -> compareBy<AppInfoModel> { it.firstInstallTime }
            SortOption.UPDATE_DATE -> compareBy<AppInfoModel> { it.lastUpdateTime }
        }
        val sorted = if (ascending) filtered.sortedWith(comparator) else filtered.sortedWith(comparator.reversed())

        AppsUiState(
            isLoading = isLoading,
            activeTab = tab,
            searchQuery = query,
            sortOption = sort,
            sortAscending = ascending,
            installedCount = installed.size,
            systemCount = system.size,
            visibleApps = sorted,
            selectedPackages = selected,
            detailApp = detail,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppsUiState())

    init {
        viewModelScope.launch {
            // Show the last known list immediately; refresh it quietly in the background.
            val cached = packageRepository.loadCachedApps()
            if (cached.isNotEmpty()) {
                _allApps.value = cached
                _isLoadingApps.value = false
            }
            refreshApps()
        }
        viewModelScope.launch {
            preferences.collect {
                refreshExtractedFiles()
            }
        }
    }

    fun refreshApps() {
        if (appsRefreshJob?.isActive == true) return
        appsRefreshJob = viewModelScope.launch {
            // Do not replace a usable cached list with a full-screen loading state.
            if (_allApps.value.isEmpty()) _isLoadingApps.value = true
            val loaded = packageRepository.loadAllApps()
            if (loaded.isNotEmpty() || _allApps.value.isEmpty()) {
                _allApps.value = loaded
                packageRepository.saveCachedApps(loaded)
                _selectedPackages.update { current ->
                    current.filter { pkg -> loaded.any { it.packageName == pkg } }.toSet()
                }
                _detailApp.update { current ->
                    current?.let { selected -> loaded.firstOrNull { it.packageName == selected.packageName } }
                }
            }
            _isLoadingApps.value = false
        }
    }

    fun refreshExtractedFiles() {
        viewModelScope.launch {
            _extractedUiState.update { it.copy(isLoading = true) }
            val files = extractorEngine.listExtractedFiles(preferences.value)
            _extractedUiState.update { it.copy(isLoading = false, files = files) }
        }
    }

    fun setActiveTab(tab: AppTab) {
        _activeTab.value = tab
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectSortOption(option: SortOption) {
        if (_sortOption.value == option) {
            _sortAscending.value = !_sortAscending.value
        } else {
            _sortOption.value = option
            _sortAscending.value = option == SortOption.NAME
        }
    }

    fun toggleSortDirection() {
        _sortAscending.value = !_sortAscending.value
    }

    fun toggleSelection(packageName: String) {
        _selectedPackages.update { current ->
            if (packageName in current) current - packageName else current + packageName
        }
    }

    fun selectAllVisible() {
        val visible = appsUiState.value.visibleApps.map { it.packageName }.toSet()
        _selectedPackages.value = visible
    }

    fun clearSelection() {
        _selectedPackages.value = emptySet()
    }

    fun openDetails(app: AppInfoModel) {
        _detailApp.value = app
    }

    fun closeDetails() {
        _detailApp.value = null
    }

    fun extractSingle(app: AppInfoModel) {
        startExtraction(listOf(app))
    }

    fun extractSelected() {
        val selectedPkgs = _selectedPackages.value
        if (selectedPkgs.isEmpty()) return
        val targets = _allApps.value.filter { it.packageName in selectedPkgs }
        if (targets.isEmpty()) return
        _selectedPackages.value = emptySet()
        startExtraction(targets)
    }

    private fun startExtraction(targets: List<AppInfoModel>) {
        if (extractionJob?.isActive == true) return
        val currentPrefs = preferences.value
        extractionJob = viewModelScope.launch {
            val results = extractorEngine.extractApps(
                apps = targets,
                prefs = currentPrefs,
                onProgress = { progress -> _extractionProgress.value = progress },
            )
            refreshExtractedFiles()
            if (results.size == 1 && results.first().success) {
                results.first().outputDisplayName?.let { name ->
                    _messages.emit(UiMessage.ExtractionSaved(name))
                }
            }
        }
    }

    fun cancelExtraction() {
        extractorEngine.cancelExtraction()
    }

    fun dismissExtractionDialog() {
        if (!_extractionProgress.value.isRunning) {
            _extractionProgress.value = ExtractionProgress()
        }
    }

    fun shareApp(app: AppInfoModel) {
        viewModelScope.launch {
            _messages.emit(UiMessage.SharePreparing)
            val intent = extractorEngine.prepareShareIntentForApp(app, preferences.value)
            if (intent != null) {
                _shareIntents.emit(intent)
            } else {
                _messages.emit(UiMessage.ShareFailed)
            }
        }
    }

    fun saveAppIcon(app: AppInfoModel) {
        viewModelScope.launch {
            val savedName = iconCache.saveIconAsPng(app)
            if (savedName != null) {
                _messages.emit(UiMessage.IconSaved(savedName))
            } else {
                _messages.emit(UiMessage.IconSaveFailed)
            }
        }
    }

    fun launchApp(app: AppInfoModel) {
        if (!packageRepository.launchApp(app.packageName)) {
            _messages.tryEmit(UiMessage.OpenAppFailed)
        }
    }

    fun uninstallApp(app: AppInfoModel) {
        if (app.isSystemApp) {
            _messages.tryEmit(UiMessage.SystemUninstallHint)
        }
        packageRepository.uninstallApp(app.packageName)
    }

    fun openAppInfo(app: AppInfoModel) {
        packageRepository.openAppInfo(app.packageName)
    }

    fun openPlayStore(packageName: String) {
        if (!packageRepository.openPlayStore(packageName)) {
            _messages.tryEmit(UiMessage.PlayStoreFailed)
        }
    }

    fun copyApkPath(path: String) {
        val clipboard = getApplication<Application>().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("APK path", path))
        _messages.tryEmit(UiMessage.PathCopied)
    }

    fun shareExtractedFile(file: ExtractedFileModel) {
        viewModelScope.launch {
            _messages.emit(UiMessage.SharePreparing)
            val intent = extractorEngine.prepareShareIntentForExtracted(file)
            if (intent != null) {
                _shareIntents.emit(intent)
            } else {
                _messages.emit(UiMessage.ShareFailed)
            }
        }
    }

    fun requestDeleteExtracted(file: ExtractedFileModel) {
        _extractedUiState.update { it.copy(pendingDelete = file) }
    }

    fun cancelDeleteExtracted() {
        _extractedUiState.update { it.copy(pendingDelete = null) }
    }

    fun confirmDeleteExtracted() {
        val file = _extractedUiState.value.pendingDelete ?: return
        _extractedUiState.update { it.copy(pendingDelete = null) }
        viewModelScope.launch {
            val ok = extractorEngine.deleteExtractedFile(file)
            if (ok) {
                _messages.emit(UiMessage.FileDeleted)
                refreshExtractedFiles()
            } else {
                _messages.emit(UiMessage.DeleteFailed)
            }
        }
    }

    fun inspectArchive(file: ExtractedFileModel) {
        _extractedUiState.update {
            it.copy(inspection = ArchiveInspectionState(file = file, isLoading = true))
        }
        viewModelScope.launch {
            val entries = extractorEngine.inspectArchive(file)
            _extractedUiState.update { state ->
                if (entries == null) {
                    state.copy(
                        inspection = ArchiveInspectionState(
                            file = file,
                            isLoading = false,
                            errorMessage = true,
                        )
                    )
                } else {
                    state.copy(
                        inspection = ArchiveInspectionState(
                            file = file,
                            isLoading = false,
                            entries = entries,
                            totalUncompressedSize = entries.sumOf { e -> e.uncompressedSize },
                        )
                    )
                }
            }
        }
    }

    fun dismissInspection() {
        _extractedUiState.update { it.copy(inspection = null) }
    }

    // Settings mutations
    fun setLanguage(language: LanguageOption) {
        viewModelScope.launch { preferencesRepository.setLanguage(language) }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { preferencesRepository.setThemeMode(mode) }
    }

    fun setAccentColor(accent: AccentColor) {
        viewModelScope.launch { preferencesRepository.setAccentColor(accent) }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setDynamicColor(enabled) }
    }

    fun setCustomFolder(uriString: String, displayName: String) {
        viewModelScope.launch {
            preferencesRepository.setCustomFolder(uriString, displayName)
            _messages.emit(UiMessage.FolderUpdated)
        }
    }

    fun resetCustomFolder() {
        viewModelScope.launch {
            preferencesRepository.setCustomFolder(null, null)
            _messages.emit(UiMessage.FolderReset)
        }
    }

    fun toggleFileNameToken(token: FileNameToken) {
        viewModelScope.launch { preferencesRepository.toggleFileNameToken(token) }
    }

    fun sampleFileName(tokens: List<FileNameToken>): String =
        extractorEngine.buildSampleFileName(tokens)
}
