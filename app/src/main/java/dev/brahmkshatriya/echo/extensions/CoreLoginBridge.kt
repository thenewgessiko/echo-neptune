package dev.brahmkshatriya.echo.extensions

import android.net.Uri
import androidx.room.withTransaction
import dev.brahmkshatriya.echo.common.Extension
import dev.brahmkshatriya.echo.common.clients.LoginClient
import dev.brahmkshatriya.echo.common.models.ExtensionType
import dev.brahmkshatriya.echo.common.models.Metadata
import dev.brahmkshatriya.echo.common.models.User
import dev.brahmkshatriya.echo.common.models.ImageHolder
import dev.brahmkshatriya.echo.common.models.ImageHolder.Companion.toImageHolder
import dev.brahmkshatriya.echo.extensions.db.models.CurrentUser
import dev.brahmkshatriya.echo.extensions.db.models.UserEntity
import dev.brahmkshatriya.echo.extensions.db.models.UserEntity.Companion.toEntity
import dev.brahmkshatriya.echo.extensions.db.models.UserEntity.Companion.toCurrentUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.WeakHashMap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Optional API 1. Never reflect on other extensions or expose composite
 * account extras. A lease protects a provider dialog until commit/cancel. */
internal object CoreLoginBridge {
    const val ID = "neptune_core"
    private const val PROFILE = "neptune_core_profile"
    private val lock = Mutex()
    private data class Restored(val entity: UserEntity?)
    private val restored = WeakHashMap<LoginClient, Restored>()
    val revision = MutableStateFlow(0)
    data class Status(
        val providers: Map<String, String>,
        val connected: Set<String>,
        val avatars: Map<String, ImageHolder> = emptyMap()
    )
    class Session internal constructor(
        internal val outer: LoginClient,
        internal val metadata: Metadata,
        val provider: String,
        val client: LoginClient
    )
    private var active: Session? = null

    fun matches(type: ExtensionType, id: String?) = type == ExtensionType.MUSIC && id == ID

    private fun LoginClient.call(name: String): Any? = javaClass.getMethod(name).invoke(this)
    private fun LoginClient.call(name: String, provider: String): Any? =
        javaClass.getMethod(name, String::class.java).invoke(this, provider)
    private fun LoginClient.api() = runCatching { call("coreLoginApiVersion") == 1 }.getOrDefault(false)

    private suspend fun restoreLocked(loader: ExtensionLoader, metadata: Metadata, outer: LoginClient) {
        if (active?.outer === outer) return
        val dao = loader.db.userDao()
        val selected = dao.getCurrentUser(metadata.type, metadata.id)
        val entity = selected?.userId?.let { dao.getUser(metadata.type, metadata.id, it) }
        if (restored[outer]?.entity == entity && restored.containsKey(outer)) return
        outer.setLoginUser(entity?.user?.getOrThrow())
        restored[outer] = Restored(entity)
    }

    suspend fun restore(loader: ExtensionLoader, metadata: Metadata, outer: LoginClient) =
        lock.withLock { restoreLocked(loader, metadata, outer) }

    private fun statusLocked(client: LoginClient): Status {
        val raw = client.call("coreLoginProviders") as? Map<*, *> ?: error("Invalid provider list")
        val providers = raw.entries.mapNotNull { (k, v) ->
            if (k is String && v is String) k to v else null
        }.toMap()
        val connected = (client.call("coreLoginConnectedProviders") as? Set<*>)
            ?.filterIsInstance<String>()?.toSet() ?: error("Invalid provider status")
        client.javaClass.getMethod("coreLoginSetHostManaged", Boolean::class.javaPrimitiveType!!)
            .invoke(client, true)
        // Core API 1 stores its provider User records inside the existing local
        // account. Project only the public cover URL, never the session extras,
        // headers, signed query parameters, or other private account fields.
        val profile = restored[client]?.entity?.user?.getOrNull()
        val avatars = connected.mapNotNull { id ->
            val photo = avatarFromStoredProfile(profile, id) ?: return@mapNotNull null
            id to photo
        }.toMap()
        return Status(providers, connected, avatars)
    }

    private fun avatarFromStoredProfile(profile: User?, provider: String): ImageHolder? =
        runCatching {
            val encoded = profile?.extras?.get(provider) ?: return@runCatching null
            val cover = Json.parseToJsonElement(encoded).jsonObject["cover"]?.jsonObject
                ?: return@runCatching null
            val url = cover["request"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                ?: return@runCatching null
            val uri = Uri.parse(url)
            val host = uri.host?.lowercase() ?: return@runCatching null
            if (uri.scheme != "https" || uri.userInfo != null || uri.port !in listOf(-1, 443))
                return@runCatching null
            val domains = when (provider) {
                "spotify" -> listOf("scdn.co", "spotifycdn.com")
                "deezer" -> listOf("dzcdn.net")
                "Youtube_music" -> listOf("googleusercontent.com", "ggpht.com")
                "soundcloud" -> listOf("sndcdn.com")
                else -> emptyList()
            }
            if (domains.none { host == it || host.endsWith(".$it") }) return@runCatching null
            uri.buildUpon().clearQuery().fragment(null).build().toString().toImageHolder(crop = true)
        }.getOrNull()


    suspend fun status(loader: ExtensionLoader, extension: Extension<*>): Status? =
        withContext(Dispatchers.IO) {
            if (!matches(extension.type, extension.id)) return@withContext null
            val client = extension.instance.value().getOrNull() as? LoginClient ?: return@withContext null
            if (!client.api()) return@withContext null
            lock.withLock {
                restoreLocked(loader, extension.metadata, client)
                runCatching { statusLocked(client) }.getOrElse {
                    runCatching {
                        client.javaClass.getMethod("coreLoginSetHostManaged", Boolean::class.javaPrimitiveType!!)
                            .invoke(client, false)
                    }
                    null
                }
            }
        }

    suspend fun begin(loader: ExtensionLoader, extension: Extension<*>, provider: String): Session? {
        var lease: Session? = null
        try {
            return withContext(Dispatchers.IO) {
            if (!matches(extension.type, extension.id)) return@withContext null
            val outer = extension.instance.value().getOrNull() as? LoginClient ?: return@withContext null
            if (!outer.api()) return@withContext null
            lock.withLock {
                if (active != null) return@withLock null
                restoreLocked(loader, extension.metadata, outer)
                val status = statusLocked(outer)
                if (provider !in status.providers || provider in status.connected) return@withLock null
                val bound = outer.call("coreLoginClient", provider) as? LoginClient ?: return@withLock null
                Session(outer, extension.metadata, provider, bound).also { active = it; lease = it }
            }
        }
        } catch (cancelled: CancellationException) {
            lease?.let { runCatching { cancel(it) } }
            throw cancelled
        }
    }

    private suspend fun persist(loader: ExtensionLoader, metadata: Metadata, outer: LoginClient, user: User?) {
        require(user == null || user.id == PROFILE)
        val dao = loader.db.userDao()
        val entity = user?.toEntity(metadata.type, metadata.id)
        loader.db.withTransaction {
            if (entity == null) {
                val previous = dao.getUser(metadata.type, metadata.id, PROFILE)
                dao.setCurrentUser(CurrentUser(metadata.type, metadata.id, null))
                if (previous != null) dao.deleteUser(previous)
            } else {
                dao.insertUsers(listOf(entity))
                dao.setCurrentUser(entity.toCurrentUser())
            }
            // Keep the transaction and runtime application ordered.
            outer.setLoginUser(user)
        }
        restored[outer] = Restored(entity)
        revision.value += 1
    }

    suspend fun commit(loader: ExtensionLoader, session: Session, users: List<User>) =
        withContext(NonCancellable + Dispatchers.IO) {
            lock.withLock {
                check(active === session)
                val user = users.firstOrNull() ?: error("No account returned")
                try {
                    persist(loader, session.metadata, session.outer, user)
                } catch (failure: Exception) {
                    runCatching { session.outer.call("coreLoginCancel", session.provider) }
                    restored.remove(session.outer)
                    active = null
                    restoreLocked(loader, session.metadata, session.outer)
                    throw failure
                } finally {
                    if (active === session) active = null
                }
            }
        }

    suspend fun cancel(session: Session) = withContext(NonCancellable + Dispatchers.IO) {
        lock.withLock {
            if (active !== session) return@withLock
            try { session.outer.call("coreLoginCancel", session.provider) }
            finally { active = null; revision.value += 1 }
        }
    }

    suspend fun disconnect(loader: ExtensionLoader, extension: Extension<*>, provider: String): Boolean =
        withContext(NonCancellable + Dispatchers.IO) {
            if (!matches(extension.type, extension.id)) return@withContext false
            val outer = extension.instance.value().getOrNull() as? LoginClient ?: return@withContext false
            if (!outer.api()) return@withContext false
            lock.withLock {
                if (active != null) return@withLock false
                restoreLocked(loader, extension.metadata, outer)
                if (provider !in statusLocked(outer).connected) return@withLock false
                try {
                    persist(loader, extension.metadata, outer,
                        outer.call("coreLoginWithoutProvider", provider) as? User)
                } catch (failure: Exception) {
                    restored.remove(outer)
                    restoreLocked(loader, extension.metadata, outer)
                    throw failure
                }
                true
            }
        }
}
