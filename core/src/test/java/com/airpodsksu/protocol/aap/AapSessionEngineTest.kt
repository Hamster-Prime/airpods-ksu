package com.airpodsksu.protocol.aap

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AapSessionEngineTest {

    private fun hex(s: String): ByteArray =
        s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun noiseControlRequiresHardwareConfirmationAndRetriesBeforeRollback() = runTest {
        val sent = mutableListOf<ByteArray>()
        val engine = AapSessionEngine(verificationTimeoutMs = 1000L)
        engine.start(backgroundScope) { sent.add(it) }
        engine.onHandshakeSent()

        // Ready + NoiseControl(OFF) + EarDetection(IN_EAR)
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 04 00 01 04 01 50 02 01"))!!)
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 0D 01 00 00 00"))!!)
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 1A 07 00 00 00"))!!)
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 06 00 00 00"))!!)

        assertEquals(ConnectionState.READY, engine.state.value.connectionState)
        assertEquals(NoiseControlMode.OFF, engine.state.value.confirmedNoiseControl)

        // Switch to ANC: enters pending state, does NOT pretend confirmed yet
        assertTrue(engine.requestNoiseControl(NoiseControlMode.ANC))
        assertEquals(NoiseControlMode.ANC, engine.state.value.pendingNoiseControl)
        assertEquals(NoiseControlMode.OFF, engine.state.value.confirmedNoiseControl)
        runCurrent()
        assertEquals(1, sent.size)

        // Hardware echoes ANC -> confirmed!
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 0D 02 00 00 00"))!!)
        assertNull(engine.state.value.pendingNoiseControl)
        assertEquals(NoiseControlMode.ANC, engine.state.value.confirmedNoiseControl)

        // Now request TRANSPARENCY but hardware never confirms -> retries once then rejects
        val feedbackEvents = mutableListOf<AapSessionFeedback>()
        val job = launch(StandardTestDispatcher(testScheduler)) {
            engine.feedback.collect { feedbackEvents.add(it) }
        }
        runCurrent()

        assertTrue(engine.requestNoiseControl(NoiseControlMode.TRANSPARENCY))
        runCurrent()
        assertEquals(2, sent.size)
        advanceTimeBy(1001L)
        runCurrent()
        // Retried once
        assertEquals(3, sent.size)
        advanceTimeBy(1001L)
        runCurrent()

        assertNull(engine.state.value.pendingNoiseControl)
        assertEquals(NoiseControlMode.ANC, engine.state.value.confirmedNoiseControl)
        assertTrue(feedbackEvents.any { it is AapSessionFeedback.CommandRejected })
        job.cancel()
    }

    @Test
    fun newerNoiseRequestSupersedesOlderOneImmediatelyAndOnlyLatestNeedsConfirmation() = runTest {
        val sent = mutableListOf<ByteArray>()
        val feedback = mutableListOf<AapSessionFeedback>()
        val engine = AapSessionEngine(verificationTimeoutMs = 1000L)
        val fb = launch(StandardTestDispatcher(testScheduler)) { engine.feedback.collect { feedback += it } }
        runCurrent()
        engine.start(backgroundScope) { sent.add(it) }
        engine.onHandshakeSent()
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 0D 01 00 00 00"))!!)
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 1A 07 00 00 00"))!!)
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 06 00 00 00"))!!)

        // ANC reached the wire, but its reply has not arrived. Transparency starts right away.
        assertTrue(engine.requestNoiseControl(NoiseControlMode.ANC))
        runCurrent()
        assertTrue(engine.requestNoiseControl(NoiseControlMode.TRANSPARENCY))
        runCurrent()
        assertEquals(2, sent.size)
        assertEquals(NoiseControlMode.TRANSPARENCY, engine.state.value.pendingNoiseControl)

        // The superseded ANC echo is not a confirmation of the latest request.
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 0D 02 00 00 00"))!!)
        assertEquals(NoiseControlMode.TRANSPARENCY, engine.state.value.pendingNoiseControl)
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 0D 03 00 00 00"))!!)
        assertNull(engine.state.value.pendingNoiseControl)
        assertEquals(NoiseControlMode.TRANSPARENCY, engine.state.value.confirmedNoiseControl)

        // ANC's retries were cancelled when it was superseded: no further writes, no error.
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(2, sent.size)
        assertTrue(feedback.none { it is AapSessionFeedback.CommandRejected })
        fb.cancel()
    }

    @Test
    fun rapidReversalCannotUseCachedStateOrAMatchingPacketBeforeWriteAsAnAck() = runTest {
        val sent = mutableListOf<NoiseControlMode>()
        val feedback = mutableListOf<AapSessionFeedback>()
        val engine = AapSessionEngine(verificationTimeoutMs = 10)
        backgroundScope.launch { engine.feedback.collect { feedback += it } }
        engine.start(backgroundScope) { sent += NoiseControlMode.fromWire(it[7].toInt())!! }
        engine.onHandshakeSent()
        val off = AapCodec.parseFrame(hex("04 00 04 00 09 00 0D 01 00 00 00"))!!
        engine.onFrameReceived(off)

        // The two taps arrive before the first write gets its turn; ANC must not leak out.
        engine.requestNoiseControl(NoiseControlMode.ANC)
        engine.requestNoiseControl(NoiseControlMode.OFF)
        engine.onFrameReceived(off)
        runCurrent()
        assertEquals(listOf(NoiseControlMode.OFF), sent)
        assertEquals(NoiseControlMode.OFF, engine.state.value.pendingNoiseControl)
        advanceTimeBy(21)
        runCurrent()
        assertEquals(listOf(NoiseControlMode.OFF, NoiseControlMode.OFF), sent)
        assertNull(engine.state.value.pendingNoiseControl)
        assertTrue(feedback.none { it is AapSessionFeedback.ModeConfirmed })
        assertEquals(1, feedback.filterIsInstance<AapSessionFeedback.CommandRejected>().size)
    }

    @Test
    fun matchingReportDuringWriteCannotCompleteOrCancelAnUnfinishedWrite() = runTest {
        val engine = AapSessionEngine(verificationTimeoutMs = 10)
        val finishWrite = kotlinx.coroutines.CompletableDeferred<Unit>()
        val anc = AapCodec.parseFrame(hex("04 00 04 00 09 00 0D 02 00 00 00"))!!
        engine.start(backgroundScope) {
            engine.onFrameReceived(anc)
            finishWrite.await()
        }
        engine.onHandshakeSent()
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 0D 01 00 00 00"))!!)
        engine.requestNoiseControl(NoiseControlMode.ANC)
        runCurrent()
        assertEquals(NoiseControlMode.ANC, engine.state.value.pendingNoiseControl)
        finishWrite.complete(Unit)
        runCurrent()
        assertNull(engine.state.value.pendingNoiseControl)
        assertEquals(NoiseControlMode.ANC, engine.state.value.confirmedNoiseControl)
    }

    @Test
    fun replacingAnInFlightSenderCancelsItAndDoesNotWaitForItsTimeout() = runTest {
        val sent = mutableListOf<NoiseControlMode>()
        val engine = AapSessionEngine(verificationTimeoutMs = 10)
        engine.start(backgroundScope, "old-device") {
            val mode = NoiseControlMode.fromWire(it[7].toInt())!!
            if (mode == NoiseControlMode.ANC) kotlinx.coroutines.awaitCancellation()
            sent += mode
        }
        engine.onHandshakeSent()
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 0D 01 00 00 00"))!!)
        assertFalse(engine.sendSettingCommand(AapCommand.SetNoiseControl(NoiseControlMode.ANC), "other-device"))
        assertTrue(engine.requestNoiseControl(NoiseControlMode.ANC))
        runCurrent()
        assertTrue(engine.requestNoiseControl(NoiseControlMode.TRANSPARENCY))
        runCurrent()
        assertEquals(listOf(NoiseControlMode.TRANSPARENCY), sent)
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 0D 03 00 00 00"))!!)
        advanceTimeBy(100)
        runCurrent()
        assertEquals(1, sent.size)
        assertNull(engine.state.value.pendingNoiseControl)
    }

    @Test
    fun unconfirmedLatestRequestFallsBackToLastConfirmedModeAndAsksToRetry() = runTest {
        val feedback = mutableListOf<AapSessionFeedback>()
        val engine = AapSessionEngine(verificationTimeoutMs = 1000L)
        val fb = launch(StandardTestDispatcher(testScheduler)) { engine.feedback.collect { feedback += it } }
        runCurrent()
        engine.start(backgroundScope) {}
        engine.onHandshakeSent()
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 0D 02 00 00 00"))!!)
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 1A 07 00 00 00"))!!)
        assertTrue(engine.requestNoiseControl(NoiseControlMode.TRANSPARENCY))
        advanceTimeBy(2_001L)
        runCurrent()
        assertNull(engine.state.value.pendingNoiseControl)
        assertEquals(NoiseControlMode.ANC, engine.state.value.confirmedNoiseControl)
        val rejected = feedback.filterIsInstance<AapSessionFeedback.CommandRejected>().single()
        assertTrue("降噪" in rejected.reasonZh && "请重试" in rejected.reasonZh)
        fb.cancel()
    }

    @Test
    fun blocksSwitchWhenPodsNotWorn() = runTest {
        val sent = mutableListOf<ByteArray>()
        val engine = AapSessionEngine(verificationTimeoutMs = 500L)
        engine.start(backgroundScope) { sent.add(it) }
        engine.onHandshakeSent()
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 04 00 01 04 01 50 02 01"))!!)
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 0D 01 00 00 00"))!!)
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 1A 07 00 00 00"))!!)
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 06 00 02 02"))!!) // both in case

        val fb = launch(StandardTestDispatcher(testScheduler)) {
            val first = engine.feedback.first()
            assertEquals(AapSessionFeedback.NotWorn, first)
        }
        runCurrent()

        assertFalse(engine.requestNoiseControl(NoiseControlMode.ANC))
        assertTrue(sent.isEmpty())
        fb.join()
    }

    @Test
    fun latestSliderValueMustBeReportedOrRevertsToTheLastHardwareReading() = runTest {
        val sent = mutableListOf<ByteArray>()
        val feedbackEvents = mutableListOf<AapSessionFeedback>()
        val engine = AapSessionEngine(verificationTimeoutMs = 10L)
        val fbJob = launch(StandardTestDispatcher(testScheduler)) {
            engine.feedback.collect { feedbackEvents += it }
        }
        runCurrent()
        engine.start(backgroundScope) { sent += it }
        engine.onHandshakeSent()
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 04 00 01 04 01 50 02 01"))!!)
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 0D 02 00 00 00"))!!)
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 1A 0F 00 00 00"))!!)
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 2E 32 00 00 00"))!!)
        assertEquals(50, engine.state.value.adaptiveAncStrength)

        assertTrue(engine.sendSettingCommand(AapCommand.SetAdaptiveAncStrength(80)))
        assertEquals(80, engine.state.value.pending<AapCommand.SetAdaptiveAncStrength>()?.level)
        assertEquals(50, engine.state.value.adaptiveAncStrength)
        advanceTimeBy(25L)
        runCurrent()
        assertEquals(2, sent.size)
        assertEquals(50, engine.state.value.adaptiveAncStrength)
        assertNull(engine.state.value.pending<AapCommand.SetAdaptiveAncStrength>())
        assertEquals(1, feedbackEvents.filterIsInstance<AapSessionFeedback.CommandRejected>().size)

        // Consecutive button/slider updates also succeed immediately without blocking.
        assertTrue(engine.sendSettingCommand(AapCommand.SetAdaptiveAncStrength(100)))
        runCurrent()
        assertEquals(3, sent.size)

        // If hardware later reports a value, it overrides cleanly.
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 2E 3C 00 00 00"))!!)
        assertEquals(60, engine.state.value.adaptiveAncStrength)
        assertNotNull(engine.state.value.pending<AapCommand.SetAdaptiveAncStrength>())
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 2E 64 00 00 00"))!!)
        assertEquals(100, engine.state.value.adaptiveAncStrength)
        assertNull(engine.state.value.pending<AapCommand.SetAdaptiveAncStrength>())
        fbJob.cancel()
    }

    @Test
    fun lostAcknowledgmentDoesNotHideModeOrInventAllowOffSupport() = runTest {
        val engine = AapSessionEngine(verificationTimeoutMs = 10)
        engine.start(backgroundScope) {}
        engine.onHandshakeSent()
        fun frame(s: String) = engine.onFrameReceived(AapCodec.parseFrame(hex(s))!!)
        frame("04 00 04 00 09 00 1A 0F 00 00 00")
        frame("04 00 04 00 09 00 0D 02 00 00 00")
        for (mode in listOf(NoiseControlMode.OFF, NoiseControlMode.ADAPTIVE)) {
            assertTrue(engine.requestNoiseControl(mode))
            advanceTimeBy(21)
            runCurrent()
            assertNull(engine.state.value.pendingNoiseControl)
            assertEquals(NoiseControlMode.ANC, engine.state.value.confirmedNoiseControl)
            assertTrue(mode in engine.state.value.capabilities.availableNoiseControlModes)
            assertFalse(engine.state.value.capabilities.allowOffOptionKnown)
        }
    }

    @Test
    fun malformedAndValidSensitiveRepliesAreNeverHexDumped() = runTest {
        val engine = AapSessionEngine()
        val received = mutableListOf<ProtocolLogEntry>()
        backgroundScope.launch { engine.logs.collect { received += it } }
        runCurrent()
        engine.start(backgroundScope) {}
        engine.onHandshakeSent()
        val fakeKey = "DA".repeat(16)
        for (frame in listOf(
            hex("04 00 04 00 31 00 01 01 00 10 00 $fakeKey"),
            hex("04 00 04 00 31 00 DD EE"),
            hex("04 00 04 00 1D 00 DD EE"),
            hex("04 00 04 00 1D 00") + "SECRET\u0000X\u0000Y\u0000SERIAL\u0000".toByteArray(),
        )) engine.onFrameReceived(AapCodec.parseFrame(frame)!!)
        runCurrent()
        val rx = received.filter { it.direction == "RX" }
        assertEquals(4, rx.size)
        assertTrue(rx.all { it.hex.isEmpty() && "SECRET" !in it.summary && "SERIAL" !in it.summary })
    }
}
