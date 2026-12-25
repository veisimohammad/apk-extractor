package com.example.data

enum class AppTab {
    INSTALLED,
    SYSTEM,
}

enum class SortOption {
    NAME,
    SIZE,
    INSTALL_DATE,
    UPDATE_DATE,
}

enum class LanguageOption(val tag: String) {
    SYSTEM("system"),
    ENGLISH("en"),
    PERSIAN("fa");

    companion object {
        fun fromTag(value: String?): LanguageOption =
            entries.firstOrNull { it.tag == value } ?: PERSIAN
    }
}

enum class ThemeMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromKey(value: String?): ThemeMode =
            entries.firstOrNull { it.key == value } ?: SYSTEM
    }
}

enum class AccentColor(val key: String) {
    INDIGO("indigo"),
    EMERALD("emerald"),
    VIOLET("violet"),
    ORANGE("orange");

    companion object {
        fun fromKey(value: String?): AccentColor =
            entries.firstOrNull { it.key == value } ?: INDIGO
    }
}

enum class FileNameToken(val key: String) {
    APP_NAME("app_name"),
    PACKAGE_NAME("package_name"),
    VERSION_NAME("version_name"),
    VERSION_CODE("version_code");

    companion object {
        val DEFAULT_LIST: List<FileNameToken> = listOf(APP_NAME, VERSION_NAME)

        fun fromKey(value: String): FileNameToken? =
            entries.firstOrNull { it.key == value }
    }
}

data class UserPreferences(
    val language: LanguageOption = LanguageOption.PERSIAN,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val accentColor: AccentColor = AccentColor.INDIGO,
    val useDynamicColor: Boolean = false,
    val customFolderUri: String? = null,
    val customFolderName: String? = null,
    val fileNameTokens: List<FileNameToken> = FileNameToken.DEFAULT_LIST,
)

data class AppInfoModel(
    val label: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val isSystemApp: Boolean,
    val minSdk: Int,
    val targetSdk: Int,
    val firstInstallTime: Long,
    val lastUpdateTime: Long,
    val sourceDir: String,
    val splitSourceDirs: List<String>,
    val totalSizeBytes: Long,
    val requestedPermissions: List<String>,
) {
    val isSplitApk: Boolean get() = splitSourceDirs.isNotEmpty()
    val splitCount: Int get() = if (splitSourceDirs.isEmpty()) 1 else splitSourceDirs.size + 1
}

enum class ExtractionErrorType {
    LOW_STORAGE,
    UNREADABLE_FILE,
    FOLDER_PERMISSION,
    CANCELLED,
    UNKNOWN,
}

data class ExtractionResult(
    val appName: String,
    val packageName: String,
    val success: Boolean,
    val isSplit: Boolean,
    val outputDisplayName: String? = null,
    val outputUriString: String? = null,
    val errorType: ExtractionErrorType? = null,
    val errorDetail: String? = null,
)

data class ExtractionProgress(
    val isRunning: Boolean = false,
    val isFinished: Boolean = false,
    val isCancelled: Boolean = false,
    val currentIndex: Int = 0,
    val totalCount: Int = 0,
    val currentAppName: String = "",
    val currentIsSplit: Boolean = false,
    val currentFileFraction: Float = 0f,
    val results: List<ExtractionResult> = emptyList(),
) {
    val succeededCount: Int get() = results.count { it.success }
    val failedCount: Int get() = results.count { !it.success && it.errorType != ExtractionErrorType.CANCELLED }
    val overallFraction: Float
        get() {
            if (totalCount <= 0) return 0f
            val completed = (currentIndex - 1).coerceAtLeast(0)
            return ((completed + currentFileFraction) / totalCount).coerceIn(0f, 1f)
        }
}

enum class BackupSourceType {
    MEDIA_STORE,
    SAF,
    APP_DIR,
}

data class ExtractedFileModel(
    val id: String,
    val displayName: String,
    val uriString: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val isApksBundle: Boolean,
    val sourceType: BackupSourceType,
    val filePath: String? = null,
    val inferredPackageName: String? = null,
)

data class ArchiveEntryInfo(
    val name: String,
    val uncompressedSize: Long,
    val compressedSize: Long,
    val isApk: Boolean,
)

data class ArchiveInspectionState(
    val file: ExtractedFileModel,
    val isLoading: Boolean = true,
    val entries: List<ArchiveEntryInfo> = emptyList(),
    val totalUncompressedSize: Long = 0L,
    val errorMessage: Boolean = false,
)

sealed interface UiMessage {
    data class IconSaved(val fileName: String) : UiMessage
    data object IconSaveFailed : UiMessage
    data object PathCopied : UiMessage
    data object FileDeleted : UiMessage
    data object DeleteFailed : UiMessage
    data object ShareFailed : UiMessage
    data object OpenAppFailed : UiMessage
    data object PlayStoreFailed : UiMessage
    data object SystemUninstallHint : UiMessage
    data object FolderUpdated : UiMessage
    data object FolderReset : UiMessage
    data class ExtractionSaved(val fileName: String) : UiMessage
    data object SharePreparing : UiMessage
}
