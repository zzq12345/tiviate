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
 * Read-only: probing a decoder name is the same lazy probe playback uses;
 * nothing here opens a decoder or changes a setting. No stream URLs are
 * shown (recent event lines are already cleaned when written).
 */
object RouteSelfCheck {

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
    ): List<String> {
        val avs2 = decoders["AVS2"]
        val out = mutableListOf<String>()
        out += "Route 1 - system player (native)"
        out += "  global native (DIYP mode): ${onOff(globalNative)}"
        out += "  MTK/MStar SoC (mtk-mstar-soc): ${if (socHit) "yes" else "no"}"
        socIdentity.forEach { out += "  $it" }
        out += if (globalNative && socHit)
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
        out += "Recent playback events (newest last)"
        if (recentEvents.isEmpty()) out += "  none yet - play a channel, then open this again"
        else recentEvents.forEach { out += "  $it" }
        return out
    }

    private fun onOff(v: Boolean) = if (v) "on" else "off"

    /** This device's snapshot. Decoder probing is lazy in playback; asking
     *  here is what makes the registration visible without playing AVS. */
    fun deviceLines(globalNative: Boolean, namedFallback: Boolean, udpProxy: String?): List<String> =
        lines(
            globalNative = globalNative,
            namedFallback = namedFallback,
            udpProxy = udpProxy,
            socHit = TvAvs.isMtkMStarSoc(),
            socIdentity = TvAvs.socIdentityLines(),
            decoders = TvAvs.Kind.entries.associate { it.label to TvAvs.selectedDecoderName(it) },
            recentEvents = recentRouteEvents(EventLog.text()),
        )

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
