package app.tiviate.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DrmInitData
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.DrmSessionEventListener
import androidx.media3.exoplayer.drm.ExoMediaDrm
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.HttpMediaDrmCallback
import androidx.media3.exoplayer.drm.LocalMediaDrmCallback
import androidx.media3.exoplayer.drm.MediaDrmCallback
import app.tiviate.core.drm.Drm
import app.tiviate.core.drm.DrmLicense
import app.tiviate.data.db.ChannelEntity

/** A protected channel: its scheme ([Drm.WIDEVINE], [Drm.CLEARKEY], [Drm.PLAYREADY], [Drm.SAMPLE_AES]) and how to unlock it. */
data class DrmSpec(val scheme: String, val license: DrmLicense)

/**
 * DRM as playlists describe it: the provider's licence server is asked, or the ClearKey keys the playlist
 * gives are used, through Android's own DRM. An HLS SAMPLE-AES channel whose playlist gives the key
 * (`hls.sample_aes.key`) is unlocked the ClearKey way with that key. Nothing is worked around.
 */
@OptIn(UnstableApi::class)
object DrmSupport {

    /** The channel's DRM, when its playlist names one. */
    fun of(channel: ChannelEntity): DrmSpec? {
        val scheme = channel.drmScheme ?: return null
        val license = Drm.license(channel.drmLicense, scheme) ?: return null
        return DrmSpec(scheme, license)
    }

    /** The stream type a playlist states (`manifest_type`), for links that don't show it. */
    fun mime(manifestType: String?, tv: Boolean = false): String? = when (manifestType?.lowercase()) {
        "mpd", "dash" -> MimeTypes.APPLICATION_MPD
        "hls" -> MimeTypes.APPLICATION_M3U8
        // Stated FLV on a link that doesn't show it (a .php resolver), phone and TV.
        "flv" -> StreamType.FLV_MIME
        else -> null
    }

    /** True for channels the recorder can't save (it records MPEG-TS and HLS, never protected video). */
    fun unrecordable(channel: ChannelEntity): Boolean =
        channel.drmScheme != null || mime(channel.manifestType) == MimeTypes.APPLICATION_MPD || StreamType.mimeFromUrl(channel.streamUrl) == MimeTypes.APPLICATION_MPD

    /**
     * [stage] is the DRM retry stage (see drmRetryStage): 0/1 as before (multi-session, the
     * device's own security level; stage 1 is the fresh-player retry); 2 one session only,
     * for old DRM that refuses the extra per-track sessions with a CryptoException; 3 one
     * session with Widevine forced to security level L3, for firmware whose L1 path is
     * broken (Phicomm N1, Android 7:
     * ERROR_CODE_DRM_SYSTEM_ERROR on MPDs other players play by asking for L3). The level
     * is set on the fresh MediaDrm before any session opens, and read back into the log so
     * a report shows what the box actually granted.
     */
    fun sessionManager(spec: DrmSpec, http: DataSource.Factory, stage: Int = 0): DrmSessionManager {
        val uuid = when (spec.scheme) {
            Drm.WIDEVINE -> C.WIDEVINE_UUID
            Drm.PLAYREADY -> C.PLAYREADY_UUID
            else -> C.CLEARKEY_UUID
        }
        val keys = spec.license.clearKeys
        val sampleAesKey = spec.license.sampleAesKey?.takeIf { spec.scheme == Drm.SAMPLE_AES }
        val callback: MediaDrmCallback = if (sampleAesKey != null) {
            SampleAesKey(sampleAesKey, spec.license.sampleAesIv)
        } else if (keys.isNotEmpty()) {
            LocalMediaDrmCallback(Drm.clearKeyResponse(keys).toByteArray())
        } else if (spec.scheme == Drm.CLEARKEY) {
            ClearKeyServer(spec.license.url.orEmpty(), spec.license.headers, http)
        } else {
            // The playlist's licence server wins over one a manifest may name.
            HttpMediaDrmCallback(spec.license.url, true, http).apply { spec.license.headers.forEach { (k, v) -> setKeyRequestProperty(k, v) } }
        }
        val forceL3 = stage >= 3 && spec.scheme == Drm.WIDEVINE
        val provider = if (!forceL3) FrameworkMediaDrm.DEFAULT_PROVIDER else ExoMediaDrm.Provider { id ->
            FrameworkMediaDrm.newInstance(id).apply {
                runCatching { setPropertyString("securityLevel", "L3") }
                val level = runCatching { getPropertyString("securityLevel") }.getOrNull()
                runCatching {
                    app.tiviate.data.EventLog.note("Player", "Widevine security level forced to L3 (box reports ${level ?: "?"})")
                }
            }
        }
        val manager = DefaultDrmSessionManager.Builder()
            .setUuidAndExoMediaDrmProvider(uuid, provider)
            .setMultiSession(stage <= 1)
            .build(callback)
        // Many ClearKey streams only say "ClearKey" in their manifest, without the key IDs the session
        // needs to start: name the playlist's key IDs for it. A SAMPLE-AES playlist names no key ID, so
        // its IV (else the key itself) seeds the session; the callback answers any ID actually asked for.
        val seedIds = keys.keys.toList().ifEmpty { listOfNotNull(sampleAesKey?.let { spec.license.sampleAesIv ?: it }) }
        if (seedIds.isEmpty()) return manager
        return KeyIdsFiller(manager, DrmInitData(DrmInitData.SchemeData(C.COMMON_PSSH_UUID, MimeTypes.VIDEO_MP4, Drm.commonPssh(seedIds))))
    }

    /**
     * HLS SAMPLE-AES with the key given in the playlist, answered ClearKey-style: Android's ClearKey
     * session asks for the stream's key ID(s) and gets the playlist's key for each of them.
     */
    private class SampleAesKey(private val key: String, private val iv: String?) : MediaDrmCallback {
        override fun executeProvisionRequest(uuid: java.util.UUID, request: androidx.media3.exoplayer.drm.ExoMediaDrm.ProvisionRequest) =
            MediaDrmCallback.Response(ByteArray(0))

        override fun executeKeyRequest(uuid: java.util.UUID, request: androidx.media3.exoplayer.drm.ExoMediaDrm.KeyRequest): MediaDrmCallback.Response =
            MediaDrmCallback.Response(Drm.sampleAesResponse(String(request.data, Charsets.UTF_8), key, iv).toByteArray())
    }

    /**
     * A ClearKey licence server read the way playlist players read one. Many answer with plain `kid:key` hex or
     * `{"kid":"key"}` rather than the JWK set Android's ClearKey takes, or accept only a GET; Android then said "the
     * protection couldn't be unlocked". The keys that come back, in any form [Drm.license] reads, go to Android as a JWK set.
     */
    private class ClearKeyServer(private val url: String, private val headers: Map<String, String>, private val http: DataSource.Factory) : MediaDrmCallback {
        private val post = HttpMediaDrmCallback(url, true, http).apply { headers.forEach { (k, v) -> setKeyRequestProperty(k, v) } }

        override fun executeProvisionRequest(uuid: java.util.UUID, request: androidx.media3.exoplayer.drm.ExoMediaDrm.ProvisionRequest) =
            post.executeProvisionRequest(uuid, request)

        override fun executeKeyRequest(uuid: java.util.UUID, request: androidx.media3.exoplayer.drm.ExoMediaDrm.KeyRequest): MediaDrmCallback.Response {
            val posted = runCatching { post.executeKeyRequest(uuid, request).data }.getOrNull()
            val body = posted?.takeIf { keysIn(it) != null } ?: runCatching { get() }.getOrNull() ?: posted ?: get()
            return MediaDrmCallback.Response(keysIn(body)?.let { Drm.clearKeyResponse(it).toByteArray() } ?: body)
        }

        private fun keysIn(body: ByteArray) = Drm.license(String(body, Charsets.UTF_8).trim())?.clearKeys?.takeIf { it.isNotEmpty() }

        private fun get(): ByteArray {
            val spec = androidx.media3.datasource.DataSpec.Builder().setUri(url).setHttpRequestHeaders(headers).build()
            val source = http.createDataSource()
            return try {
                source.open(spec)
                androidx.media3.datasource.DataSourceUtil.readToEnd(source)
            } catch (e: java.io.IOException) {
                throw androidx.media3.exoplayer.drm.MediaDrmCallbackException(spec, android.net.Uri.parse(url), emptyMap(), 0, e)
            } finally {
                source.close()
            }
        }
    }

    private class KeyIdsFiller(private val inner: DrmSessionManager, private val keyIds: DrmInitData) : DrmSessionManager by inner {
        // Java default methods aren't delegated by "by": pass them on, or the inner manager never starts.
        override fun prepare() = inner.prepare()
        override fun release() = inner.release()

        /** An encrypted track without usable ClearKey data gets the playlist's key IDs. */
        private fun fill(format: Format): Format {
            val d = format.drmInitData ?: return format
            val usable = (0 until d.schemeDataCount).any { i ->
                d.get(i).let { s -> s.hasData() && (s.matches(C.CLEARKEY_UUID) || s.matches(C.COMMON_PSSH_UUID)) }
            }
            return if (usable) format else format.buildUpon().setDrmInitData(keyIds).build()
        }

        override fun acquireSession(eventDispatcher: DrmSessionEventListener.EventDispatcher?, format: Format) =
            inner.acquireSession(eventDispatcher, fill(format))

        override fun preacquireSession(eventDispatcher: DrmSessionEventListener.EventDispatcher?, format: Format) =
            inner.preacquireSession(eventDispatcher, fill(format))

        override fun getCryptoType(format: Format) = inner.getCryptoType(fill(format))
    }
}
