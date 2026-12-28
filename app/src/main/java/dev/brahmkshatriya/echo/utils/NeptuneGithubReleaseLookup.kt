package dev.brahmkshatriya.echo.utils

import android.content.Context
import android.os.SystemClock
import dev.brahmkshatriya.echo.common.helpers.ContinuationCallback.Companion.await
import dev.brahmkshatriya.echo.utils.Serializer.toData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Locale

/** Shared anonymous GitHub release lookup for app and extensions.
 * Only successful metadata is cached; a failed check never means up-to-date.
 */
object NeptuneGithubReleaseLookup {
    private const val CACHE_TTL = 120_000L
    private const val MAX_CACHE = 64
    private const val PREFS = "neptune_github_update_limit"
    private const val BLOCKED_UNTIL = "blocked_until"
    private const val FALLBACK_DELAY = "fallback_delay"
    private val mutex = Mutex()
    private data class Cached(val result: AppUpdater.GithubReleaseResponse?, val time: Long)
    private val cache = LinkedHashMap<String, Cached>(16, .75f, true)
    private var blockedUntil = 0L
    private var fallbackDelay = 60_000L

    class RateLimited(val retryAtMillis: Long) : IOException("GitHub update checks temporarily rate limited") {
        fun remainingMinutes(): Long =
            ((retryAtMillis - System.currentTimeMillis()).coerceAtLeast(0L) + 59_999L) / 60_000L
    }

    fun rateLimitIn(error: Throwable): RateLimited? =
        generateSequence(error) { cause -> cause.cause?.takeUnless { it === cause } }
            .take(16).filterIsInstance<RateLimited>().firstOrNull()

    private fun prefs(context: Context?) = context?.applicationContext
        ?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun persistLimit(context: Context?, deadline: Long) {
        blockedUntil = maxOf(blockedUntil, deadline)
        prefs(context)?.edit()?.putLong(BLOCKED_UNTIL, blockedUntil)
            ?.putLong(FALLBACK_DELAY, fallbackDelay)?.apply()
    }

    // GitHub specifies retry-after (seconds) or x-ratelimit-reset (UTC epoch
    // seconds). If neither is usable, back off for at least one minute.
    private fun deadline(response: Response, now: Long, fallback: Long): Long {
        val retry = response.header("Retry-After")?.toLongOrNull()
            ?.takeIf { it > 0L && it <= (Long.MAX_VALUE - now - 1_000L) / 1_000L }
            ?.let { now + it * 1_000L + 1_000L }
        val reset = if (response.header("X-RateLimit-Remaining") == "0")
            response.header("X-RateLimit-Reset")?.toLongOrNull()
                ?.takeIf { it > 0L && it <= (Long.MAX_VALUE - 1_000L) / 1_000L }
                ?.let { it * 1_000L + 1_000L }?.takeIf { it > now }
        else null
        return maxOf(retry ?: 0L, reset ?: 0L).takeIf { it > now } ?: (now + fallback)
    }

    suspend fun latest(
        repo: String, client: OkHttpClient, context: Context? = null,
        forceNetwork: Boolean = false
    ): AppUpdater.GithubReleaseResponse? = withContext(Dispatchers.IO) {
        require(Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$").matches(repo))
        val key = repo.lowercase(Locale.ROOT)
        mutex.withLock {
            val now = System.currentTimeMillis()
            prefs(context)?.let {
                blockedUntil = maxOf(blockedUntil, it.getLong(BLOCKED_UNTIL, 0L))
                fallbackDelay = maxOf(fallbackDelay, it.getLong(FALLBACK_DELAY, 60_000L).coerceIn(60_000L, 3_600_000L))
            }
            if (blockedUntil > now) throw RateLimited(blockedUntil)
            val monotonicNow = SystemClock.elapsedRealtime()
            // Only background checks may reuse cached release metadata.
            // A deliberate manual check always consults GitHub, unless the
            // shared rate-limit gate above explicitly prevents it.
            if (!forceNetwork) {
                cache[key]?.takeIf { monotonicNow - it.time in 0 until CACHE_TTL }
                    ?.let { return@withLock it.result }
            }

            val request = Request.Builder()
                .url("https://api.github.com/repos/$repo/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .apply { if (forceNetwork) cacheControl(CacheControl.FORCE_NETWORK) }
                .build()
            val release = client.newCall(request).await().use { response ->
                val received = System.currentTimeMillis()
                val remaining = response.header("X-RateLimit-Remaining")
                if (!response.isSuccessful) {
                    // A plain 403 may also indicate a private/forbidden repo;
                    // avoid hiding that error or exposing response bodies.
                    val limited = response.code == 429 || (response.code == 403 &&
                        (remaining == "0" || response.header("Retry-After") != null ||
                            response.body.string().contains("rate limit", ignoreCase = true)))
                    if (limited) {
                        val until = deadline(response, received, fallbackDelay)
                        fallbackDelay = (fallbackDelay * 2L).coerceAtMost(3_600_000L)
                        persistLimit(context, until)
                        throw RateLimited(blockedUntil)
                    }
                    if (response.code == 404) return@use null
                    throw IOException("GitHub release check failed: HTTP ${response.code}")
                }

                fallbackDelay = 60_000L
                prefs(context)?.edit()?.remove(FALLBACK_DELAY)?.apply()
                // The last permitted request may succeed with remaining=0.
                // Keep its result, but do not use up further requests.
                if (remaining == "0") persistLimit(context, deadline(response, received, fallbackDelay))
                response.body.string().toData<AppUpdater.GithubReleaseResponse>().getOrThrow()
            }
            cache[key] = Cached(release, SystemClock.elapsedRealtime())
            while (cache.size > MAX_CACHE) cache.remove(cache.keys.first())
            release
        }
    }
}
