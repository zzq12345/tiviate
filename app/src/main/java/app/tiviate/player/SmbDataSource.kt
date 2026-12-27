package app.tiviate.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import app.tiviate.data.record.NasConfig
import app.tiviate.data.record.NetworkFolder
import app.tiviate.data.record.SmbFiles
import app.tiviate.data.record.SmbLocation
import java.io.IOException

/**
 * One idle connection kept for the next open of the same thing, briefly.
 * [take] hands it out only for its own [key] and only while fresh; a stale
 * or foreign entry stays put until an [offer] replaces it. [offer] returns
 * the value the caller must close (the slot already holds a fresh one, or
 * the stale one it replaced), or null when the offered value was kept.
 */
internal class IdleConnectionCache<T>(private val ttlMs: Long) {
    private var key: String? = null
    private var value: T? = null
    private var sinceMs = 0L

    @Synchronized
    fun take(key: String, nowMs: Long): T? {
        val held = value
        if (held == null || this.key != key || nowMs - sinceMs >= ttlMs) return null
        value = null
        this.key = null
        return held
    }

    @Synchronized
    fun offer(key: String, offered: T, nowMs: Long): T? {
        val held = value
        if (held != null && nowMs - sinceMs < ttlMs) return offered
        this.key = key
        value = offered
        sinceMs = nowMs
        return held
    }
}

/**
 * A recording on the network folder (smb:// link), streamed: read ahead in large parts, as each read is a round trip to
 * the server. [config] gives the saved login, used only for that server and share.
 *
 * A film file is opened several times before the first picture (sniff at 0,
 * seek to the MP4 moov / MKV cues, seek back to the first sample), and every
 * seek reopens too. Each open used to pay the whole SMB handshake again --
 * TCP, negotiate, session setup, tree connect -- serially in front of the
 * picture. The connection (not the file handle) is now kept idle for
 * [IDLE_MS] after a close and reused by the next open of the same server,
 * share and login; a NAS that dropped the idle session is met with one
 * fresh connect, exactly as before. The first fetch of an open is also
 * smaller: the extractor only needs the header to start, and waiting for a
 * full megabyte over Wi-Fi before handing it any byte was spinner time.
 */
@OptIn(UnstableApi::class)
internal class SmbDataSource(private val config: () -> NasConfig?) : BaseDataSource(true) {
    private var files: SmbFiles? = null
    private var file: com.hierynomus.smbj.share.File? = null
    private var cacheKey: String? = null
    private var uri: Uri? = null
    private var fetchAt = 0L // the server's next byte to read
    private var left = 0L // still to hand on
    private val buffer = ByteArray(BUFFER)
    private var bufferAt = 0
    private var buffered = 0
    private var firstFetch = true
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val at = NetworkFolder.parse(dataSpec.uri.toString()) ?: throw IOException("Not a network folder link")
        val cfg = config()
        val key = cacheKey(at, cfg)
        var connected: SmbFiles? = null
        var handle: com.hierynomus.smbj.share.File? = null
        try {
            val cached = CACHE.take(key, System.currentTimeMillis())
            if (cached != null) {
                try {
                    handle = cached.openRead(at.path)
                    connected = cached
                } catch (e: Exception) {
                    // The NAS dropped the idle session: one fresh connect, as before.
                    runCatching { cached.close() }
                }
            }
            if (connected == null) {
                connected = NetworkFolder.connect(at, cfg)
                handle = connected.openRead(at.path)
            }
            val size = handle!!.fileInformation.standardInformation.endOfFile
            if (dataSpec.position > size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            fetchAt = dataSpec.position
            left = if (dataSpec.length != C.LENGTH_UNSET.toLong()) minOf(dataSpec.length, size - dataSpec.position) else size - dataSpec.position
        } catch (e: Exception) {
            runCatching { handle?.close() }
            // A connection that just answered (or refused the position) is
            // still good for the next open; one whose open failed is not
            // told apart here, so it goes back only when a handle was made.
            val keep = if (handle != null) connected else null
            if (keep != null) CACHE.offer(key, keep, System.currentTimeMillis())?.let { runCatching { it.close() } }
            else connected?.let { runCatching { it.close() } }
            if (e is IOException) throw e
            throw IOException(e.message ?: e.javaClass.simpleName, e) // smbj's own errors aren't IOExceptions
        }
        files = connected
        file = handle
        cacheKey = key
        bufferAt = 0
        buffered = 0
        firstFetch = true
        uri = dataSpec.uri
        opened = true
        transferStarted(dataSpec)
        return left
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        if (bufferAt == buffered) {
            // First fetch of an open: header-sized, so the extractor starts
            // without waiting for a whole megabyte (see the class note).
            val want = minOf((if (firstFetch) FIRST_BUFFER else BUFFER).toLong(), left).toInt()
            firstFetch = false
            val n = try { file!!.read(buffer, fetchAt, 0, want) } catch (e: Exception) { throw IOException(e.message ?: e.javaClass.simpleName, e) }
            if (n <= 0) return C.RESULT_END_OF_INPUT
            fetchAt += n
            bufferAt = 0
            buffered = n
        }
        val n = minOf(length.toLong(), (buffered - bufferAt).toLong(), left).toInt()
        System.arraycopy(buffer, bufferAt, target, offset, n)
        bufferAt += n
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        runCatching { file?.close() }
        file = null
        // The connection stays idle briefly for the extractor's next open
        // (moov/cues seek, resume, zap back); the cache says what to close.
        val held = files
        files = null
        if (held != null) {
            val toClose = cacheKey?.let { CACHE.offer(it, held, System.currentTimeMillis()) } ?: held
            toClose?.let { runCatching { it.close() } }
        }
        cacheKey = null
        uri = null
        if (opened) { opened = false; transferEnded() }
    }

    private companion object {
        const val BUFFER = 1 shl 20
        const val FIRST_BUFFER = 256 shl 10
        const val IDLE_MS = 30_000L
        val CACHE = IdleConnectionCache<SmbFiles>(IDLE_MS)

        /** Same server, share and effective login: the idle session may be reused. Never the password itself. */
        fun cacheKey(at: SmbLocation, cfg: NasConfig?): String =
            "${at.host.lowercase()}|${at.port ?: 445}|${at.share.lowercase()}|" +
                "${cfg?.host?.lowercase()}|${cfg?.share?.lowercase()}|${cfg?.user}|${cfg?.password?.hashCode()}"
    }
}

/** Links go to [other] (the player's usual network source); smb:// ones to an [SmbDataSource]. */
@OptIn(UnstableApi::class)
internal class SmbOrOther(private val other: DataSource, private val config: () -> NasConfig?) : DataSource {
    private val smb by lazy { SmbDataSource(config) }
    private val listeners = ArrayList<TransferListener>()
    private var current: DataSource = other

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
        other.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        current = if (dataSpec.uri.scheme == NetworkFolder.SCHEME) smb.also { s -> listeners.forEach(s::addTransferListener); listeners.clear() } else other
        return current.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = current.read(buffer, offset, length)
    override fun getUri(): Uri? = current.uri
    override fun getResponseHeaders(): Map<String, List<String>> = current.responseHeaders
    override fun close() = current.close()
}
