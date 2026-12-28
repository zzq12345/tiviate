package app.tiviate.player

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Persistent snapshot of this device's AVS2 route evidence.
 *
 * The first channel that needs a route probes the registry, firmware XML
 * tables, SoC identity and the event diary once; every other channel --
 * and every later app launch -- reuses this snapshot instead of probing
 * again. It is retained for [CodecProfiler.RETAIN_MS] (30 days) and is
 * invalidated early when the firmware identity changes, so an OTA that
 * registers/hides a component is re-probed on the next channel. Runtime
 * outcomes mined from the diary are merged into the snapshot without
 * extending the probe date: what pictured/failed here is learned, but
 * the registry/XML evidence still expires on schedule.
 */
data class DeviceCodecProfile(
    val hasAvs2Component: Boolean,
    val avs2ComponentName: String?,
    val isMtkMStarSoc: Boolean,
    val xmlDeclaredAvs2: Boolean,
    val xmlScannedFiles: Int,
    val xmlUnreadableFiles: Int,
    val xmlAvs2Components: List<String>,
    val xmlAvs2Files: List<String>,
    /** The selected AVS2 component itself declares tunneled playback
     *  (firmware-declared, never guessed from SDK level or picture size). */
    val supportsTunneling: Boolean,
    /** System MediaPlayer API is present. Picture is firmware-decided;
     *  this only says the native route can be attempted. */
    val nativePlayerAvailable: Boolean,
    val multicastFirstFirmware: Boolean,
    val avs2NativeOnly: Boolean,
    val namedFallbackUsable: Boolean,
    val multicastProvenBad: Boolean,
    val reason: String,
    val multicastPictured: Int,
    val multicastFailed: Int,
    val nativePictured: Int,
    val fastestNativeMs: Long?,
    /** Firmware identity the snapshot was probed under. */
    val fingerprint: String,
    val probedAt: Long,
)

enum class Avs2Route { EXO_HARDWARE, NATIVE_PLAYER }

object CodecProfiler {
    /** How long a snapshot is retained: 30 days, unless firmware changes. */
    const val RETAIN_MS: Long = 30L * 24 * 60 * 60 * 1000
    private const val VERSION = 1

    /** Route for identified AVS2 from the snapshot alone -- no probing.
     *  A registered component is not automatically openable: MStar/MTK
     *  lineage components must never be opened through MediaCodec (HAL
     *  crash), and no component means Media3 has no AVS2 picture at all.
     *  Both go to the system player; a genuinely openable component
     *  (e.g. Amlogic) stays on Media3 hardware with native fallback in
     *  the existing failure chain. */
    fun routeForAvs2(profile: DeviceCodecProfile): Avs2Route =
        if (profile.avs2NativeOnly || !profile.hasAvs2Component ||
            TvAvs.isMStarDecoder(profile.avs2ComponentName)
        ) Avs2Route.NATIVE_PLAYER else Avs2Route.EXO_HARDWARE

    /** A snapshot may be reused only under the same firmware identity
     *  and inside the retention window. A clock set backwards (probed
     *  "in the future" beyond a day) also re-probes. Pure, for tests. */
    internal fun isFresh(
        profile: DeviceCodecProfile,
        fingerprint: String,
        now: Long,
    ): Boolean =
        profile.fingerprint == fingerprint &&
            now - profile.probedAt in -24L * 60 * 60 * 1000..RETAIN_MS

    internal fun ageDays(profile: DeviceCodecProfile, now: Long): Long =
        ((now - profile.probedAt).coerceAtLeast(0)) / (24L * 60 * 60 * 1000)

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
    private fun dec(value: String): String = URLDecoder.decode(value, "UTF-8")

    /** Line format, one key=value per line, values URL-encoded so
     *  fingerprints/reasons/paths survive verbatim. Pure, for tests. */
    internal fun encode(profile: DeviceCodecProfile): String = buildString {
        fun put(key: String, value: Any?) {
            append(key).append('=').append(enc(value?.toString().orEmpty())).append('\n')
        }
        put("version", VERSION)
        put("hasAvs2Component", profile.hasAvs2Component)
        put("avs2ComponentName", profile.avs2ComponentName)
        put("isMtkMStarSoc", profile.isMtkMStarSoc)
        put("xmlDeclaredAvs2", profile.xmlDeclaredAvs2)
        put("xmlScannedFiles", profile.xmlScannedFiles)
        put("xmlUnreadableFiles", profile.xmlUnreadableFiles)
        put("xmlAvs2Components", profile.xmlAvs2Components.joinToString("\n"))
        put("xmlAvs2Files", profile.xmlAvs2Files.joinToString("\n"))
        put("supportsTunneling", profile.supportsTunneling)
        put("nativePlayerAvailable", profile.nativePlayerAvailable)
        put("multicastFirstFirmware", profile.multicastFirstFirmware)
        put("avs2NativeOnly", profile.avs2NativeOnly)
        put("namedFallbackUsable", profile.namedFallbackUsable)
        put("multicastProvenBad", profile.multicastProvenBad)
        put("reason", profile.reason)
        put("multicastPictured", profile.multicastPictured)
        put("multicastFailed", profile.multicastFailed)
        put("nativePictured", profile.nativePictured)
        put("fastestNativeMs", profile.fastestNativeMs)
        put("fingerprint", profile.fingerprint)
        put("probedAt", profile.probedAt)
    }

    /** Inverse of [encode]; null on any corruption/version mismatch so
     *  the caller simply re-probes instead of trusting a torn file. */
    internal fun decode(text: String): DeviceCodecProfile? = runCatching {
        val map = text.lineSequence()
            .filter { '=' in it }
            .associate { it.substringBefore('=') to dec(it.substringAfter('=')) }
        if (map["version"]?.toIntOrNull() != VERSION) return null
        fun bool(key: String) = map[key]?.toBooleanStrictOrNull() ?: error(key)
        fun int(key: String) = map[key]?.toIntOrNull() ?: error(key)
        fun list(key: String) = map[key].orEmpty().split('\n').filter { it.isNotEmpty() }
        DeviceCodecProfile(
            hasAvs2Component = bool("hasAvs2Component"),
            avs2ComponentName = map["avs2ComponentName"]?.takeIf { it.isNotEmpty() },
            isMtkMStarSoc = bool("isMtkMStarSoc"),
            xmlDeclaredAvs2 = bool("xmlDeclaredAvs2"),
            xmlScannedFiles = int("xmlScannedFiles"),
            xmlUnreadableFiles = int("xmlUnreadableFiles"),
            xmlAvs2Components = list("xmlAvs2Components"),
            xmlAvs2Files = list("xmlAvs2Files"),
            supportsTunneling = bool("supportsTunneling"),
            nativePlayerAvailable = bool("nativePlayerAvailable"),
            multicastFirstFirmware = bool("multicastFirstFirmware"),
            avs2NativeOnly = bool("avs2NativeOnly"),
            namedFallbackUsable = bool("namedFallbackUsable"),
            multicastProvenBad = bool("multicastProvenBad"),
            reason = map["reason"].orEmpty(),
            multicastPictured = int("multicastPictured"),
            multicastFailed = int("multicastFailed"),
            nativePictured = int("nativePictured"),
            fastestNativeMs = map["fastestNativeMs"]?.takeIf { it.isNotEmpty() }?.toLongOrNull(),
            fingerprint = map["fingerprint"].orEmpty(),
            probedAt = map["probedAt"]?.toLongOrNull() ?: error("probedAt"),
        )
    }.getOrNull()
}
