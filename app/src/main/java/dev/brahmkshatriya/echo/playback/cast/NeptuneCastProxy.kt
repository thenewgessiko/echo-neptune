package dev.brahmkshatriya.echo.playback.cast

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import dev.brahmkshatriya.echo.common.models.Streamable
import dev.brahmkshatriya.echo.di.App
import dev.brahmkshatriya.echo.playback.MediaItemUtils.extensionId
import dev.brahmkshatriya.echo.playback.MediaItemUtils.sourceIndex
import dev.brahmkshatriya.echo.playback.PlayerService.Companion.select
import dev.brahmkshatriya.echo.playback.source.StreamableDataSource
import dev.brahmkshatriya.echo.playback.source.StreamableDataSource.Companion.uri
import dev.brahmkshatriya.echo.playback.source.StreamableLoader
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.InputStream
import java.io.PushbackInputStream
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * A short-lived, receiver-scoped HTTP endpoint for legitimate progressive
 * media already handled by Echo's extension stack. Never exposes raw provider
 * credentials or arbitrary URLs; every URL is an unguessable, in-memory token.
 * DRM, HLS/DASH, live and multi-source merged media are deliberately excluded.
 */
@OptIn(UnstableApi::class)
internal class NeptuneCastProxy private constructor(
    private val app: App,
    private val loader: StreamableLoader,
    private val receiver: InetAddress,
    private val local: InetAddress,
) : NanoHTTPD(local.hostAddress, 0) {

    private class Entry(val item: MediaItem) {
        @Volatile var source: Streamable.Source? = null
        @Volatile var length: Long? = null
        @Volatile var mime: String? = null
    }

    private val entries = ConcurrentHashMap<String, Entry>()
    @Volatile private var preparedToken: String? = null

    /** Resolve the first track before moving audio off the phone. */
    fun preflight(item: MediaItem) {
        val token = UUID.randomUUID().toString()
        val entry = Entry(item)
        resolve(entry)
        entries[token] = entry
        preparedToken = token
    }

    fun register(item: MediaItem): String {
        check(entries.size < 4096) { "Cast queue limit" }
        val prepared = preparedToken?.takeIf { entries[it]?.item == item }
        val token = prepared ?: UUID.randomUUID().toString()
        if (prepared != null) preparedToken = null
        else entries[token] = Entry(item)
        val address = local.hostAddress ?: error("No LAN address")
        val host = if (address.contains(':')) "[${address.substringBefore('%')}]" else address
        return "http://$host:$listeningPort/media/$token"
    }

    private fun entry(url: String): Entry? = entries[url.substringAfterLast('/')]

    fun original(url: String): MediaItem? = entry(url)?.item
    fun contentType(url: String): String? = entry(url)?.mime

    private fun resolve(entry: Entry): Streamable.Source = synchronized(entry) {
        entry.source ?: run {
            val (item, result) = runBlocking {
                withTimeout(25_000) { loader.load(entry.item) }
            }
            val server = result.getOrThrow()
            val list = server.sources
            require(list.isNotEmpty() && (!server.merged || list.size == 1)) { "Unsupported Cast source" }
            val selected = list.getOrNull(item.sourceIndex)
                ?: list.select(app, item.extensionId) { it.quality }
            require(!selected.isLive && !selected.isVideo) { "Unsupported Cast media" }
            if (selected is Streamable.Source.Http) {
                require(selected.decryption == null && selected.type == Streamable.SourceType.Progressive) {
                    "Cast requires an unencrypted progressive source"
                }
            }
            entry.source = selected
            entry.mime = mimeHint(selected)
            selected
        }
    }

    private fun mimeHint(source: Streamable.Source): String {
        val hint = (source.title.orEmpty() + " " + source.id.substringBefore('?')).lowercase()
        return when {
            "flac" in hint -> "audio/flac"
            "opus" in hint || ".ogg" in hint -> "audio/ogg"
            ".m4a" in hint || ".mp4" in hint -> "audio/mp4"
            ".aac" in hint -> "audio/aac"
            ".wav" in hint -> "audio/wav"
            else -> "audio/mpeg"
        }
    }

    private fun open(source: Streamable.Source, position: Long, length: Long): Pair<DataSource, Long> {
        val dataSource = StreamableDataSource.Factory(app.context).createDataSource()
        val spec = DataSpec.Builder()
            .setUri(source.uri)
            .setPosition(position)
            .setLength(length)
            .setCustomData(Result.success(source))
            .build()
        return try {
            dataSource to dataSource.open(spec)
        } catch (e: Exception) {
            runCatching { dataSource.close() }
            throw e
        }
    }

    private fun length(entry: Entry, source: Streamable.Source): Long = synchronized(entry) {
        entry.length ?: run {
            val (data, size) = open(source, 0L, C.LENGTH_UNSET.toLong())
            try { entry.length = size; size } finally { data.close() }
        }
    }

    private class SourceInput(private val data: DataSource) : InputStream() {
        private val single = ByteArray(1)
        override fun read(): Int {
            val count = read(single, 0, 1)
            return if (count < 0) -1 else single[0].toInt() and 0xff
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int = data.read(b, off, len)
        override fun close() { data.close() }
    }

    private fun sniff(input: PushbackInputStream, fallback: String): String {
        val header = ByteArray(12)
        var count = 0
        while (count < header.size) {
            val n = input.read(header, count, header.size - count)
            if (n <= 0) break
            count += n
        }
        if (count > 0) input.unread(header, 0, count)
        val first = String(header, 0, count, Charsets.ISO_8859_1)
        return when {
            first.startsWith("fLaC") -> "audio/flac"
            first.startsWith("OggS") -> "audio/ogg"
            first.startsWith("RIFF") && first.endsWith("WAVE") -> "audio/wav"
            count >= 8 && first.substring(4, 8) == "ftyp" -> "audio/mp4"
            first.startsWith("ID3") -> "audio/mpeg"
            else -> fallback
        }
    }

    private fun headers(response: Response): Response = response.apply {
        addHeader("Access-Control-Allow-Origin", "*")
        addHeader("Access-Control-Allow-Methods", "GET, HEAD, OPTIONS")
        addHeader("Access-Control-Allow-Headers", "Range")
        addHeader("Access-Control-Expose-Headers", "Content-Length, Content-Range, Accept-Ranges")
        addHeader("Cache-Control", "no-store")
        addHeader("Accept-Ranges", "bytes")
    }

    private fun reply(status: Response.Status, value: String = "") =
        headers(newFixedLengthResponse(status, MIME_PLAINTEXT, value))

    override fun serve(session: IHTTPSession): Response {
        // Only the paired receiver, never other hosts on the Wi-Fi network.
        val peer = session.remoteIpAddress.substringBefore('%')
        val allowed = receiver.hostAddress?.substringBefore('%')
        if (peer != allowed) return reply(Response.Status.FORBIDDEN)
        val path = session.uri
        if (!path.startsWith("/media/")) return reply(Response.Status.NOT_FOUND)
        val data = entries[path.removePrefix("/media/")] ?: return reply(Response.Status.NOT_FOUND)
        if (session.method == Method.OPTIONS) return reply(Response.Status.OK)
        if (session.method != Method.GET && session.method != Method.HEAD)
            return reply(Response.Status.METHOD_NOT_ALLOWED)
        var opened: DataSource? = null
        try {
            val source = resolve(data)
            val total = length(data, source)
            val range = session.headers["range"]
            var start = 0L
            var end = if (total >= 0L) total - 1 else -1
            if (range != null) {
                val match = Regex("bytes=(\\d*)-(\\d*)").matchEntire(range.trim())
                if (match == null || total <= 0L) return invalidRange(total)
                val a = match.groupValues[1].toLongOrNull()
                val b = match.groupValues[2].toLongOrNull()
                if (a == null) {
                    if (b == null || b <= 0) return invalidRange(total)
                    start = (total - b).coerceAtLeast(0)
                } else {
                    start = a
                    if (b != null) end = b.coerceAtMost(total - 1)
                }
                if (start >= total || end < start) return invalidRange(total)
            }
            val requested = if (end >= start) end - start + 1 else C.LENGTH_UNSET.toLong()
            val status = if (range == null) Response.Status.OK else Response.Status.PARTIAL_CONTENT
            val mime = data.mime ?: "audio/mpeg"
            if (session.method == Method.HEAD) {
                val response = if (requested >= 0) newFixedLengthResponse(status, mime,
                    java.io.ByteArrayInputStream(byteArrayOf()), requested)
                else newChunkedResponse(status, mime, java.io.ByteArrayInputStream(byteArrayOf()))
                if (range != null) response.addHeader("Content-Range", "bytes $start-$end/$total")
                return headers(response)
            }
            val (ds, actual) = open(source, start, requested)
            opened = ds
            val stream = PushbackInputStream(SourceInput(ds), 12)
            val contentType = if (start == 0L) sniff(stream, mime).also { data.mime = it } else mime
            val size = if (requested >= 0) requested else actual
            val response = if (size >= 0) newFixedLengthResponse(status, contentType, stream, size)
                else newChunkedResponse(status, contentType, stream)
            if (range != null) response.addHeader("Content-Range", "bytes $start-$end/$total")
            opened = null // Response owns and closes the stream.
            return headers(response)
        } catch (_: Exception) {
            // Never disclose a signed URL, authentication header, or extension error to the receiver.
            return reply(Response.Status.INTERNAL_ERROR)
        } finally {
            opened?.let { runCatching { it.close() } }
        }
    }

    private fun invalidRange(total: Long) =
        reply(Response.Status.RANGE_NOT_SATISFIABLE).apply {
            if (total >= 0) addHeader("Content-Range", "bytes */$total")
        }

    override fun stop() {
        super.stop()
        entries.clear()
        preparedToken = null
    }

    companion object {
        fun start(app: App, loader: StreamableLoader, receiver: InetAddress): NeptuneCastProxy {
            // Derive the interface used to reach this receiver (Wi-Fi/VPN aware);
            // never bind the endpoint to all interfaces.
            val address = DatagramSocket().use { socket ->
                socket.connect(receiver, 9)
                socket.localAddress
            }
            require(!address.isAnyLocalAddress && !address.isLoopbackAddress) { "No Cast LAN route" }
            return NeptuneCastProxy(app, loader, receiver, address).apply {
                start(SOCKET_READ_TIMEOUT, false)
            }
        }
    }
}
