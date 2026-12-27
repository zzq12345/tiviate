package app.tiviate.player

import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryPolicyTest {

    @Test
    fun backoffThenGivesUp() {
        val p = RetryPolicy()
        assertEquals(listOf(500L, 1_000L, 2_000L, 4_000L), (0..3).map { p.nextDelay(it) })
        assertNull(p.nextDelay(4))
    }
}

class PlaybackIssueTest {

    @Test
    fun classifiesHttpStatuses() {
        assertEquals(PlaybackIssue.ACCOUNT_BUSY, PlaybackIssue.classify(httpStatus = 458, errorCode = 0))
        assertEquals(PlaybackIssue.ACCOUNT_BUSY, PlaybackIssue.classify(httpStatus = 407, errorCode = 0))
        assertEquals(PlaybackIssue.ACCOUNT_BUSY, PlaybackIssue.classify(httpStatus = 429, errorCode = 0))
        // The owner's provider answers 400 for channels its upstream can't open (other channels play).
        assertEquals(PlaybackIssue.CHANNEL_UNAVAILABLE, PlaybackIssue.classify(httpStatus = 400, errorCode = 0))
        assertEquals(PlaybackIssue.CHANNEL_UNAVAILABLE, PlaybackIssue.classify(httpStatus = 404, errorCode = 0))
        assertEquals(PlaybackIssue.CHANNEL_UNAVAILABLE, PlaybackIssue.classify(httpStatus = 502, errorCode = 0))
        assertEquals(PlaybackIssue.ACCESS_DENIED, PlaybackIssue.classify(httpStatus = 401, errorCode = 0))
        assertEquals(PlaybackIssue.ACCESS_DENIED, PlaybackIssue.classify(httpStatus = 403, errorCode = 0))
    }

    @Test
    fun classifiesPlayerErrorCodes() {
        assertEquals(PlaybackIssue.NO_CONNECTION, PlaybackIssue.classify(null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertEquals(PlaybackIssue.NO_CONNECTION, PlaybackIssue.classify(null, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT))
        // Now News: a picture in the preview, then the decoder failed to initialise. That is a
        // transient refusal, not an undecodable format: it reconnects instead of the error card.
        assertEquals(PlaybackIssue.UNKNOWN, PlaybackIssue.classify(null, PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
        assertEquals(PlaybackIssue.UNKNOWN, PlaybackIssue.classify(null, PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED))
        assertEquals(PlaybackIssue.UNSUPPORTED_FORMAT, PlaybackIssue.classify(null, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
        assertEquals(PlaybackIssue.UNSUPPORTED_FORMAT, PlaybackIssue.classify(null, PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED))
        assertEquals(PlaybackIssue.UNKNOWN, PlaybackIssue.classify(null, PlaybackException.ERROR_CODE_UNSPECIFIED))
    }

    @Test
    fun onlyAccountBusyUsesTheLongWait() {
        assertTrue(PlaybackIssue.ACCOUNT_BUSY.longRetry)
        assertFalse(PlaybackIssue.CHANNEL_UNAVAILABLE.longRetry)
        val p = RetryPolicy.accountBusy()
        val delays = generateSequence(0) { it + 1 }.map { p.nextDelay(it) }.takeWhile { it != null }.toList().filterNotNull()
        assertTrue(delays.sum() in 80_000L..120_000L)
    }

    @Test
    fun everyIssueHasFriendlyCopy() {
        PlaybackIssue.entries.forEach { assertTrue(it.title.isNotBlank() && it.body.isNotBlank()) }
    }

    @Test
    fun drmSystemErrorRetriesThroughTheStagesThenStops() {
        // Phicomm N1 (Android 7) MPD: ERROR_CODE_DRM_SYSTEM_ERROR / CryptoException.
        // Fresh player, then one session, then one session at Widevine L3, then the card.
        val code = PlaybackException.ERROR_CODE_DRM_SYSTEM_ERROR
        assertEquals(1, drmRetryStage(code, spent = 0))
        assertEquals(2, drmRetryStage(code, spent = 1))
        assertEquals(3, drmRetryStage(code, spent = 2))
        assertNull(drmRetryStage(code, spent = 3))
        assertEquals(1, drmRetryStage(PlaybackException.ERROR_CODE_DRM_DEVICE_REVOKED, spent = 0))
        assertEquals(1, drmRetryStage(PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED, spent = 0))
        // Keys that do not match the content are not fixed by another session or level.
        assertNull(drmRetryStage(PlaybackException.ERROR_CODE_DRM_CONTENT_ERROR, spent = 0))
        assertNull(drmRetryStage(PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED, spent = 0))
        assertNull(drmRetryStage(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, spent = 0))
    }
}

/** Report #240: a decoder that stops showing frames while the sound (the clock) carries on. */
class FrozenPictureWatchTest {

    @Test
    fun framesThatStopWhileTheClockRunsAreFrozen() {
        val w = FrozenPictureWatch(limitMs = 6_000)
        assertFalse(w.onSample(0, playing = true, framesShown = 10, positionMs = 0))
        assertFalse(w.onSample(5_000, playing = true, framesShown = 10, positionMs = 5_000))
        assertTrue(w.onSample(6_000, playing = true, framesShown = 10, positionMs = 6_000))
    }

    @Test
    fun newFramesPauseOrAStoppedClockAreNot() {
        val w = FrozenPictureWatch(limitMs = 6_000)
        w.onSample(0, playing = true, framesShown = 10, positionMs = 0)
        assertFalse(w.onSample(7_000, playing = true, framesShown = 11, positionMs = 7_000)) // a new frame
        assertFalse(w.onSample(14_000, playing = false, framesShown = 11, positionMs = 7_000)) // paused
        w.onSample(20_000, playing = true, framesShown = 11, positionMs = 7_000)
        assertFalse(w.onSample(27_000, playing = true, framesShown = 11, positionMs = 7_500)) // the whole stream stalled: the watchdog's case
    }
}

class OutOfOrderWatchTest {
    @Test
    fun theDecoderOrderFromGitHub170IsCaught() {
        // Fields every 20 ms, delivered as [A, A+20, A+80, A+100, A+40, A+60] (the tablet's decoder in #170).
        val w = OutOfOrderWatch()
        var fired = 0
        for (g in 0 until 100) for (o in longArrayOf(0, 20, 80, 100, 40, 60)) if (w.onFrame((g * 120 + o) * 1_000L)) fired++
        assertEquals(1, fired) // once, not again and again
    }

    @Test
    fun picturesInOrderSeeksAndJumpsAreNot() {
        val w = OutOfOrderWatch()
        var us = 0L
        repeat(2_000) { i ->
            us += 40_000
            // A seek back of 10 s every 5 s, and a jump forward now and then: not the decoder's fault.
            if (i % 125 == 0) us -= 10_000_000
            if (i % 333 == 0) us += 30_000_000
            assertFalse(w.onFrame(us))
        }
    }

    @Test
    fun aFewStrayPicturesAreNot() {
        val w = OutOfOrderWatch()
        var us = 0L
        repeat(1_000) { i ->
            us += 40_000
            assertFalse(w.onFrame(if (i % 50 == 0) us - 80_000 else us)) // one stray picture every 2 s
        }
    }

    @Test
    fun aNewChannelStartsAfresh() {
        val w = OutOfOrderWatch(limit = 3)
        for (us in longArrayOf(0, 80_000, 40_000, 120_000, 100_000, 200_000)) w.onFrame(us)
        w.reset()
        assertFalse(w.onFrame(300_000))
        assertFalse(w.onFrame(260_000))
    }
}

class DroppedFrameWatchTest {
    @Test
    fun stutterWithDataBufferedTriggersOnce() {
        val w = DroppedFrameWatch()
        assertFalse(w.onSample(0, playing = true, dropped = 0, shown = 0, bufferedMs = 5_000))
        assertTrue(w.onSample(10_000, playing = true, dropped = 40, shown = 210, bufferedMs = 5_000))
        assertFalse(w.onSample(20_000, playing = true, dropped = 90, shown = 420, bufferedMs = 5_000))
    }

    @Test
    fun liveBufferStutterTriggers() {
        // Live channels sit near their 1.5 s start buffer; the old 3 s gate never fired live.
        val w = DroppedFrameWatch()
        assertFalse(w.onSample(0, playing = true, dropped = 0, shown = 0, bufferedMs = 1_500))
        assertTrue(w.onSample(10_000, playing = true, dropped = 40, shown = 210, bufferedMs = 1_500))
    }

    @Test
    fun lowBufferOrFewDropsDoNot() {
        val w = DroppedFrameWatch()
        w.onSample(0, playing = true, dropped = 0, shown = 0, bufferedMs = 5_000)
        assertFalse(w.onSample(10_000, playing = true, dropped = 40, shown = 210, bufferedMs = 500))
        val w2 = DroppedFrameWatch()
        w2.onSample(0, playing = true, dropped = 0, shown = 0, bufferedMs = 5_000)
        assertFalse(w2.onSample(10_000, playing = true, dropped = 5, shown = 245, bufferedMs = 5_000))
    }
}

class LowFrameRateWatchTest {
    @Test
    fun halfRateDeinterlaceTriggers() {
        val w = LowFrameRateWatch()
        assertFalse(w.onSample(0, playing = true, shown = 0, bufferedMs = 2_000, expectedFps = 50f))
        // 25 fps shown from a 50 fps stream for 6 s, data buffered: lips lag the sound.
        assertTrue(w.onSample(6_000, playing = true, shown = 150, bufferedMs = 2_000, expectedFps = 50f))
        assertFalse(w.onSample(12_000, playing = true, shown = 300, bufferedMs = 2_000, expectedFps = 50f))
    }

    @Test
    fun fullRateAndLowBufferDoNot() {
        val w = LowFrameRateWatch()
        w.onSample(0, playing = true, shown = 0, bufferedMs = 2_000, expectedFps = 50f)
        assertFalse(w.onSample(6_000, playing = true, shown = 295, bufferedMs = 2_000, expectedFps = 50f))
        val w2 = LowFrameRateWatch()
        w2.onSample(0, playing = true, shown = 0, bufferedMs = 2_000, expectedFps = 50f)
        assertFalse(w2.onSample(6_000, playing = true, shown = 100, bufferedMs = 300, expectedFps = 50f))
    }

    @Test
    fun scanTypeComesFromTheBitstreamNotTheShape() {
        // Crafted H.264 High-profile SPS, 1920 wide: frame_mbs_only_flag 0
        // (1080i, map height 33) vs 1 (1080p, map height 67). Same size and
        // either reported rate: only the SPS tells 50i from 50p/25p.
        val sps1080i = byteArrayOf(0x67, 0x64, 0x00, 0x28, 0xAC.toByte(), 0xE5.toByte(), 0x01, 0xE0.toByte(), 0x11, 0x18)
        val sps1080p = byteArrayOf(0x67, 0x64, 0x00, 0x28, 0xAC.toByte(), 0xE5.toByte(), 0x01, 0xE0.toByte(), 0x08, 0x9C.toByte())
        val pps = byteArrayOf(0x68, 0xEE.toByte(), 0x3C, 0x80.toByte())
        assertEquals(ScanType.INTERLACED, detectScanType("video/avc", null, null, listOf(sps1080i, pps)))
        assertEquals(ScanType.PROGRESSIVE, detectScanType("video/avc", null, null, listOf(sps1080p, pps)))
        // Annex-B start code in front of the SPS reads the same.
        assertEquals(
            ScanType.INTERLACED,
            detectScanType("video/avc", null, null, listOf(byteArrayOf(0, 0, 0, 1) + sps1080i)),
        )
        // No SPS: 1080-line at any rate is unknown, never a guess either way
        // (1080p50 must not tunnel, 1080i25 must not be called progressive).
        assertEquals(ScanType.UNKNOWN, detectScanType("video/avc", null, null, emptyList()))
        assertEquals(ScanType.UNKNOWN, detectScanType("video/avc", "HD", null, listOf(pps)))
        // HEVC SPS source flags: interlaced-only vs progressive-only vs neither.
        fun hevcSps(flags: Int) = byteArrayOf(0x42, 0x01, 0x01, 0x01, 0x60, 0, 0, flags.toByte())
        assertEquals(ScanType.INTERLACED, detectScanType("video/hevc", null, null, listOf(hevcSps(0x40))))
        assertEquals(ScanType.PROGRESSIVE, detectScanType("video/hevc", null, null, listOf(hevcSps(0x80))))
        assertEquals(ScanType.UNKNOWN, detectScanType("video/hevc", null, null, listOf(hevcSps(0))))
        // AVS+ sequence header progressive_sequence bit (profile/level, then the bit).
        // 1920x1080, frame rate code 6 (50 fps) after the progressive bit.
        fun avsHeader(progressive: Boolean) = byteArrayOf(
            0, 0, 1, 0xB0.toByte(), 0x20, 0x10,
            if (progressive) 0x8F.toByte() else 0x0F, 0x00, 0x21, 0xC2.toByte(), 0x49, 0xA0.toByte(),
        )
        assertEquals(ScanType.INTERLACED, detectScanType("video/avs", "AVS+", null, listOf(avsHeader(false))))
        assertEquals(ScanType.PROGRESSIVE, detectScanType("video/avs", "AVS+", null, listOf(avsHeader(true))))
        // MPEG-2 sequence extension progressive_sequence.
        assertEquals(
            ScanType.INTERLACED,
            detectScanType("video/mpeg2", null, null, listOf(byteArrayOf(0, 0, 1, 0xB5.toByte(), 0x14, 0x00))),
        )
        assertEquals(
            ScanType.PROGRESSIVE,
            detectScanType("video/mpeg2", null, null, listOf(byteArrayOf(0, 0, 1, 0xB5.toByte(), 0x14, 0x08))),
        )
        // Codecs with no interlaced coding, and an explicit scan label.
        assertEquals(ScanType.PROGRESSIVE, detectScanType("video/av01", null, null, emptyList()))
        assertEquals(ScanType.PROGRESSIVE, detectScanType(null, null, "vp09.00.10.08", emptyList()))
        assertEquals(ScanType.INTERLACED, detectScanType("video/avc", "1080i50", null, emptyList()))
        assertEquals(ScanType.PROGRESSIVE, detectScanType("video/avc", "720p50", null, emptyList()))
    }

    @Test
    fun scanVoteNeedsAccumulatedEvidenceBelowBitstreamStrength() {
        // idet-style tally: weak evidence alone is Undetermined and opens
        // nothing; accumulated weak evidence crosses the threshold.
        val labelOnly = ScanVote()
        labelOnly.setStatic(scanEvidence("video/avc", "1080i50", null, emptyList()))
        assertEquals(ScanType.UNKNOWN, labelOnly.verdict())
        labelOnly.setStatic(
            scanEvidence("video/avc", "1080i50", null, emptyList()) +
                listOfNotNull(fieldRateEvidence(1080, 50f)),
        )
        assertEquals(ScanType.INTERLACED, labelOnly.verdict())
        // Field rate alone never tunnels a 1080p50 channel; a frame-rate
        // report votes neither way (25p vs 1080i25 is Undetermined).
        val fieldOnly = ScanVote()
        fieldOnly.setStatic(listOfNotNull(fieldRateEvidence(1080, 50f)))
        assertEquals(ScanType.UNKNOWN, fieldOnly.verdict())
        assertNull(fieldRateEvidence(1080, 25f))
        assertNull(fieldRateEvidence(720, 50f))
        // Rescue signals accumulate: dropped alone waits, half-rate joins it.
        val rescue = ScanVote()
        rescue.add(ScanEvidenceSource.DROPPED, ScanType.INTERLACED)
        assertEquals(ScanType.UNKNOWN, rescue.verdict())
        rescue.add(ScanEvidenceSource.HALF_RATE, ScanType.INTERLACED)
        assertEquals(ScanType.INTERLACED, rescue.verdict())
        // Out-of-order fields are specific enough alone.
        val fields = ScanVote()
        fields.add(ScanEvidenceSource.OUT_OF_ORDER, ScanType.INTERLACED)
        assertEquals(ScanType.INTERLACED, fields.verdict())
        // Re-reading the same static evidence cannot inflate the score.
        val reread = ScanVote()
        repeat(10) { reread.setStatic(scanEvidence("video/avc", "1080i50", null, emptyList())) }
        assertEquals(35 to 0, reread.scores())
        // Bitstream and a contradicting label both vote; the flag wins and
        // the log line carries scores, share and who voted.
        val sps1080i = byteArrayOf(0x67, 0x64, 0x00, 0x28, 0xAC.toByte(), 0xE5.toByte(), 0x01, 0xE0.toByte(), 0x11, 0x18)
        val both = ScanVote()
        both.setStatic(scanEvidence("video/avc", "1080p50", null, listOf(sps1080i)))
        assertEquals(70 to 35, both.scores())
        assertEquals(ScanType.INTERLACED, both.verdict())
        assertTrue(both.describe().contains("interlaced 70 vs progressive 35"))
        assertTrue(both.describe().contains("bitstream=interlaced"))
        // A weak progressive label cannot unlearn tunneling on its own.
        val weakProgressive = ScanVote()
        weakProgressive.setStatic(scanEvidence("video/avc", "1080p50", null, emptyList()))
        assertEquals(ScanType.UNKNOWN, weakProgressive.verdict())
    }

    @Test
    fun scanVoteReversalNeedsMoreThanTheFirstDecision() {
        // Behaviour outvotes a lying progressive flag, but only over the
        // reversal bar once this tune acted on the flag: no oscillation.
        val vote = ScanVote()
        vote.setStatic(scanEvidence("video/av01", null, null, emptyList()))
        assertEquals(ScanType.PROGRESSIVE, vote.verdict())
        vote.add(ScanEvidenceSource.OUT_OF_ORDER, ScanType.INTERLACED)
        // 60 vs 70: the flag still stands, acted or not.
        assertEquals(ScanType.PROGRESSIVE, vote.verdict(ScanType.PROGRESSIVE))
        vote.add(ScanEvidenceSource.DROPPED, ScanType.INTERLACED)
        // 90 vs 70 crosses the reversal threshold and margin.
        assertEquals(ScanType.INTERLACED, vote.verdict(ScanType.PROGRESSIVE))
        // Alternating static evidence under the bar keeps the incumbent.
        val flip = ScanVote()
        flip.setStatic(scanEvidence("video/avc", "1080i50", null, emptyList()) +
            listOfNotNull(fieldRateEvidence(1080, 50f)))
        assertEquals(ScanType.INTERLACED, flip.verdict())
        flip.setStatic(scanEvidence("video/av01", null, null, emptyList()))
        assertEquals(ScanType.INTERLACED, flip.verdict(ScanType.INTERLACED))
        assertEquals(ScanType.PROGRESSIVE, flip.verdict())
    }

    @Test
    fun interlacedFrameRateReportsAreJudgedAtFieldRate() {
        assertEquals(50f, expectedShownFps(ScanType.INTERLACED, 25f))
        assertEquals(59.94f, expectedShownFps(ScanType.INTERLACED, 29.97f), 0.01f)
        // Already field rate, progressive and unknown keep the stated rate.
        assertEquals(50f, expectedShownFps(ScanType.INTERLACED, 50f))
        assertEquals(25f, expectedShownFps(ScanType.PROGRESSIVE, 25f))
        assertEquals(50f, expectedShownFps(ScanType.UNKNOWN, 50f))
    }
}

class TuneBudgetTest {
    @Test
    fun fallbackPathsAndTimeAreBounded() {
        val b = TuneFallbackBudget()
        b.reset(1_000)
        assertTrue(b.trySpend(2_000)); assertTrue(b.trySpend(3_000)); assertTrue(b.trySpend(4_000))
        assertFalse(b.trySpend(5_000)) // fourth serial path: over budget
        b.reset(10_000)
        assertFalse(b.trySpend(22_001)) // past the 12 s tune budget
        assertTrue(b.trySpend(22_000))
    }

    @Test
    fun firstTuneStuckLimitIsStaged() {
        assertEquals(8_000L, stuckLimitMs(20, fastStart = true))
        assertEquals(5_000L, stuckLimitMs(5, fastStart = true))
        assertEquals(20_000L, stuckLimitMs(20, fastStart = false))
    }
}

class LearnedRouteTest {
    @Test
    fun linkFormsClassify() {
        assertEquals(LinkForm.HTTP, linkForm("https://host/live.m3u8"))
        assertEquals(LinkForm.HTTP, linkForm("http://host/live.ts"))
        assertEquals(LinkForm.MULTICAST, linkForm("rtp://239.0.0.1:1234"))
        assertEquals(LinkForm.MULTICAST, linkForm("udp://239.0.0.1:1234"))
        assertEquals(LinkForm.RTSP, linkForm("rtsp://host/live"))
        assertEquals(LinkForm.OTHER, linkForm("stalker://portal/1"))
    }

    @Test
    fun learnedRoutesRoundTripBothHalves() {
        val routes = mapOf(
            "pl:chan|1" to LearnedRoute(LinkForm.MULTICAST, RouteEngine.NATIVE),
            "chan2" to LearnedRoute(LinkForm.HTTP, RouteEngine.MEDIA3),
            "chan3" to LearnedRoute(LinkForm.HTTP, RouteEngine.MEDIA3, pictured = false),
        )
        val encoded = encodeLearnedRoutes(routes)
        assertEquals(routes - "chan3", decodeLearnedRoutes(encoded))
        assertEquals(mapOf("chan3" to routes["chan3"]), decodeFailedRoutes(encoded))
        assertTrue(decodeLearnedRoutes(setOf("junk", "http|bogus|1|chan")).isEmpty())
        assertTrue(decodeFailedRoutes(setOf("junk", "http|bogus|0|chan")).isEmpty())
    }

    @Test
    fun bidirectionalVerdictsLatestSameComboWins() {
        val pictured = LearnedRoute(LinkForm.HTTP, RouteEngine.MEDIA3)
        val dead = LearnedRoute(LinkForm.HTTP, RouteEngine.MEDIA3, pictured = false)
        val deadNative = LearnedRoute(LinkForm.MULTICAST, RouteEngine.NATIVE, pictured = false)
        var v = RouteVerdicts().withVerdict("c", pictured)
        v = v.withVerdict("c", deadNative) // other combo: success stands
        assertEquals(pictured, v.success["c"]); assertEquals(deadNative, v.failed["c"])
        v = v.withVerdict("c", dead) // same combo dies: success cleared
        assertNull(v.success["c"]); assertEquals(dead, v.failed["c"])
        v = v.withVerdict("c", pictured) // same combo pictures again: failure cleared
        assertEquals(pictured, v.success["c"]); assertNull(v.failed["c"])
        // Ordering: pictured form first, neutral next, dead form last.
        assertEquals(0, routeScore(LinkForm.HTTP, pictured, deadNative))
        assertEquals(1, routeScore(LinkForm.RTSP, pictured, deadNative))
        assertEquals(2, routeScore(LinkForm.MULTICAST, pictured, deadNative))
        // Busy/denied/DRM never demote a combination.
        assertFalse(failureWorthLearning(PlaybackIssue.ACCOUNT_BUSY))
        assertFalse(failureWorthLearning(PlaybackIssue.ACCESS_DENIED))
        assertFalse(failureWorthLearning(PlaybackIssue.DRM_REFUSED))
        assertTrue(failureWorthLearning(PlaybackIssue.NO_CONNECTION))
        assertTrue(failureWorthLearning(PlaybackIssue.CHANNEL_UNAVAILABLE))
    }

    @Test
    fun silentBudgetIsFiniteAndResets() {
        val b = SilentBudget(maxRounds = 3)
        assertTrue(b.trySpend()); assertTrue(b.trySpend()); assertTrue(b.trySpend())
        assertFalse(b.trySpend())
        b.reset()
        assertTrue(b.trySpend())
    }

    @Test
    fun shortProbeOnlyUnlearnedWithNextLine() {
        // Unlearned + next line waiting: 5 s probe, then switch lines.
        assertEquals(5_000L, firstFrameLimitMs(20, fastStart = true, hasNextLine = true, learnedPictured = false))
        // Learned pictured combination: full staged 8 s, no probe.
        assertEquals(8_000L, firstFrameLimitMs(20, fastStart = true, hasNextLine = true, learnedPictured = true))
        // No next line: staged 8 s (same-line reconnect schedule follows).
        assertEquals(8_000L, firstFrameLimitMs(20, fastStart = true, hasNextLine = false, learnedPictured = false))
        // Played/DASH/DRM/archive/VOD (fastStart false): viewer's setting, rebuffer watchdog.
        assertEquals(20_000L, firstFrameLimitMs(20, fastStart = false, hasNextLine = true, learnedPictured = false))
        // A viewer setting under the probe cap still wins.
        assertEquals(3_000L, firstFrameLimitMs(3, fastStart = true, hasNextLine = true, learnedPictured = false))
    }

    @Test
    fun switchLineOnlyLiveFirstTuneWithCandidate() {
        assertTrue(switchLineOnStall(played = false, isDash = false, hasDrm = false, isArchive = false, isVod = false, hasNextLine = true))
        assertFalse(switchLineOnStall(played = true, isDash = false, hasDrm = false, isArchive = false, isVod = false, hasNextLine = true))
        assertFalse(switchLineOnStall(played = false, isDash = true, hasDrm = false, isArchive = false, isVod = false, hasNextLine = true))
        assertFalse(switchLineOnStall(played = false, isDash = false, hasDrm = true, isArchive = false, isVod = false, hasNextLine = true))
        assertFalse(switchLineOnStall(played = false, isDash = false, hasDrm = false, isArchive = true, isVod = false, hasNextLine = true))
        assertFalse(switchLineOnStall(played = false, isDash = false, hasDrm = false, isArchive = false, isVod = true, hasNextLine = true))
        assertFalse(switchLineOnStall(played = false, isDash = false, hasDrm = false, isArchive = false, isVod = false, hasNextLine = false))
    }
}

class StallWatchdogTest {

    @Test
    fun bufferingOver20sTriggers() {
        val w = StallWatchdog()
        assertFalse(w.onSample(0, isPlaying = false, isBuffering = true, positionMs = 0))
        assertFalse(w.onSample(19_999, isPlaying = false, isBuffering = true, positionMs = 0))
        assertTrue(w.onSample(20_000, isPlaying = false, isBuffering = true, positionMs = 0))
    }

    /** Reddit (azione1992): "Restart a channel stuck loading after" 5 s restarts it after 5 s. */
    @Test
    fun theStuckTimeFollowsTheSetting() {
        val w = StallWatchdog().apply { bufferingLimitMs = 5_000 }
        assertFalse(w.onSample(0, isPlaying = false, isBuffering = true, positionMs = 0))
        assertFalse(w.onSample(4_999, isPlaying = false, isBuffering = true, positionMs = 0))
        assertTrue(w.onSample(5_000, isPlaying = false, isBuffering = true, positionMs = 0))
    }

    @Test
    fun frozenPositionOver10sWhilePlayingTriggers() {
        val w = StallWatchdog()
        assertFalse(w.onSample(0, isPlaying = true, isBuffering = false, positionMs = 5_000))
        assertFalse(w.onSample(9_000, isPlaying = true, isBuffering = false, positionMs = 5_000))
        assertTrue(w.onSample(10_000, isPlaying = true, isBuffering = false, positionMs = 5_000))
    }

    @Test
    fun advancingPositionNeverTriggers() {
        val w = StallWatchdog()
        for (t in 0..60_000 step 1_000) assertFalse(w.onSample(t.toLong(), isPlaying = true, isBuffering = false, positionMs = t.toLong()))
    }

    @Test
    fun pausedNeverTriggers() {
        val w = StallWatchdog()
        for (t in 0..60_000 step 1_000) assertFalse(w.onSample(t.toLong(), isPlaying = false, isBuffering = false, positionMs = 42))
    }

    @Test
    fun resetClearsTimers() {
        val w = StallWatchdog()
        w.onSample(0, isPlaying = false, isBuffering = true, positionMs = 0)
        w.reset()
        assertFalse(w.onSample(20_000, isPlaying = false, isBuffering = true, positionMs = 0))
    }

    @Test
    fun triggeringRestartsTheClock() {
        val w = StallWatchdog()
        w.onSample(0, isPlaying = false, isBuffering = true, positionMs = 0)
        assertTrue(w.onSample(20_000, isPlaying = false, isBuffering = true, positionMs = 0))
        assertFalse(w.onSample(21_000, isPlaying = false, isBuffering = true, positionMs = 0))
    }
}

class StreamTypeTest {

    @Test
    fun mimeFromUrlExtension() {
        assertEquals(MimeTypes.APPLICATION_M3U8, StreamType.mimeFromUrl("https://h/live/u/p/6775.m3u8"))
        assertEquals(MimeTypes.APPLICATION_M3U8, StreamType.mimeFromUrl("https://h/index.M3U8?token=abc"))
        assertEquals(MimeTypes.APPLICATION_MPD, StreamType.mimeFromUrl("https://h/manifest.mpd"))
        assertNull(StreamType.mimeFromUrl("http://h/live/u/p/1.ts"))
        assertNull(StreamType.mimeFromUrl("http://h/stream"))
        // FLV is named only on the TV build, whose extractor reads it; the phone build is unchanged.
        assertNull(StreamType.mimeFromUrl("http://h/live/channel.flv"))
        assertEquals("video/x-flv", StreamType.mimeFromUrl("http://h/live/channel.FLV?token=x", tv = true))
    }

    /** DASH keeps the previous behaviour however the link was named; other links are untouched. */
    @Test
    fun dashLinksHoweverNamed() {
        assertTrue(StreamType.isDash("https://h/manifest.mpd"))
        assertTrue(StreamType.isDash("https://h/MANIFEST.MPD?token=x"))
        assertTrue(StreamType.isDash("https://h/live/1234", manifestMime = MimeTypes.APPLICATION_MPD))
        assertTrue(StreamType.isDash("https://h/live/1234", forcedMime = MimeTypes.APPLICATION_MPD))
        assertFalse(StreamType.isDash("https://h/index.m3u8"))
        assertFalse(StreamType.isDash("http://h/live/u/p/1.ts"))
        assertFalse(StreamType.isDash("https://h/live/1234", manifestMime = MimeTypes.APPLICATION_M3U8))
        // The link's own container beats the playlist's stated type: a YouTube live .m3u8
        // listed with manifest_type=mpd is HLS, not DASH (the DASH parser died on it as
        // Manifest Malformed); a .mpd link is DASH whatever the playlist states.
        assertFalse(StreamType.isDash("https://h/playlist/index.m3u8", manifestMime = MimeTypes.APPLICATION_MPD))
        assertTrue(StreamType.isDash("https://h/manifest.mpd", manifestMime = MimeTypes.APPLICATION_M3U8))
        assertEquals(
            MimeTypes.APPLICATION_M3U8,
            StreamType.resolveMime("https://h/playlist/index.m3u8", manifestMime = MimeTypes.APPLICATION_MPD),
        )
        assertEquals(
            StreamType.FLV_MIME,
            StreamType.resolveMime("http://h/live.flv", manifestMime = MimeTypes.APPLICATION_M3U8, tv = true),
        )
        // An extensionless resolver still takes the playlist's word, and a retry's forced
        // type beats both.
        assertEquals(
            MimeTypes.APPLICATION_MPD,
            StreamType.resolveMime("https://h/live/1234", manifestMime = MimeTypes.APPLICATION_MPD),
        )
        assertEquals(
            MimeTypes.APPLICATION_M3U8,
            StreamType.resolveMime("https://h/live/1234", forcedMime = MimeTypes.APPLICATION_M3U8, manifestMime = MimeTypes.APPLICATION_MPD),
        )
    }

    /** Report #234: live links are opened with no length; files keep theirs for seeking. */
    @Test
    fun liveLinksHaveNoLengthToBelieve() {
        assertTrue(StreamType.lengthIsMadeUp("http://h:8080/u/p/1203"))
        assertTrue(StreamType.lengthIsMadeUp("http://h/live/u/p/1203.ts?token=a.mp4"))
        assertTrue(StreamType.lengthIsMadeUp("https://h/index.m3u8"))
        assertTrue(StreamType.lengthIsMadeUp("stalker://5/live?cmd=ffrt%20http://x/ch/1"))
        assertFalse(StreamType.lengthIsMadeUp("http://h/movie/u/p/77.MKV"))
        assertFalse(StreamType.lengthIsMadeUp("https://h/films/a.mp4?sig=1"))
        assertFalse(StreamType.lengthIsMadeUp("file:///data/user/0/app.tiviate/files/rec/1.ts"))
        assertFalse(StreamType.lengthIsMadeUp("content://media/external/video/5"))
    }

    /** Film containers and local links take the fast-start thresholds; live/DASH links do not. */
    @Test
    fun fileContainersAndLocalLinks() {
        assertTrue(StreamType.isFileContainer("http://h/movie/u/p/77.MKV"))
        assertTrue(StreamType.isFileContainer("https://h/films/a.mp4?sig=1"))
        assertTrue(StreamType.isFileContainer("smb://nas/share/film.webm"))
        assertFalse(StreamType.isFileContainer("http://h/live/u/p/1.ts"))
        assertFalse(StreamType.isFileContainer("https://h/manifest.mpd"))
        assertFalse(StreamType.isFileContainer("stalker://5/vod?cmd=ffmpeg%20http://x/film"))
        assertTrue(StreamType.isLocalLink("file:///data/rec/1.ts"))
        assertTrue(StreamType.isLocalLink("content://media/external/video/5"))
        assertTrue(StreamType.isLocalLink("smb://nas/share/rec.mkv"))
        assertFalse(StreamType.isLocalLink("http://h/movie/u/p/77.mkv"))
    }

    /** A .php resolver names no container; FLV stated in the query or mid-path still counts (TV). */
    @Test
    fun flvResolverLinks() {
        assertNull(StreamType.mimeFromUrl("http://h/fenghuangshow.php?id=fhzw", tv = true))
        assertEquals("video/x-flv", StreamType.mimeFromUrl("http://h/play.php?id=1&type=flv", tv = true))
        assertEquals("video/x-flv", StreamType.mimeFromUrl("http://h/live.flv?token=x", tv = true))
        assertNull(StreamType.mimeFromUrl("http://h/play.php?id=1&type=flv"))
        assertTrue(StreamType.looksLikeFlv(byteArrayOf('F'.code.toByte(), 'L'.code.toByte(), 'V'.code.toByte(), 1)))
        assertFalse(StreamType.looksLikeFlv("#EXTM3U".toByteArray()))
        assertTrue(StreamType.responseIsFlv("video/x-flv; charset=binary", "http://h/play.php?id=1"))
        assertTrue(StreamType.responseIsFlv("application/octet-stream", "https://cdn/live/0701.flv?tx=1"))
        assertFalse(StreamType.responseIsFlv("application/vnd.apple.mpegurl", "http://h/index.m3u8"))
    }

    @Test
    fun looksLikeHlsChecksPlaylistHeader() {
        assertTrue(StreamType.looksLikeHls("﻿#EXTM3U\n#EXT-X-VERSION:4".toByteArray()))
        assertTrue(StreamType.looksLikeHls("  #EXTM3U".toByteArray()))
        assertFalse(StreamType.looksLikeHls(byteArrayOf(0x47, 0x40, 0x11, 0x10)))
    }
}

class ReconnectorTest {

    private val scheduled = mutableListOf<Long>()
    private var gaveUp: PlaybackIssue? = null
    private val r = Reconnector(
        watchdog = StallWatchdog(bufferingLimitMs = 20_000),
        schedule = { delay, _ -> scheduled += delay },
        giveUp = { issue, _ -> gaveUp = issue },
    )

    /** Feeds one buffering sample per second, firing each scheduled reconnect as the engine would. */
    private fun bufferFor(seconds: Int, startMs: Long = 0) {
        var pendingUntil: Long? = null
        for (s in 0..seconds) {
            val now = startMs + s * 1_000L
            if (pendingUntil != null && now >= pendingUntil) {
                pendingUntil = null
                r.onStarted()
            }
            val before = scheduled.size
            r.onSample(now, isPlaying = false, isBuffering = true, positionMs = 0)
            if (scheduled.size > before) pendingUntil = now + scheduled.last()
        }
    }

    @Test
    fun aStreamThatNeverSendsDataEndsInTheErrorCard() {
        bufferFor(seconds = 300)
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L), scheduled)
        assertEquals(PlaybackIssue.NO_CONNECTION, gaveUp)
    }

    @Test
    fun errorsAndStallsShareOneBudget() {
        repeat(4) { r.onIssue(PlaybackIssue.NO_CONNECTION, null); r.onStarted() }
        bufferFor(seconds = 25) // one stall: the fifth and last reconnect
        assertNull(gaveUp)
        r.onIssue(PlaybackIssue.NO_CONNECTION, null)
        assertEquals(PlaybackIssue.NO_CONNECTION, gaveUp)
    }

    @Test
    fun playingAgainRestoresTheFullBudget() {
        repeat(5) { r.onIssue(PlaybackIssue.NO_CONNECTION, null); r.onStarted() }
        r.onPlaying()
        r.onIssue(PlaybackIssue.NO_CONNECTION, null)
        assertNull(gaveUp)
        assertEquals(1_000L, scheduled.last())
    }

    /** TOX3 report (#70, "playback often freezes"): a playing channel answered "not found" for a while and was given up after two tries. */
    @Test
    fun aChannelThatWasPlayingGetsTheFullBudgetWhenTheServerSaysNotFound() {
        repeat(5) { r.onIssue(PlaybackIssue.CHANNEL_UNAVAILABLE, null, played = true); r.onStarted() }
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L), scheduled)
        assertNull(gaveUp)
        r.onIssue(PlaybackIssue.CHANNEL_UNAVAILABLE, null, played = true)
        assertEquals(PlaybackIssue.CHANNEL_UNAVAILABLE, gaveUp)
    }

    @Test
    fun aChannelThatNeverPlayedStillGivesUpSoonWhenNotFound() {
        repeat(2) { r.onIssue(PlaybackIssue.CHANNEL_UNAVAILABLE, null); r.onStarted() }
        r.onIssue(PlaybackIssue.CHANNEL_UNAVAILABLE, null)
        assertEquals(listOf(1_000L, 3_000L), scheduled)
        assertEquals(PlaybackIssue.CHANNEL_UNAVAILABLE, gaveUp)
    }

    @Test
    fun aStandInLinkGivesUpAtItsFirstFailureUntilItHasPlayed() {
        r.quick = true
        r.onIssue(PlaybackIssue.NO_CONNECTION, null)
        assertEquals(PlaybackIssue.NO_CONNECTION, gaveUp)
        assertEquals("no reconnect for a copy that never played", emptyList<Long>(), scheduled)

        gaveUp = null
        r.quick = true
        r.onPlaying()
        r.onIssue(PlaybackIssue.NO_CONNECTION, null)
        assertNull("once it has played it gets the normal budget", gaveUp)
        assertEquals(listOf(1_000L), scheduled)

        r.quick = true
        r.reset()
        assertFalse(r.quick)
    }
}

class FormatFallbackTest {

    @Test
    fun tsAndHlsLinksSwapKeepingTheQuery() {
        assertEquals("http://h/live/u/p/42.m3u8", StreamFallback.otherFormat("http://h/live/u/p/42.ts"))
        assertEquals("http://h/live/u/p/42.ts", StreamFallback.otherFormat("http://h/live/u/p/42.m3u8"))
        assertEquals("http://h/a/42.m3u8?token=x", StreamFallback.otherFormat("http://h/a/42.ts?token=x"))
        assertNull("no known extension", StreamFallback.otherFormat("http://h/play/42"))
        assertNull(StreamFallback.otherFormat("http://h/movie.mp4"))
        // A signed manifest has no .ts twin: swapping only manufactures a masking 404.
        assertNull(StreamFallback.otherFormat("https://manifest.googlevideo.com/api/manifest/hls_variant/expire/1/id/x/playlist/index.m3u8"))
        assertNull(StreamFallback.otherFormat("https://h/index.m3u8?signature=abc"))
    }

    @Test
    fun httpsLinkToPlainHttpPortRetriesOverHttp() {
        assertEquals("http://h:8484/live/1.flv?token=x", StreamFallback.plainHttp("https://h:8484/live/1.flv?token=x"))
        assertNull(StreamFallback.plainHttp("http://h/live/1.flv"))
        assertTrue(StreamFallback.tlsFailed(RuntimeException(javax.net.ssl.SSLHandshakeException("wrong version"))))
        assertFalse(StreamFallback.tlsFailed(RuntimeException(java.io.IOException("reset"))))
    }

    @Test
    fun exoPlayerLibAgentRetriesPlain() {
        // Fengshows' FLV dispatcher answers an ExoPlayerLib agent with a download page.
        assertEquals(
            "Tiviate/0.9.17-tv (Linux; Android 7.1.2)",
            StreamFallback.plainAgent("Tiviate/0.9.17-tv (Linux; Android 7.1.2) ExoPlayerLib/1.11.1"),
        )
        assertEquals("okhttp/4.12.0", StreamFallback.plainAgent("ExoPlayerLib/1.11.1"))
        assertNull(StreamFallback.plainAgent("okhttp/4.12.0"))
    }

    @Test
    fun onlyFormatProblemsTryTheOtherFormatAndOnlyOnce() {
        assertTrue(StreamFallback.worthTrying(PlaybackIssue.CHANNEL_UNAVAILABLE, alreadyTried = false))
        assertTrue(StreamFallback.worthTrying(PlaybackIssue.UNSUPPORTED_FORMAT, alreadyTried = false))
        assertTrue(StreamFallback.worthTrying(PlaybackIssue.UNKNOWN, alreadyTried = false))
        assertFalse("once per channel", StreamFallback.worthTrying(PlaybackIssue.CHANNEL_UNAVAILABLE, alreadyTried = true))
        assertFalse(StreamFallback.worthTrying(PlaybackIssue.ACCOUNT_BUSY, alreadyTried = false))
        assertFalse(StreamFallback.worthTrying(PlaybackIssue.ACCESS_DENIED, alreadyTried = false))
        assertFalse(StreamFallback.worthTrying(PlaybackIssue.NO_CONNECTION, alreadyTried = false))
    }

    /** GitHub #31: an archive's next form can be on another server, so a "denied" from the first says nothing about it. */
    @Test
    fun anArchivesNextFormIsTriedWhateverTheFirstAnswered() {
        assertTrue(StreamFallback.nextFormWorthTrying(PlaybackIssue.ACCESS_DENIED))
        assertTrue(StreamFallback.nextFormWorthTrying(PlaybackIssue.NO_CONNECTION))
        assertTrue(StreamFallback.nextFormWorthTrying(PlaybackIssue.CHANNEL_UNAVAILABLE))
        assertTrue(StreamFallback.nextFormWorthTrying(PlaybackIssue.UNKNOWN))
        assertFalse("a busy account stays busy", StreamFallback.nextFormWorthTrying(PlaybackIssue.ACCOUNT_BUSY))
    }
}

/** Android 7, Now Finance: picture playing, sound decoder fed, nothing rendered, no error. */
class SilentAudioWatchTest {

    @Test
    fun fedButSilentSoundTriggersOnce() {
        val w = SilentAudioWatch()
        assertFalse(w.onSample(0, playing = true, videoShown = 100, audioQueued = 50, audioRendered = 0))
        assertFalse(w.onSample(1_000, playing = true, videoShown = 150, audioQueued = 90, audioRendered = 0))
        assertTrue(w.onSample(7_000, playing = true, videoShown = 450, audioQueued = 330, audioRendered = 0))
        assertFalse("once per episode", w.onSample(14_000, playing = true, videoShown = 800, audioQueued = 600, audioRendered = 0))
    }

    @Test
    fun renderingSoundNeverTriggers() {
        val w = SilentAudioWatch()
        assertFalse(w.onSample(0, playing = true, videoShown = 100, audioQueued = 50, audioRendered = 40))
        assertFalse(w.onSample(7_000, playing = true, videoShown = 450, audioQueued = 330, audioRendered = 320))
        assertFalse(w.onSample(14_000, playing = true, videoShown = 800, audioQueued = 600, audioRendered = 590))
    }

    @Test
    fun bufferingOrFrozenPictureNeverTriggers() {
        val w = SilentAudioWatch()
        assertFalse(w.onSample(0, playing = false, videoShown = 100, audioQueued = 50, audioRendered = 0))
        assertFalse(w.onSample(7_000, playing = false, videoShown = 100, audioQueued = 90, audioRendered = 0))
        val frozen = SilentAudioWatch()
        assertFalse(frozen.onSample(0, playing = true, videoShown = 100, audioQueued = 50, audioRendered = 0))
        assertFalse(frozen.onSample(7_000, playing = true, videoShown = 100, audioQueued = 330, audioRendered = 0))
    }
}

class AudioGuardPickTest {

    private fun track(mime: String, channels: Int, language: String? = "yue", supported: Boolean = true, selected: Boolean = false) =
        AudioTrackChoice(mime, channels, language, supported, selected)

    /** Now News: four sound tracks, the 4-channel one selected and silent; a stereo AAC sits unused. */
    @Test
    fun quadSelectedSwitchesToStereoAacSameLanguage() {
        val tracks = listOf(
            track(MimeTypes.AUDIO_AAC, 4, selected = true),
            track(MimeTypes.AUDIO_AAC, 2, language = "cmn"),
            track(MimeTypes.AUDIO_AAC, 2),
            track(MimeTypes.AUDIO_E_AC3, 6),
        )
        assertEquals(2, audioGuardPick(tracks))
    }

    @Test
    fun unsupportedSelectedSwitchesToStereo() {
        val tracks = listOf(
            track(MimeTypes.AUDIO_AAC, 2, supported = false, selected = true),
            track(MimeTypes.AUDIO_AAC, 2, language = "aaa"),
        )
        assertEquals(1, audioGuardPick(tracks))
    }

    @Test
    fun ac4SelectedSwitchesToStereo() {
        val tracks = listOf(
            track(MimeTypes.AUDIO_AC4, 6, selected = true),
            track(MimeTypes.AUDIO_AAC, 2),
        )
        assertEquals(1, audioGuardPick(tracks))
    }

    @Test
    fun nothingSelectedPicksSupportedStereo() {
        val tracks = listOf(
            track(MimeTypes.AUDIO_E_AC3, 6),
            track(MimeTypes.AUDIO_AAC, 2),
        )
        assertEquals(1, audioGuardPick(tracks))
    }

    @Test
    fun normalSelectionsAreUntouched() {
        assertNull(audioGuardPick(listOf(track(MimeTypes.AUDIO_AAC, 2, selected = true), track(MimeTypes.AUDIO_E_AC3, 6))))
        assertNull(audioGuardPick(listOf(track(MimeTypes.AUDIO_E_AC3, 6, selected = true), track(MimeTypes.AUDIO_AAC, 2))))
        // No stereo alternative: keep the quad track rather than silence.
        assertNull(audioGuardPick(listOf(track(MimeTypes.AUDIO_AAC, 4, selected = true), track(MimeTypes.AUDIO_E_AC3, 6))))
        // An unsupported stereo track is not a rescue.
        assertNull(audioGuardPick(listOf(track(MimeTypes.AUDIO_AAC, 4, selected = true), track(MimeTypes.AUDIO_AAC, 2, supported = false))))
    }
}
