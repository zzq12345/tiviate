package app.tiviate.player

import android.os.Build
import app.tiviate.data.EventLog
import java.io.File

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
 *
 * Route 2 is probed at two layers, because they can disagree: the
 * firmware declaration tables (`media_codecs*.xml` under /vendor/etc,
 * /odm/etc, /system/etc, /product/etc) and the registry apps actually
 * see ([TvAvs.selectedDecoderName]). Declared in XML but absent from
 * the registry means the component is filtered/private -- still not
 * openable, still system-player-only; absent from both means AVS2
 * lives wholly in the firmware-private path. The registry, never the
 * XML, decides what may be opened.
 *
 * The probe result is persisted as a [DeviceCodecProfile] snapshot
 * (30 days, firmware-fingerprint invalidated): the first channel that
 * needs a route detects, every other channel -- and later launches --
 * applies the snapshot with no registry/XML probing at all.
 */
object RouteSelfCheck {

    /** What actually happened on this box, mined from the event diary. */
    data class RuntimeEvidence(
        val multicastPictured: Int = 0,
        val multicastFailed: Int = 0,
        val nativePictured: Int = 0,
        val fastestNativeMs: Long? = null,
    )

    /** What the firmware declaration tables say about AVS2, whether or
     *  not the registry exposes it to apps. [scannedFiles] 0 means no
     *  table was readable at all (unknown, not "no declaration"). */
    data class XmlEvidence(
        val scannedFiles: Int = 0,
        val unreadableFiles: Int = 0,
        /** Decoder component names declared for AVS2, deduplicated. */
        val avs2Components: List<String> = emptyList(),
        /** Table paths that declare AVS2, deduplicated. */
        val avs2Files: List<String> = emptyList(),
    ) {
        val avs2Declared: Boolean get() = avs2Components.isNotEmpty()
    }

    /** Parse declaration tables ([path] to text) for AVS2 decoders.
     *  Both spellings count: old `<MediaCodec name= type="video/avs2">`
     *  and new `<MediaCodec name=><Type name="video/avs2"/>` (vendor
     *  MIME spellings naming avs2 included; the generic unified
     *  `video/avst` alone does not name AVS2). A component whose name
     *  itself names AVS2 also counts, mirroring the registry probe.
     *  Encoders and commented-out declarations do not. Pure, for tests. */
    internal fun xmlEvidence(tables: Map<String, String>): XmlEvidence {
        val components = linkedSetOf<String>()
        val files = linkedSetOf<String>()
        val block = Regex(
            """<MediaCodec\b([^>]*?)(/>|>(.*?)</MediaCodec>)""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        val comment = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
        fun attr(attrs: String, key: String): String? =
            Regex("""\b$key\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE)
                .find(attrs)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
        fun mimeNamesAvs2(mime: String?): Boolean {
            val type = mime?.lowercase() ?: return false
            return type.startsWith("video/") &&
                listOf("avs2", "avs-2", "avs_2", "avs20").any { it in type }
        }
        for ((path, raw) in tables) {
            val text = comment.replace(raw, "")
            for (match in block.findAll(text)) {
                val attrs = match.groupValues[1]
                val name = attr(attrs, "name") ?: continue
                val lower = name.lowercase()
                if ("encoder" in lower || ".enc" in lower) continue
                val inner = match.groupValues[3]
                val innerTypes = Regex("""<Type\b([^>]*?)/?>""", RegexOption.IGNORE_CASE)
                    .findAll(inner).mapNotNull { attr(it.groupValues[1], "name") }
                val aliases = Regex("""<Alias\b([^>]*?)/?>""", RegexOption.IGNORE_CASE)
                    .findAll(inner).mapNotNull { attr(it.groupValues[1], "name") }
                if (mimeNamesAvs2(attr(attrs, "type")) || innerTypes.any { mimeNamesAvs2(it) } ||
                    TvAvs.nameNamesKind(name, TvAvs.Kind.AVS2) ||
                    aliases.any { TvAvs.nameNamesKind(it, TvAvs.Kind.AVS2) }
                ) {
                    components += name
                    files += path
                }
            }
        }
        return XmlEvidence(
            scannedFiles = tables.size,
            avs2Components = components.toList(),
            avs2Files = files.toList(),
        )
    }

    @Volatile private var cachedXml: XmlEvidence? = null

    /** This device's declaration tables, read once per process (the
     *  firmware does not change at runtime). Performance tables only
     *  reference components, so they are not declarations and are
     *  skipped; oversize/unreadable tables are counted, not fatal. */
    fun deviceXmlEvidence(): XmlEvidence = cachedXml ?: run {
        val tables = linkedMapOf<String, String>()
        var unreadable = 0
        for (dir in listOf("/vendor/etc", "/odm/etc", "/system/etc", "/product/etc")) {
            val entries = runCatching { File(dir).listFiles() }.getOrNull() ?: continue
            for (file in entries.sortedBy { it.name }) {
                val name = file.name.lowercase()
                if (!name.startsWith("media_codecs") || !name.endsWith(".xml") ||
                    "_performance" in name
                ) continue
                val text = runCatching {
                    if (file.length() > 2_000_000) null else file.readText()
                }.getOrNull()
                if (text == null) unreadable++ else tables[file.path] = text
            }
        }
        xmlEvidence(tables).copy(unreadableFiles = unreadable)
            .also { cachedXml = it }
    }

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
     *  firmware AVS2, whose picture form is the original group. The
     *  XML layer ([xml]) only sharpens the reason: a component the
     *  tables declare but the registry withholds is filtered/private,
     *  never openable -- declaration alone never makes the named
     *  fallback usable or AVS2 Media3-routable. */
    internal fun autoProfile(
        socHit: Boolean,
        avs2Decoder: String?,
        runtime: RuntimeEvidence = RuntimeEvidence(),
        xml: XmlEvidence = XmlEvidence(),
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
            noComponent && xml.avs2Declared ->
                "media_codecs.xml declares ${xml.avs2Components.joinToString()} " +
                    "but none registered for apps (filtered/private)"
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
    @Volatile private var cachedSnapshot: DeviceCodecProfile? = null
    @Volatile private var snapshotDir: File? = null

    /** Where the snapshot lives (app filesDir, set at startup). Without
     *  it the profile is per-process only, as before. */
    fun init(dir: File) { snapshotDir = dir }

    /** Firmware identity a snapshot is valid under: an OTA changing any
     *  of these re-probes on the next channel instead of trusting the
     *  old registry/XML answer for up to 30 days. */
    private fun fingerprint(): String = listOf(
        Build.FINGERPRINT, Build.MANUFACTURER, Build.MODEL, Build.HARDWARE,
        Build.DEVICE, Build.BOARD, Build.PRODUCT, Build.VERSION.SDK_INT.toString(),
    ).joinToString("|") + "|" + TvAvs.socIdentityLines().joinToString("|")

    private fun snapshotFile(): File? = snapshotDir?.let { File(it, "device-codec-profile.txt") }

    private fun loadSnapshot(): DeviceCodecProfile? =
        snapshotFile()?.takeIf { it.exists() }
            ?.let { runCatching { CodecProfiler.decode(it.readText()) }.getOrNull() }

    private fun saveSnapshot(snapshot: DeviceCodecProfile) {
        val file = snapshotFile() ?: return
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(CodecProfiler.encode(snapshot))
            if (!tmp.renameTo(file)) { file.writeText(CodecProfiler.encode(snapshot)); tmp.delete() }
        }
    }

    /** Diary outcomes only ever accumulate: merging by max (fastest by
     *  min) means a cleared/rotated diary cannot erase what this box
     *  already proved. Pure, for tests. */
    internal fun mergeRuntime(a: RuntimeEvidence, b: RuntimeEvidence): RuntimeEvidence =
        RuntimeEvidence(
            multicastPictured = maxOf(a.multicastPictured, b.multicastPictured),
            multicastFailed = maxOf(a.multicastFailed, b.multicastFailed),
            nativePictured = maxOf(a.nativePictured, b.nativePictured),
            fastestNativeMs = listOfNotNull(a.fastestNativeMs, b.fastestNativeMs).minOrNull(),
        )

    private fun AutoProfile.toSnapshot(
        socHit: Boolean, avs2Decoder: String?, runtime: RuntimeEvidence,
        xml: XmlEvidence, probedAt: Long,
    ) = DeviceCodecProfile(
        hasAvs2Component = avs2Decoder != null,
        avs2ComponentName = avs2Decoder,
        isMtkMStarSoc = socHit,
        xmlDeclaredAvs2 = xml.avs2Declared,
        xmlScannedFiles = xml.scannedFiles,
        xmlUnreadableFiles = xml.unreadableFiles,
        xmlAvs2Components = xml.avs2Components,
        xmlAvs2Files = xml.avs2Files,
        supportsTunneling = TvAvs.avsTunnelingSupportedFor(TvAvs.Kind.AVS2),
        nativePlayerAvailable = true,
        multicastFirstFirmware = multicastFirstFirmware,
        avs2NativeOnly = avs2NativeOnly,
        namedFallbackUsable = namedFallbackUsable,
        multicastProvenBad = multicastProvenBad,
        reason = reason,
        multicastPictured = runtime.multicastPictured,
        multicastFailed = runtime.multicastFailed,
        nativePictured = runtime.nativePictured,
        fastestNativeMs = runtime.fastestNativeMs,
        fingerprint = fingerprint(),
        probedAt = probedAt,
    )

    private fun DeviceCodecProfile.toAutoProfile() = AutoProfile(
        multicastFirstFirmware, avs2NativeOnly, namedFallbackUsable,
        multicastProvenBad, reason,
    )

    private fun applyProfile(profile: AutoProfile, how: String): AutoProfile {
        if (profile != cachedProfile) {
            EventLog.note(
                "Player",
                "auto route profile applied ($how): multicast-first=${profile.multicastFirstFirmware}, " +
                    "avs2-native-only=${profile.avs2NativeOnly}, " +
                    "named-fallback-usable=${profile.namedFallbackUsable} (${profile.reason})",
            )
        }
        cachedProfile = profile
        return profile
    }

    /** This device's auto-applied profile. First channel detects
     *  (registry + SoC + XML + diary) and persists the snapshot; other
     *  channels and later launches reuse it for up to 30 days with no
     *  probing, only merging fresh diary outcomes once per process.
     *  [refreshProfile] forces a full re-probe (self-check page). */
    @Synchronized
    fun deviceProfile(): AutoProfile {
        cachedProfile?.let { return it }
        val now = System.currentTimeMillis()
        val snapshot = loadSnapshot()
        if (snapshot != null && CodecProfiler.isFresh(snapshot, fingerprint(), now)) {
            cachedSnapshot = snapshot
            cachedXml = XmlEvidence(
                snapshot.xmlScannedFiles, snapshot.xmlUnreadableFiles,
                snapshot.xmlAvs2Components, snapshot.xmlAvs2Files,
            )
            // Learn from playback since the probe without re-probing:
            // merge diary outcomes; if the decision changes, persist it
            // under the original probe date (retention not extended).
            val merged = mergeRuntime(
                RuntimeEvidence(
                    snapshot.multicastPictured, snapshot.multicastFailed,
                    snapshot.nativePictured, snapshot.fastestNativeMs,
                ),
                runtimeEvidence(EventLog.text()),
            )
            val profile = autoProfile(
                snapshot.isMtkMStarSoc, snapshot.avs2ComponentName, merged,
                XmlEvidence(
                    snapshot.xmlScannedFiles, snapshot.xmlUnreadableFiles,
                    snapshot.xmlAvs2Components, snapshot.xmlAvs2Files,
                ),
            )
            if (profile != snapshot.toAutoProfile() ||
                merged.multicastPictured != snapshot.multicastPictured ||
                merged.multicastFailed != snapshot.multicastFailed
            ) {
                val updated = profile.toSnapshot(
                    snapshot.isMtkMStarSoc, snapshot.avs2ComponentName, merged,
                    XmlEvidence(
                        snapshot.xmlScannedFiles, snapshot.xmlUnreadableFiles,
                        snapshot.xmlAvs2Components, snapshot.xmlAvs2Files,
                    ),
                    snapshot.probedAt,
                ).copy(supportsTunneling = snapshot.supportsTunneling)
                cachedSnapshot = updated
                saveSnapshot(updated)
            }
            return applyProfile(
                profile,
                "snapshot reused, age ${CodecProfiler.ageDays(snapshot, now)}d of 30d",
            )
        }
        return refreshProfile()
    }

    /** Full re-probe and snapshot rewrite (first ever channel, expired
     *  or firmware-changed snapshot, self-check page). */
    @Synchronized
    fun refreshProfile(): AutoProfile {
        val socHit = TvAvs.isMtkMStarSoc()
        val avs2Decoder = TvAvs.selectedDecoderName(TvAvs.Kind.AVS2)
        val runtime = mergeRuntime(
            // Runtime proof carries over a re-probe only under the same
            // firmware; an OTA gets a clean slate.
            loadSnapshot()?.takeIf { it.fingerprint == fingerprint() }?.let {
                RuntimeEvidence(it.multicastPictured, it.multicastFailed, it.nativePictured, it.fastestNativeMs)
            } ?: RuntimeEvidence(),
            runtimeEvidence(EventLog.text()),
        )
        val xml = deviceXmlEvidence()
        val profile = autoProfile(socHit, avs2Decoder, runtime, xml)
        val snapshot = profile.toSnapshot(
            socHit, avs2Decoder, runtime, xml, System.currentTimeMillis(),
        )
        cachedSnapshot = snapshot
        saveSnapshot(snapshot)
        return applyProfile(profile, "probed, snapshot saved for 30d")
    }

    /** Snapshot currently in force, for the self-check page. */
    fun snapshot(): DeviceCodecProfile? = cachedSnapshot ?: loadSnapshot()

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
        xml: XmlEvidence = XmlEvidence(),
        snapshotLabel: String? = null,
    ): List<String> {
        val avs2 = decoders["AVS2"]
        val out = mutableListOf<String>()
        out += "Route 1 - system player (native)"
        out += "  global native (DIYP mode): ${onOff(globalNative)}"
        out += "  MTK/MStar SoC (mtk-mstar-soc): ${if (socHit) "yes" else "no"}"
        socIdentity.forEach { out += "  $it" }
        out += if (globalNative && autoProfile(socHit, avs2, runtime, xml).multicastFirstFirmware)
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
        // Declaration layer vs registry layer: the two can disagree,
        // and only the registry decides what may be opened.
        if (xml.scannedFiles == 0) {
            out += "  firmware XML: no media_codecs*.xml readable" +
                (if (xml.unreadableFiles > 0) " (${xml.unreadableFiles} unreadable)" else "") +
                " (unknown; registry decides)"
        } else {
            out += "  firmware XML: scanned ${xml.scannedFiles} media_codecs*.xml" +
                if (xml.unreadableFiles > 0) " (${xml.unreadableFiles} unreadable)" else ""
            out += if (xml.avs2Declared)
                "  XML declares AVS2: ${xml.avs2Components.joinToString()} " +
                    "in ${xml.avs2Files.joinToString()}"
            else
                "  XML declares AVS2: no"
            out += when {
                xml.avs2Declared && avs2 == null ->
                    "  XML vs registry: declared but none registered for apps " +
                        "(filtered/private; system player only)"
                xml.avs2Declared ->
                    "  XML vs registry: declared and registered ($avs2)"
                avs2 == null ->
                    "  XML vs registry: no AVS2 declaration and none registered " +
                        "(AVS2 is firmware-private)"
                else ->
                    "  XML vs registry: no AVS2 declaration found, but $avs2 " +
                        "is registered (registry wins)"
            }
        }
        out += "Route 3 - link forms (proxy / unicast / stripping)"
        out += "  udpxy: ${udpProxy?.takeIf { it.isNotBlank() }?.let { "set (overrides local proxy)" } ?: "not set (built-in local proxy)"}"
        out += "  rtp2http unicast: original multicast restored when recognised"
        out += "  scrambled track: stripped locally after a native failure"
        val auto = autoProfile(socHit, avs2, runtime, xml)
        out += "Auto-applied by the player (no manual step)"
        out += "  multicast-first firmware: ${if (auto.multicastFirstFirmware) "yes" else "no"}" +
            if (auto.multicastProvenBad) " (revoked: multicast proved bad here)" else ""
        out += "  AVS2 system-player only: ${if (auto.avs2NativeOnly) "yes" else "no"}"
        out += "  named fallback usable: ${if (auto.namedFallbackUsable) "yes" else "no"}"
        out += "  evidence: ${auto.reason}"
        snapshotLabel?.let { out += "  snapshot: $it" }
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
        // The page shows the snapshot in force (first channel detected,
        // retained 30 days); opening it does not re-probe the registry
        // or XML tables. Diary outcomes still merge once per process.
        deviceProfile()
        val text = EventLog.text()
        val snap = snapshot()
        val now = System.currentTimeMillis()
        return lines(
            globalNative = globalNative,
            namedFallback = namedFallback,
            udpProxy = udpProxy,
            socHit = TvAvs.isMtkMStarSoc(),
            socIdentity = TvAvs.socIdentityLines(),
            decoders = TvAvs.Kind.entries.associate { it.label to TvAvs.selectedDecoderName(it) },
            recentEvents = recentRouteEvents(text),
            runtime = runtimeEvidence(text),
            xml = deviceXmlEvidence(),
            snapshotLabel = snap?.let {
                "probed ${CodecProfiler.ageDays(it, now)}d ago, retained 30d " +
                    "(firmware change re-probes); AVS2 route=${CodecProfiler.routeForAvs2(it)}, " +
                    "tunneling=${if (it.supportsTunneling) "declared" else "not declared"}"
            },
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
