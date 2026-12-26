package dev.brahmkshatriya.echo.extensions

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.brahmkshatriya.echo.R
import dev.brahmkshatriya.echo.common.models.ExtensionType
import dev.brahmkshatriya.echo.common.models.ImportType
import dev.brahmkshatriya.echo.common.models.Message
import dev.brahmkshatriya.echo.extensions.repo.FileRepository.Companion.getExtensionsFileDir
import dev.brahmkshatriya.echo.utils.ShaUtils.getSha256
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * One-time first-run setup of Neptune's own music extensions.
 * The app ships only the repository/asset allowlist, not the extension binaries.
 */
class NeptuneDefaultExtensionsWorker(
    context: Context,
    params: WorkerParameters,
    private val loader: ExtensionLoader,
) : CoroutineWorker(context, params) {

    private data class Source(val id: String, val repo: String, val asset: String) {
        val repositoryUrl get() = "https://github.com/$OWNER/$repo"
        val releaseUrl get() = "https://api.github.com/repos/$OWNER/$repo/releases/latest"
    }

    private data class ReleaseAsset(val url: String, val size: Long, val sha256: String)

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(50, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .build()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val markerDir = markerDir(applicationContext)
        if (!markerDir.isDirectory && !markerDir.mkdirs()) return@withContext Result.retry()
        val tempDir = File(applicationContext.cacheDir, "neptune-default-extensions")
        if (!tempDir.isDirectory && !tempDir.mkdirs()) return@withContext Result.retry()
        // Unique work guarantees no second bootstrap is using these temporary files.
        tempDir.listFiles()?.forEach { it.delete() }
        var downloaded = false
        for (source in sources) {
            coroutineContext.ensureActive()
            val marker = File(markerDir, source.id)
            if (marker.isFile) continue
            try {
                if (!isInstalled(source)) {
                    if (!downloaded) {
                        downloaded = true
                        message(R.string.neptune_defaults_downloading)
                    }
                    val asset = latest(source)
                    coroutineContext.ensureActive()
                    val temp = File.createTempFile("extension-", ".apk", tempDir)
                    try {
                        download(asset, temp)
                        coroutineContext.ensureActive()
                        val metadata = loader.parser.parseManifest(temp, ImportType.File)
                        require(metadata.id == source.id && metadata.type == ExtensionType.MUSIC) {
                            "Unexpected extension identity"
                        }
                        require(metadata.author.equals("TheNewGessiko", ignoreCase = true) &&
                            metadata.repoUrl?.trimEnd('/')?.equals(source.repositoryUrl, ignoreCase = true) == true) {
                            "Unexpected extension source"
                        }
                        // Recheck after the network request: never replace an extension
                        // installed manually while this download was in progress.
                        if (!isInstalled(source)) {
                            InstallationUtils.installFileIfMissing(
                                applicationContext, loader.fileIgnoreFlow, source.id, temp
                            )
                        }
                        check(isInstalled(source)) { "Extension was not installed" }
                    } finally {
                        temp.delete()
                    }
                }
                coroutineContext.ensureActive()
                // Persist each successful/previously present item independently.
                // Once marked, intentional user removals will not re-install it.
                check(marker.createNewFile() || marker.isFile) { "Cannot save setup progress" }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "First-run download deferred for ${source.id}", failure)
                // Continue with the other repos. Only unfinished sources are retried.
            }
        }
        if (!allCompleted(applicationContext)) {
            if (downloaded) message(R.string.neptune_defaults_retry)
            Result.retry()
        } else {
            if (downloaded) message(R.string.neptune_defaults_ready)
            Result.success()
        }
    }

    private suspend fun message(res: Int) {
        loader.app.messageFlow.emit(Message(applicationContext.getString(res)))
    }

    @Suppress("DEPRECATION")
    private fun isInstalled(source: Source): Boolean {
        if (loader.all.value.any { it.id == source.id && it.metadata.type == ExtensionType.MUSIC }) return true
        // Check private file storage directly, even before the loader has populated its flows.
        val existing = File(applicationContext.getExtensionsFileDir(), "${source.id}.apk")
        if (existing.isFile && runCatching {
                val meta = loader.parser.parseManifest(existing, ImportType.File)
                meta.id == source.id && meta.type == ExtensionType.MUSIC
            }.getOrDefault(false)) return true
        // An existing system-installed extension takes priority over a private copy.
        return try {
            val info = applicationContext.packageManager.getPackageInfo(
                "dev.brahmkshatriya.echo.extension.${source.id}", PackageManager.GET_META_DATA
            )
            info.applicationInfo?.metaData?.getString("id") == source.id
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    private fun latest(source: Source): ReleaseAsset {
        val request = Request.Builder()
            .url(source.releaseUrl)
            .header("Accept", "application/vnd.github+json")
            .build()
        return client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "GitHub release lookup: HTTP ${response.code}" }
            val release = JSONObject(response.body.string())
            require(!release.optBoolean("draft") && !release.optBoolean("prerelease")) {
                "Expected a stable GitHub release"
            }
            val assets = release.getJSONArray("assets")
            val matches = (0 until assets.length()).map { assets.getJSONObject(it) }
                .filter { it.optString("name") == source.asset }
            require(matches.size == 1) { "Expected official asset ${source.asset}" }
            val asset = matches.single()
            val rawUrl = asset.getString("browser_download_url")
            val url = requireNotNull(rawUrl.toHttpUrlOrNull())
            val segments = url.pathSegments
            require(url.isHttps && url.host == "github.com" && url.port == 443 &&
                url.username.isEmpty() && url.password.isEmpty() &&
                segments.size == 6 && segments[0] == OWNER && segments[1] == source.repo &&
                segments[2] == "releases" && segments[3] == "download" &&
                segments[4] == release.getString("tag_name") && segments[5] == source.asset &&
                url.query == null && url.fragment == null) { "Unexpected release asset URL" }
            val size = asset.getLong("size")
            require(size in 1L..MAX_ASSET_BYTES) { "Unexpected release asset size" }
            val digest = asset.getString("digest")
            require(digest.matches(Regex("sha256:[0-9a-fA-F]{64}"))) {
                "Missing or invalid GitHub asset digest"
            }
            ReleaseAsset(url.toString(), size, digest.substringAfter(':'))
        }
    }

    private suspend fun download(asset: ReleaseAsset, temp: File) {
        val request = Request.Builder().url(asset.url).build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "GitHub asset download: HTTP ${response.code}" }
            response.body.byteStream().use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var total = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val size = input.read(buffer)
                        if (size < 0) break
                        total += size
                        check(total <= asset.size) { "Asset larger than release metadata" }
                        output.write(buffer, 0, size)
                    }
                    check(total == asset.size) { "Incomplete release asset" }
                }
            }
        }
        require(getSha256(temp).equals(asset.sha256, ignoreCase = true)) { "Asset SHA-256 mismatch" }
    }

    companion object {
        private const val OWNER = "thenewgessiko"
        private const val TAG = "NeptuneDefaultExt"
        private const val WORK = "neptune_default_extensions_v1"
        private const val MAX_ASSET_BYTES = 64L * 1024 * 1024

        // Combine is downloaded last, after its possible providers.
        private val sources = listOf(
            Source("deezer", "echo-deezer-extension", "echo_deezer_extension.eapk"),
            Source("neptune", "neptune-echo-extension", "echo-neptune-extension.eapk"),
            Source("soundcloud", "echo-soundcloud-extension", "echo_soundcloud_extension.eapk"),
            Source("Youtube_music", "echo-ytmusic-extension", "echo_ytmusic_extension.eapk"),
            Source("spotify", "echo-spotify-extension", "echo_spotify_extension.eapk"),
            Source("echo_combine", "echo-combine-extension", "echo_combine_extension.eapk")
        )

        // This directory is not restored from Android cloud backups, and is
        // deleted when app data is cleared or the app is uninstalled.
        private fun markerDir(context: Context) =
            File(context.noBackupFilesDir, "neptune-default-extensions-v1")

        private fun allCompleted(context: Context) =
            sources.all { File(markerDir(context), it.id).isFile }

        fun enqueueIfNeeded(context: Context) {
            if (allCompleted(context)) return
            val request = OneTimeWorkRequestBuilder<NeptuneDefaultExtensionsWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, request)
        }
    }
}
