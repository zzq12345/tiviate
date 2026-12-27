package app.tiviate.player

import android.os.Build
import app.tiviate.data.EventLog

/**
 * No-ADB self-check for the three AVS2 playback routes, shown on the TV
 * itself (Settings -> Playback -> Decoder) so the viewer can screenshot it:
 *  1. system MediaPlayer native (DIYP mode, original multicast first),
 *  2. Media3 public library + chip hardware decoder (registered component,
 *     MStar/MTK guard, named-decoder fallback),
 *  3. link forms: external udpxy / built-in local proxy / rtp2http unicast
 *     / scrambled-track stripping.
 * Probing a decoder name is the same lazy probe playback uses; nothing
 * here opens a decoder or changes a viewer setting. No stream URLs are
 * shown (recent event lines are already cleaned when written).
 *
 * The same evidence is also extracted automatically ([deviceProfile]) and
 * applied by the player itself -- no screenshot round-trip: firmware that
 * hides its AVS2 component (or registers an MStar/MTK one whose HAL must
 * not be opened) gets original-multicast-first under global native and
 * system-player-only AVS2, and what actually pictured/failed on this box
 * (mined from the event diary) can prove or revoke multicast-first.
 */
object RouteSelfCheck {

    /** What actually happened on this box, mined from the event diary. */
    data class RuntimeEvidence(
        val multicastPictured: Int = 0,
        val multicastFailed: Int = 0,
        val nativePictured: Int = 0,
        val fastestNativeMs: Long? = null,
    )

    /** Route decisions the player applies by itself from the extracted
     *  evidence. [reason] is for the diary / self-check page. */
    data class AutoProfile(
        /** Under global native, unknown-codec LAN channels take the
         *  original rtp/udp group first (http form stays the fallback). */
        val multicastFirstFirmware: Boolean,
        /** Identified AVS2 goes to the system player only: no component
         *  is registered for apps, or the registered one is MStar/MTK
         *  lineage whose MediaCodec HAL must never be opened. Media3
         *  fallback after a native failure is pointless then. */
        val avs2NativeOnly: Boolean,
        /** The named-decoder switch can do anything at all. */
        val namedFallbackUsable: Boolean,
        /** Original multicast proved it cannot picture here (repeated
         *  failure, never a picture): even known AVS2/AVS3 keeps the
         *  http form first instead of paying the verdict every zap. */
        val multicastProvenBad: Boolean,
        val reason: String,
    )

    /** Pure derivation, for tests. Evidence, in order: a pictured
     *  original multicast proves the form on this firmware whatever the
     *  SoC/registry says; repeated multicast failure with no picture
     *  revokes it; otherwise SoC hit, an MStar/MTK AVS2 component, or
     *  no AVS2 component at all (export firmware hiding the platform
     *  from every identity field still shows this) marks private-
     *  firmware AVS2, whose picture form is the original group. */
    internal fun autoProfile(
        socHit: Boolean,
        avs2Decoder: String?,
        runtime: RuntimeEvidence = RuntimeEvidence(),
    ): AutoProfile {
        val mstarComponent = TvAvs.isMStarDecoder(avs2Decoder)
        val noComponent = avs2Decoder == null
        val privateFirmware = socHit || mstarComponent || noComponent
        val provenBad = runtime.multicastFailed >= 2 && runtime.multicastPictured == 0
        val multicastFirst = !provenBad && (privateFirmware || runtime.multicastPictured > 0)
        val why = when {
            provenBad -> "original multicast failed ${runtime.multicastFailed}x, never pictured"
            runtime.multicastPictured > 0 && !privateFirmware ->
                "original multicast pictured ${runtime.multicastPictured}x on this box"
            socHit -> "MTK/MStar SoC"
            mstarComponent -> "MStar/MTK AVS2 component $avs2Decoder"
            noComponent -> "no AVS2 component registered for apps"
            else -> "AVS2 component $avs2Decoder may open through MediaCodec"
        }
        return AutoProfile(
            multicastFirstFirmware = multicastFirst,
            avs2NativeOnly = mstarComponent || noComponent,
            namedFallbackUsable = !noComponent,
            multicastProvenBad = provenBad,
            reason = why,
        )
    }

    /** Mine the diary for route outcomes. A multicast attempt is the
     *  "trying original multicast ... directly first" line; the next
     *  picture/failure verdict settles it. Pure, for tests. */
    internal fun runtimeEvidence(text: String): RuntimeEvidence {
        var pictured = 0
        var failed = 0
        var nativePictured = 0
        var fastest: Long? = null
        var multicastPending = false
        val ms = Regex("""showing the picture \((\d+) ms from tune\)""")
        text.lineSequence().forEach { line ->
            when {
                "trying original multicast" in line && "directly first" in line ->
                    multicastPending = true
                "original multicast failed" in line -> {
                    failed++
                    multicastPending = false
                }
                "showing the picture" in line -> {
                    nativePictured++
                    ms.find(line)?.groupValues?.get(1)?.toLongOrNull()?.let {
                        if (fastest == null || it < fastest!!) fastest = it
                    }
                    if (multicastPending) {
                        pictured++
                        multicastPending = false
                    }
                }
            }
        }
        return RuntimeEvidence(pictured, failed, nativePictured, fastest)
    }

    @Volatile private var cachedProfile: AutoProfile? = null

    /** This device's auto-applied profile, extracted once per process
     *  (registry + SoC + diary) and logged once, so a report shows what
     *  the player decided by itself. [refreshProfile] re-mines the
     *  diary after playback (the self-check page does). */
    fun deviceProfile(): AutoProfile = cachedProfile ?: refreshProfile()

    fun refreshProfile(): AutoProfile {
        val profile = autoProfile(
            socHit = TvAvs.isMtkMStarSoc(),
            avs2Decoder = TvAvs.selectedDecoderName(TvAvs.Kind.AVS2),
            runtime = runtimeEvidence(EventLog.text()),
        )
        if (profile != cachedProfile) {
            EventLog.note(
                "Player",
                "auto route profile applied: multicast-first=${profile.multicastFirstFirmware}, " +
                    "avs2-native-only=${profile.avs2NativeOnly}, " +
                    "named-fallback-usable=${profile.namedFallbackUsable} (${profile.reason})",
            )
        }
        cachedProfile = profile
        return profile
    }

    /** Pure formatting, for tests. [decoders] maps kind label to the
     *  registered component name, or null when firmware registers none. */
    internal fun lines(
        globalNative: Boolean,
        namedFallback: Boolean,
        udpProxy: String?,
        socHit: Boolean,
        socIdentity: List<String>,
        decoders: Map<String, String?>,
        recentEvents: List<String>,
        runtime: RuntimeEvidence = RuntimeEvidence(),
    ): List<String> {
        val avs2 = decoders["AVS2"]
        val out = mutableListOf<String>()
        out += "Route 1 - system player (native)"
        out += "  global native (DIYP mode): ${onOff(globalNative)}"
        out += "  MTK/MStar SoC (mtk-mstar-soc): ${if (socHit) "yes" else "no"}"
        socIdentity.forEach { out += "  $it" }
        out += if (globalNative && autoProfile(socHit, avs2, runtime).multicastFirstFirmware)
            "  LAN multicast: original rtp/udp goes to the system player first"
        else if (globalNative)
            "  LAN multicast: http form first, original multicast on failure"
        else
            "  global native off: Media3 first, learned/MStar AVS2 native"
        out += "Route 2 - Media3 + chip hardware decoder"
        decoders.forEach { (kind, name) ->
            out += "  $kind decoder: ${name ?: "none registered for apps"}"
        }
        out += if (avs2 != null && TvAvs.isMStarDecoder(avs2))
            "  guard: $avs2 is never opened through MediaCodec (system player only)"
        else if (avs2 == null)
            "  guard: no AVS2 component to open; system player is the AVS2 route"
        else
            "  guard: AVS2 component may open through MediaCodec"
        out += "  named AVS2 fallback switch: ${onOff(namedFallback)}" +
            if (namedFallback && avs2 == null) " (no component: switch has no effect)" else ""
        out += "Route 3 - link forms (proxy / unicast / stripping)"
        out += "  udpxy: ${udpProxy?.takeIf { it.isNotBlank() }?.let { "set (overrides local proxy)" } ?: "not set (built-in local proxy)"}"
        out += "  rtp2http unicast: original multicast restored when recognised"
        out += "  scrambled track: stripped locally after a native failure"
        val auto = autoProfile(socHit, avs2, runtime)
        out += "Auto-applied by the player (no manual step)"
        out += "  multicast-first firmware: ${if (auto.multicastFirstFirmware) "yes" else "no"}" +
            if (auto.multicastProvenBad) " (revoked: multicast proved bad here)" else ""
        out += "  AVS2 system-player only: ${if (auto.avs2NativeOnly) "yes" else "no"}"
        out += "  named fallback usable: ${if (auto.namedFallbackUsable) "yes" else "no"}"
        out += "  evidence: ${auto.reason}"
        out += "  runtime: native pictured ${runtime.nativePictured}x" +
            (runtime.fastestNativeMs?.let { ", fastest $it ms from tune" } ?: "") +
            ", multicast pictured ${runtime.multicastPictured}x / failed ${runtime.multicastFailed}x"
        out += "Recent playback events (newest last)"
        if (recentEvents.isEmpty()) out += "  none yet - play a channel, then open this again"
        else recentEvents.forEach { out += "  $it" }
        return out
    }

    private fun onOff(v: Boolean) = if (v) "on" else "off"

    /** This device's snapshot. Decoder probing is lazy in playback; asking
     *  here is what makes the registration visible without playing AVS. */
    fun deviceLines(globalNative: Boolean, namedFallback: Boolean, udpProxy: String?): List<String> {
        // Opening the page re-mines the diary, so playback since the
        // profile was first extracted is applied from here on too.
        refreshProfile()
        val text = EventLog.text()
        return lines(
            globalNative = globalNative,
            namedFallback = namedFallback,
            udpProxy = udpProxy,
            socHit = TvAvs.isMtkMStarSoc(),
            socIdentity = TvAvs.socIdentityLines(),
            decoders = TvAvs.Kind.entries.associate { it.label to TvAvs.selectedDecoderName(it) },
            recentEvents = recentRouteEvents(text),
            runtime = runtimeEvidence(text),
        )
    }

    /** Last route-relevant diary lines; the diary is cleaned on write. */
    internal fun recentRouteEvents(text: String, max: Int = 12): List<String> =
        text.lines().filter { line ->
            listOf(
                "AVS2", "AVS3", "native", "multicast", "proxy", "showing the picture",
                "decoder", "scramble", "udpxy",
            ).any { it in line }
        }.takeLast(max).map { it.take(160) }

    /** Build identity for the header line. */
    fun deviceLabel(): String =
        "${Build.MANUFACTURER} ${Build.MODEL} Android ${Build.VERSION.RELEASE} (${Build.SUPPORTED_ABIS.firstOrNull() ?: "?"})"
}
