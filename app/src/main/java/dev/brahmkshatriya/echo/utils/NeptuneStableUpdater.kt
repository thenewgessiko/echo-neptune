package dev.brahmkshatriya.echo.utils

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.pm.PackageInfoCompat
import dev.brahmkshatriya.echo.BuildConfig
import dev.brahmkshatriya.echo.common.helpers.ContinuationCallback.Companion.await
import dev.brahmkshatriya.echo.utils.Serializer.toData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Only published signed Stable app APKs, never Actions artifacts or extensions. */
object NeptuneStableUpdater {
    private const val PACKAGE = "io.github.thenewgessiko.echoneptune"
    private val client = OkHttpClient.Builder().followSslRedirects(false).build()
    private val stablePattern = Regex("""^v?(\d+)\.(\d+)\.(\d+)(?:-stable)?$""", RegexOption.IGNORE_CASE)
    private val installedPattern = Regex("""^v?(\d+)\.(\d+)\.(\d+)(?:-stable|-dev\.\d+)?$""", RegexOption.IGNORE_CASE)

    data class Release(
        val tag: String, val body: String, val pageUrl: String,
        val assetUrl: String, val size: Long?, val digest: String?
    )

    fun supported(context: Context) = context.packageName == PACKAGE &&
        BuildConfig.BUILD_TYPE in setOf("stable", "debug")

    private fun parts(version: String, pattern: Regex): List<Int>? {
        val match = pattern.matchEntire(version.trim()) ?: return null
        return match.groupValues.drop(1).map { it.toIntOrNull() ?: return null }
    }

    fun isNewer(latest: String, installed: String): Boolean {
        val a = parts(latest, stablePattern) ?: return false
        val b = parts(installed, installedPattern) ?: return false
        for (i in a.indices) if (a[i] != b[i]) return a[i] > b[i]
        // A published Stable of the same version supersedes its Dev builds.
        return installed.contains("-dev.", ignoreCase = true)
    }

    suspend fun fetchLatest(repo: String, http: OkHttpClient = client): Release? = withContext(Dispatchers.IO) {
        require(repo.equals("thenewgessiko/echo-neptune", true))
        val request = Request.Builder().url("https://api.github.com/repos/$repo/releases/latest")
            .header("Accept", "application/vnd.github+json").build()
        val release = http.newCall(request).await().use { response ->
            if (response.code == 404) return@withContext null
            check(response.isSuccessful) { "Stable release check failed: HTTP ${response.code}" }
            response.body.string().toData<AppUpdater.GithubReleaseResponse>().getOrThrow()
        }
        check(!release.draft && !release.prerelease && parts(release.tagName, stablePattern) != null) {
            "Latest release is not a valid Stable release"
        }
        val exact = "Echo-Neptune-${release.tagName}-universal.apk"
        val excluded = Regex("(?:^|[-_. ])(?:unsigned|debug|dev|nightly|preview)(?:[-_. ]|$)", RegexOption.IGNORE_CASE)
        val candidates = release.assets.filter {
            it.name.endsWith(".apk", true) && !excluded.containsMatchIn(it.name)
        }
        val asset = candidates.firstOrNull { it.name.equals(exact, true) }
            ?: candidates.filter { it.name.contains("universal", true) }.singleOrNull()
            ?: candidates.singleOrNull()
            ?: error("No unambiguous signed Stable APK asset")
        val uri = Uri.parse(asset.browserDownloadUrl)
        check(uri.scheme == "https" && uri.host.equals("github.com", true) &&
            uri.path?.startsWith("/$repo/releases/download/", ignoreCase = true) == true &&
            uri.lastPathSegment == asset.name) { "Unexpected Stable asset URL" }
        Release(release.tagName, release.body.orEmpty(),
            "https://github.com/$repo/releases/tag/${release.tagName}", asset.browserDownloadUrl,
            asset.size, asset.digest)
    }

    // Keep downloaded app APKs separate from temporary .eapk files.
    private fun target(context: Context, release: Release): File {
        require(parts(release.tag, stablePattern) != null)
        return context.cacheDir.resolve("neptune-app-updates").apply { mkdirs() }
            .resolve("Echo-Neptune-${release.tag}-universal.apk")
    }

    suspend fun cached(context: Context, release: Release): File? = withContext(Dispatchers.IO) {
        val file = target(context, release)
        if (!file.isFile) return@withContext null
        if (runCatching { validate(context, release, file) }.isSuccess) file
        else { file.delete(); null }
    }

    suspend fun download(context: Context, release: Release): File = withContext(Dispatchers.IO) {
        check(supported(context))
        check(isNewer(release.tag, BuildConfig.VERSION_NAME))
        val file = target(context, release)
        if (file.isFile && runCatching { validate(context, release, file) }.isSuccess)
            return@withContext file
        val folder = file.parentFile!!
        val partial = File.createTempFile("update-part-", ".apk", folder)
        try {
            val request = Request.Builder().url(release.assetUrl).build()
            client.newCall(request).await().use { response ->
                check(response.isSuccessful) { "APK download failed: HTTP ${response.code}" }
                response.body.byteStream().use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (release.size != null && release.size > 0) check(total <= release.size)
                            output.write(buffer, 0, count)
                        }
                    }
                }
            }
            validate(context, release, partial)
            check(!file.exists() || file.delete())
            check(partial.renameTo(file)) { "Could not finalize APK" }
            folder.listFiles()?.filter { it != file && it.extension == "apk" }?.forEach { it.delete() }
            file
        } finally {
            partial.delete()
        }
    }

    // Check identity, versionCode and signer before offering Android's installer.
    // Android additionally verifies the package signature during installation.
    @Suppress("DEPRECATION")
    private fun validate(context: Context, release: Release, file: File) {
        check(file.length() > 0)
        if (release.size != null && release.size > 0) check(file.length() == release.size)
        val digest = release.digest?.takeIf { it.startsWith("sha256:", true) }?.substringAfter(':')
        if (digest != null) {
            val sha = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    sha.update(buffer, 0, count)
                }
            }
            check(sha.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }.equals(digest, true)) {
                "APK digest mismatch"
            }
        }
        val manager = context.packageManager
        val archive = manager.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNATURES)
            ?: error("Invalid APK")
        val installed = manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        check(archive.packageName == context.packageName && context.packageName == PACKAGE)
        check(parts(archive.versionName.orEmpty(), stablePattern) == parts(release.tag, stablePattern))
        check(PackageInfoCompat.getLongVersionCode(archive) > PackageInfoCompat.getLongVersionCode(installed))
        val signer = archive.signatures?.toSet().orEmpty()
        check(signer.isNotEmpty() && signer == installed.signatures?.toSet().orEmpty()) {
            "APK signing key mismatch"
        }
    }
}
