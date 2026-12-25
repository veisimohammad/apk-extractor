package com.example.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class PackageRepository(private val context: Context) {

    private val cachePrefs by lazy {
        context.getSharedPreferences("installed_apps_cache", Context.MODE_PRIVATE)
    }
    private val cacheKey = "apps_json"

    /** Returns the last successfully scanned app list, if one is available. */
    suspend fun loadCachedApps(): List<AppInfoModel> = withContext(Dispatchers.IO) {
        try {
            val raw = cachePrefs.getString(cacheKey, null) ?: return@withContext emptyList()
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val permissionsJson = item.optJSONArray("permissions") ?: JSONArray()
                    val permissions = buildList {
                        for (j in 0 until permissionsJson.length()) {
                            permissionsJson.optString(j).takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                    val splitsJson = item.optJSONArray("splits") ?: JSONArray()
                    val splits = buildList {
                        for (j in 0 until splitsJson.length()) {
                            splitsJson.optString(j).takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                    val packageName = item.optString("packageName").takeIf { it.isNotBlank() } ?: continue
                    val sourceDir = item.optString("sourceDir")
                    if (sourceDir.isBlank()) continue
                    add(
                        AppInfoModel(
                            label = item.optString("label", packageName),
                            packageName = packageName,
                            versionName = item.optString("versionName", "—"),
                            versionCode = item.optLong("versionCode"),
                            isSystemApp = item.optBoolean("isSystemApp"),
                            minSdk = item.optInt("minSdk"),
                            targetSdk = item.optInt("targetSdk"),
                            firstInstallTime = item.optLong("firstInstallTime"),
                            lastUpdateTime = item.optLong("lastUpdateTime"),
                            sourceDir = sourceDir,
                            splitSourceDirs = splits,
                            totalSizeBytes = item.optLong("totalSizeBytes"),
                            requestedPermissions = permissions,
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Persist only a completed package scan so an interrupted scan cannot replace a good cache. */
    suspend fun saveCachedApps(apps: List<AppInfoModel>) = withContext(Dispatchers.IO) {
        try {
            val array = JSONArray()
            apps.forEach { app ->
                val permissions = JSONArray().apply { app.requestedPermissions.forEach(::put) }
                val splits = JSONArray().apply { app.splitSourceDirs.forEach(::put) }
                array.put(
                    JSONObject().apply {
                        put("label", app.label)
                        put("packageName", app.packageName)
                        put("versionName", app.versionName)
                        put("versionCode", app.versionCode)
                        put("isSystemApp", app.isSystemApp)
                        put("minSdk", app.minSdk)
                        put("targetSdk", app.targetSdk)
                        put("firstInstallTime", app.firstInstallTime)
                        put("lastUpdateTime", app.lastUpdateTime)
                        put("sourceDir", app.sourceDir)
                        put("splits", splits)
                        put("totalSizeBytes", app.totalSizeBytes)
                        put("permissions", permissions)
                    }
                )
            }
            cachePrefs.edit().putString(cacheKey, array.toString()).apply()
        } catch (_: Exception) {
            // Cache failures must never block the installed-app list.
        }
    }


    suspend fun loadAllApps(): List<AppInfoModel> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val packages: List<PackageInfo> = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
            }
        } catch (_: Exception) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getInstalledPackages(0)
                }
            } catch (_: Exception) {
                emptyList()
            }
        }

        packages.mapNotNull { pkgInfo ->
            val appInfo = pkgInfo.applicationInfo ?: return@mapNotNull null
            val sourceDir = appInfo.sourceDir ?: return@mapNotNull null
            val splitDirs = appInfo.splitSourceDirs?.filterNotNull().orEmpty()
            val baseSize = safeFileLength(sourceDir)
            val splitsSize = splitDirs.sumOf { safeFileLength(it) }
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val label = try {
                pm.getApplicationLabel(appInfo).toString().ifBlank { pkgInfo.packageName }
            } catch (_: Exception) {
                pkgInfo.packageName
            }
            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
            val permissions = pkgInfo.requestedPermissions
                ?.filterNotNull()
                ?.distinct()
                ?.sorted()
                .orEmpty()

            AppInfoModel(
                label = label,
                packageName = pkgInfo.packageName,
                versionName = pkgInfo.versionName ?: "—",
                versionCode = versionCode,
                isSystemApp = isSystem,
                minSdk = appInfo.minSdkVersion,
                targetSdk = appInfo.targetSdkVersion,
                firstInstallTime = pkgInfo.firstInstallTime,
                lastUpdateTime = pkgInfo.lastUpdateTime,
                sourceDir = sourceDir,
                splitSourceDirs = splitDirs,
                totalSizeBytes = baseSize + splitsSize,
                requestedPermissions = permissions,
            )
        }
    }

    fun launchApp(packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    fun openAppInfo(packageName: String): Boolean {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun uninstallApp(packageName: String): Boolean {
        val intent = Intent(Intent.ACTION_DELETE).apply {
            data = Uri.fromParts("package", packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun openPlayStore(packageName: String): Boolean {
        val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(marketIntent)
            true
        } catch (_: ActivityNotFoundException) {
            val webIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=$packageName")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(webIntent)
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun safeFileLength(path: String): Long = try {
        val file = File(path)
        if (file.exists()) file.length() else 0L
    } catch (_: SecurityException) {
        0L
    }
}
