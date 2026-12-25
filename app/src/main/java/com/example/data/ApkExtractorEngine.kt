package com.example.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

class ApkExtractorEngine(private val context: Context) {

    private val bufferSize = 64 * 1024
    private val mediaStoreFolder = "${Environment.DIRECTORY_DOWNLOADS}/ApkExtractor"
    private val cancelFlag = AtomicBoolean(false)

    fun cancelExtraction() {
        cancelFlag.set(true)
    }

    fun resetCancel() {
        cancelFlag.set(false)
    }

    fun buildFileName(app: AppInfoModel, tokens: List<FileNameToken>): String {
        val activeTokens = tokens.ifEmpty { FileNameToken.DEFAULT_LIST }
        val parts = activeTokens.mapNotNull { token ->
            when (token) {
                FileNameToken.APP_NAME -> sanitize(app.label)
                FileNameToken.PACKAGE_NAME -> sanitize(app.packageName)
                FileNameToken.VERSION_NAME -> sanitize("v${app.versionName}")
                FileNameToken.VERSION_CODE -> sanitize("${app.versionCode}")
            }.takeIf { it.isNotBlank() }
        }
        val base = parts.joinToString("_").ifBlank { sanitize(app.packageName) }
        val ext = if (app.isSplitApk) "apks" else "apk"
        return "$base.$ext"
    }

    fun buildSampleFileName(tokens: List<FileNameToken>): String {
        val sample = AppInfoModel(
            label = "MyApp",
            packageName = "com.example.myapp",
            versionName = "2.4.1",
            versionCode = 241L,
            isSystemApp = false,
            minSdk = 26,
            targetSdk = 36,
            firstInstallTime = 0L,
            lastUpdateTime = 0L,
            sourceDir = "",
            splitSourceDirs = emptyList(),
            totalSizeBytes = 0L,
            requestedPermissions = emptyList(),
        )
        return buildFileName(sample, tokens)
    }

    suspend fun extractApps(
        apps: List<AppInfoModel>,
        prefs: UserPreferences,
        onProgress: (ExtractionProgress) -> Unit,
    ): List<ExtractionResult> = withContext(Dispatchers.IO) {
        resetCancel()
        val results = mutableListOf<ExtractionResult>()
        val total = apps.size

        apps.forEachIndexed { idx, app ->
            if (cancelFlag.get()) {
                results.add(
                    ExtractionResult(
                        appName = app.label,
                        packageName = app.packageName,
                        success = false,
                        isSplit = app.isSplitApk,
                        errorType = ExtractionErrorType.CANCELLED,
                    )
                )
                return@forEachIndexed
            }

            onProgress(
                ExtractionProgress(
                    isRunning = true,
                    currentIndex = idx + 1,
                    totalCount = total,
                    currentAppName = app.label,
                    currentIsSplit = app.isSplitApk,
                    currentFileFraction = 0f,
                    results = results.toList(),
                )
            )

            val result = extractSingleApp(
                app = app,
                prefs = prefs,
                onFileFraction = { fraction ->
                    onProgress(
                        ExtractionProgress(
                            isRunning = true,
                            currentIndex = idx + 1,
                            totalCount = total,
                            currentAppName = app.label,
                            currentIsSplit = app.isSplitApk,
                            currentFileFraction = fraction,
                            results = results.toList(),
                        )
                    )
                }
            )
            results.add(result)

            if (result.errorType == ExtractionErrorType.CANCELLED) {
                return@forEachIndexed
            }
        }

        val wasCancelled = cancelFlag.get()
        onProgress(
            ExtractionProgress(
                isRunning = false,
                isFinished = true,
                isCancelled = wasCancelled,
                currentIndex = total,
                totalCount = total,
                currentFileFraction = if (wasCancelled) 0f else 1f,
                results = results.toList(),
            )
        )
        results
    }

    private suspend fun extractSingleApp(
        app: AppInfoModel,
        prefs: UserPreferences,
        onFileFraction: (Float) -> Unit,
    ): ExtractionResult {
        val sourceFiles = buildList {
            add(File(app.sourceDir))
            app.splitSourceDirs.forEach { add(File(it)) }
        }

        // Validate source files are readable
        for (file in sourceFiles) {
            if (!file.exists() || !file.canRead()) {
                return ExtractionResult(
                    appName = app.label,
                    packageName = app.packageName,
                    success = false,
                    isSplit = app.isSplitApk,
                    errorType = ExtractionErrorType.UNREADABLE_FILE,
                    errorDetail = file.name,
                )
            }
        }

        val totalBytes = sourceFiles.sumOf { it.length() }.coerceAtLeast(1L)
        if (!hasEnoughStorage(totalBytes + 8L * 1024L * 1024L)) {
            return ExtractionResult(
                appName = app.label,
                packageName = app.packageName,
                success = false,
                isSplit = app.isSplitApk,
                errorType = ExtractionErrorType.LOW_STORAGE,
            )
        }

        val fileName = buildFileName(app, prefs.fileNameTokens)
        val mimeType = if (app.isSplitApk) "application/zip" else "application/vnd.android.package-archive"

        val destination = createDestination(fileName, mimeType, prefs.customFolderUri)
            ?: return ExtractionResult(
                appName = app.label,
                packageName = app.packageName,
                success = false,
                isSplit = app.isSplitApk,
                errorType = if (prefs.customFolderUri != null) {
                    ExtractionErrorType.FOLDER_PERMISSION
                } else {
                    ExtractionErrorType.UNKNOWN
                },
            )

        return try {
            destination.outputStream.use { rawOut ->
                if (app.isSplitApk) {
                    writeApksBundle(sourceFiles, rawOut, totalBytes, app.label, onFileFraction)
                } else {
                    writeSingleApk(sourceFiles.first(), rawOut, totalBytes, onFileFraction)
                }
            }
            destination.finalizePending()
            ExtractionResult(
                appName = app.label,
                packageName = app.packageName,
                success = true,
                isSplit = app.isSplitApk,
                outputDisplayName = destination.displayName,
                outputUriString = destination.uri.toString(),
            )
        } catch (_: CancellationException) {
            destination.abortAndDelete()
            ExtractionResult(
                appName = app.label,
                packageName = app.packageName,
                success = false,
                isSplit = app.isSplitApk,
                errorType = ExtractionErrorType.CANCELLED,
            )
        } catch (_: SecurityException) {
            destination.abortAndDelete()
            ExtractionResult(
                appName = app.label,
                packageName = app.packageName,
                success = false,
                isSplit = app.isSplitApk,
                errorType = ExtractionErrorType.UNREADABLE_FILE,
            )
        } catch (_: FileNotFoundException) {
            destination.abortAndDelete()
            ExtractionResult(
                appName = app.label,
                packageName = app.packageName,
                success = false,
                isSplit = app.isSplitApk,
                errorType = ExtractionErrorType.UNREADABLE_FILE,
            )
        } catch (e: Exception) {
            destination.abortAndDelete()
            val isNoSpace = e.message?.contains("ENOSPC", ignoreCase = true) == true ||
                e.message?.contains("space", ignoreCase = true) == true
            ExtractionResult(
                appName = app.label,
                packageName = app.packageName,
                success = false,
                isSplit = app.isSplitApk,
                errorType = if (isNoSpace) ExtractionErrorType.LOW_STORAGE else ExtractionErrorType.UNKNOWN,
                errorDetail = e.message,
            )
        }
    }

    private suspend fun writeSingleApk(
        sourceFile: File,
        rawOut: OutputStream,
        totalBytes: Long,
        onProgress: (Float) -> Unit,
    ) {
        val buffer = ByteArray(bufferSize)
        var copied = 0L
        BufferedInputStream(FileInputStream(sourceFile), bufferSize).use { input ->
            BufferedOutputStream(rawOut, bufferSize).use { output ->
                while (true) {
                    coroutineContext.ensureActive()
                    if (cancelFlag.get()) throw CancellationException("User cancelled")
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    copied += read
                    onProgress((copied.toFloat() / totalBytes).coerceIn(0f, 1f))
                }
                output.flush()
            }
        }
    }

    /**
     * Bundles base.apk and all split APKs into a single STORED .apks ZIP archive.
     * STORED avoids double-compressing already compressed APK entries and keeps extraction fast.
     */
    private suspend fun writeApksBundle(
        sourceFiles: List<File>,
        rawOut: OutputStream,
        totalBytes: Long,
        appLabel: String,
        onProgress: (Float) -> Unit,
    ) {
        val buffer = ByteArray(bufferSize)
        var copied = 0L
        val usedNames = mutableSetOf<String>()

        ZipOutputStream(BufferedOutputStream(rawOut, bufferSize)).use { zipOut ->
            zipOut.setMethod(ZipOutputStream.STORED)
            sourceFiles.forEachIndexed { index, file ->
                coroutineContext.ensureActive()
                if (cancelFlag.get()) throw CancellationException("User cancelled")

                // Keep every original APK part; only make archive entry names easier to identify.
                val appFilePrefix = sanitize(appLabel).ifBlank { "app" }
                val rawEntryName = if (index == 0) {
                    appFilePrefix + ".apk"
                } else {
                    appFilePrefix + "_" + file.name
                }
                var entryName = rawEntryName
                var suffix = 1
                while (!usedNames.add(entryName)) {
                    entryName = "${rawEntryName.removeSuffix(".apk")}_$suffix.apk"
                    suffix++
                }

                // Compute CRC32 for STORED entry header (required by ZIP spec)
                val crc = CRC32()
                val size = file.length()
                BufferedInputStream(FileInputStream(file), bufferSize).use { crcIn ->
                    while (true) {
                        if (cancelFlag.get()) throw CancellationException("User cancelled")
                        val read = crcIn.read(buffer)
                        if (read <= 0) break
                        crc.update(buffer, 0, read)
                    }
                }

                val entry = ZipEntry(entryName).apply {
                    method = ZipOutputStream.STORED
                    this.size = size
                    compressedSize = size
                    this.crc = crc.value
                }
                zipOut.putNextEntry(entry)

                BufferedInputStream(FileInputStream(file), bufferSize).use { input ->
                    while (true) {
                        coroutineContext.ensureActive()
                        if (cancelFlag.get()) throw CancellationException("User cancelled")
                        val read = input.read(buffer)
                        if (read <= 0) break
                        zipOut.write(buffer, 0, read)
                        copied += read
                        onProgress((copied.toFloat() / totalBytes).coerceIn(0f, 1f))
                    }
                }
                zipOut.closeEntry()
            }
            zipOut.flush()
        }
    }

    suspend fun listExtractedFiles(prefs: UserPreferences): List<ExtractedFileModel> =
        withContext(Dispatchers.IO) {
            val items = mutableListOf<ExtractedFileModel>()

            val customUriStr = prefs.customFolderUri
            if (!customUriStr.isNullOrBlank()) {
                items.addAll(listSafFiles(Uri.parse(customUriStr)))
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                items.addAll(listMediaStoreFiles())
            } else {
                items.addAll(listAppDirFiles())
            }

            items.sortedByDescending { it.lastModified }
        }

    private fun listMediaStoreFiles(): List<ExtractedFileModel> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        val result = mutableListOf<ExtractedFileModel>()
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.SIZE,
            MediaStore.Downloads.DATE_MODIFIED,
            MediaStore.Downloads.RELATIVE_PATH,
        )
        val selection = "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
        val selectionArgs = arrayOf("$mediaStoreFolder%")

        try {
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.Downloads.DATE_MODIFIED} DESC",
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED)

                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameCol) ?: continue
                    val lower = name.lowercase()
                    if (!lower.endsWith(".apk") && !lower.endsWith(".apks")) continue
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
                    val size = cursor.getLong(sizeCol)
                    val mod = cursor.getLong(dateCol) * 1000L
                    result.add(
                        ExtractedFileModel(
                            id = "ms_$id",
                            displayName = name,
                            uriString = uri.toString(),
                            sizeBytes = size,
                            lastModified = mod,
                            isApksBundle = lower.endsWith(".apks"),
                            sourceType = BackupSourceType.MEDIA_STORE,
                            inferredPackageName = inferPackageName(name),
                        )
                    )
                }
            }
        } catch (_: Exception) {
            // Return what we collected
        }
        return result
    }

    private fun listSafFiles(treeUri: Uri): List<ExtractedFileModel> {
        val result = mutableListOf<ExtractedFileModel>()
        try {
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val docIdCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameCol) ?: continue
                    val lower = name.lowercase()
                    if (!lower.endsWith(".apk") && !lower.endsWith(".apks")) continue
                    val docId = cursor.getString(docIdCol)
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    result.add(
                        ExtractedFileModel(
                            id = "saf_$docId",
                            displayName = name,
                            uriString = docUri.toString(),
                            sizeBytes = cursor.getLong(sizeCol),
                            lastModified = cursor.getLong(dateCol),
                            isApksBundle = lower.endsWith(".apks"),
                            sourceType = BackupSourceType.SAF,
                            inferredPackageName = inferPackageName(name),
                        )
                    )
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return result
    }

    private fun listAppDirFiles(): List<ExtractedFileModel> {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "ApkExtractor")
        if (!dir.exists()) return emptyList()
        return dir.listFiles().orEmpty()
            .filter { it.isFile && (it.name.endsWith(".apk", true) || it.name.endsWith(".apks", true)) }
            .map { file ->
                ExtractedFileModel(
                    id = "file_${file.absolutePath}",
                    displayName = file.name,
                    uriString = Uri.fromFile(file).toString(),
                    sizeBytes = file.length(),
                    lastModified = file.lastModified(),
                    isApksBundle = file.name.endsWith(".apks", true),
                    sourceType = BackupSourceType.APP_DIR,
                    filePath = file.absolutePath,
                    inferredPackageName = inferPackageName(file.name),
                )
            }
    }

    suspend fun deleteExtractedFile(file: ExtractedFileModel): Boolean = withContext(Dispatchers.IO) {
        try {
            when (file.sourceType) {
                BackupSourceType.MEDIA_STORE -> {
                    context.contentResolver.delete(Uri.parse(file.uriString), null, null) > 0
                }
                BackupSourceType.SAF -> {
                    DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(file.uriString))
                }
                BackupSourceType.APP_DIR -> {
                    file.filePath?.let { File(it).delete() } ?: false
                }
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun inspectArchive(file: ExtractedFileModel): List<ArchiveEntryInfo>? =
        withContext(Dispatchers.IO) {
            try {
                val inputStream = context.contentResolver.openInputStream(Uri.parse(file.uriString))
                    ?: return@withContext null
                val entries = mutableListOf<ArchiveEntryInfo>()
                ZipInputStream(BufferedInputStream(inputStream, bufferSize)).use { zis ->
                    var entry = zis.nextEntry
                    var safetyCount = 0
                    while (entry != null && safetyCount < 1000) {
                        if (!entry.isDirectory) {
                            entries.add(
                                ArchiveEntryInfo(
                                    name = entry.name,
                                    uncompressedSize = entry.size.coerceAtLeast(0L),
                                    compressedSize = entry.compressedSize.coerceAtLeast(0L),
                                    isApk = entry.name.endsWith(".apk", ignoreCase = true),
                                )
                            )
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                        safetyCount++
                    }
                }
                entries.sortedWith(compareByDescending<ArchiveEntryInfo> { it.isApk }.thenBy { it.name })
            } catch (_: Exception) {
                null
            }
        }

    /**
     * Stages an app's APK or split .apks bundle in cacheDir/shared_apks and returns a FileProvider URI.
     */
    suspend fun prepareShareIntentForApp(
        app: AppInfoModel,
        prefs: UserPreferences,
    ): Intent? = withContext(Dispatchers.IO) {
        try {
            val shareDir = File(context.cacheDir, "shared_apks")
            cleanOldSharedFiles(shareDir)
            if (!shareDir.exists()) shareDir.mkdirs()

            val fileName = buildFileName(app, prefs.fileNameTokens)
            val target = File(shareDir, fileName)
            val sourceFiles = buildList {
                add(File(app.sourceDir))
                app.splitSourceDirs.forEach { add(File(it)) }
            }
            val total = sourceFiles.sumOf { it.length() }.coerceAtLeast(1L)
            resetCancel()
            FileOutputStream(target).use { out ->
                if (app.isSplitApk) {
                    writeApksBundle(sourceFiles, out, total, app.label) {}
                } else {
                    writeSingleApk(sourceFiles.first(), out, total) {}
                }
            }
            buildShareIntent(target, app.isSplitApk)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Stages an extracted file URI into cacheDir/shared_apks so FileProvider grants universal read access.
     */
    suspend fun prepareShareIntentForExtracted(file: ExtractedFileModel): Intent? =
        withContext(Dispatchers.IO) {
            try {
                val shareDir = File(context.cacheDir, "shared_apks")
                cleanOldSharedFiles(shareDir)
                if (!shareDir.exists()) shareDir.mkdirs()

                val target = File(shareDir, file.displayName)
                context.contentResolver.openInputStream(Uri.parse(file.uriString))?.use { input ->
                    FileOutputStream(target).use { out ->
                        input.copyTo(out, bufferSize)
                    }
                } ?: return@withContext null

                buildShareIntent(target, file.isApksBundle)
            } catch (_: Exception) {
                null
            }
        }

    private fun buildShareIntent(file: File, isApksBundle: Boolean): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val mime = if (isApksBundle) "application/zip" else "application/vnd.android.package-archive"
        return Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun cleanOldSharedFiles(dir: File) {
        if (!dir.exists()) return
        val cutoff = System.currentTimeMillis() - 10 * 60 * 1000L
        dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    private fun hasEnoughStorage(requiredBytes: Long): Boolean = try {
        val path = Environment.getDataDirectory()
        val stat = StatFs(path.absolutePath)
        stat.availableBytes >= requiredBytes
    } catch (_: Exception) {
        true
    }

    private fun createDestination(
        fileName: String,
        mimeType: String,
        customFolderUri: String?,
    ): ExtractionDestination? {
        if (!customFolderUri.isNullOrBlank()) {
            return createSafDestination(Uri.parse(customFolderUri), fileName, mimeType)
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            createMediaStoreDestination(fileName, mimeType)
        } else {
            createAppDirDestination(fileName)
        }
    }

    private fun createMediaStoreDestination(
        fileName: String,
        mimeType: String,
    ): ExtractionDestination? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, mediaStoreFolder)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        val out = resolver.openOutputStream(uri) ?: run {
            resolver.delete(uri, null, null)
            return null
        }
        return object : ExtractionDestination {
            override val uri: Uri = uri
            override val displayName: String = fileName
            override val outputStream: OutputStream = out
            override fun finalizePending() {
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            }
            override fun abortAndDelete() {
                try { resolver.delete(uri, null, null) } catch (_: Exception) {}
            }
        }
    }

    private fun createSafDestination(
        treeUri: Uri,
        fileName: String,
        mimeType: String,
    ): ExtractionDestination? {
        return try {
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
            val docUri = DocumentsContract.createDocument(
                context.contentResolver,
                parentDocUri,
                mimeType,
                fileName,
            ) ?: return null
            val out = context.contentResolver.openOutputStream(docUri) ?: run {
                DocumentsContract.deleteDocument(context.contentResolver, docUri)
                return null
            }
            object : ExtractionDestination {
                override val uri: Uri = docUri
                override val displayName: String = fileName
                override val outputStream: OutputStream = out
                override fun finalizePending() {}
                override fun abortAndDelete() {
                    try { DocumentsContract.deleteDocument(context.contentResolver, docUri) } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun createAppDirDestination(fileName: String): ExtractionDestination? {
        return try {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "ApkExtractor")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, fileName)
            val out = FileOutputStream(file)
            object : ExtractionDestination {
                override val uri: Uri = Uri.fromFile(file)
                override val displayName: String = fileName
                override val outputStream: OutputStream = out
                override fun finalizePending() {}
                override fun abortAndDelete() {
                    try { file.delete() } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun sanitize(raw: String): String =
        raw.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").trim('_', '.')

    private fun inferPackageName(fileName: String): String? {
        val stem = fileName.removeSuffix(".apks").removeSuffix(".apk")
        val regex = Regex("""([a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+){2,})""")
        return regex.find(stem)?.value
    }

    private interface ExtractionDestination {
        val uri: Uri
        val displayName: String
        val outputStream: OutputStream
        fun finalizePending()
        fun abortAndDelete()
    }
}
