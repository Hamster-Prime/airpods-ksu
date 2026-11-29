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
    fun adaptiveStrengthAppliesWithoutEchoAndAcceptsSubsequentHardwareReport() = runTest {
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

        // Firmware often applies 0x09/0x2E silently without echoing back.
        assertTrue(engine.sendSettingCommand(AapCommand.SetAdaptiveAncStrength(80)))
        assertEquals(80, engine.state.value.adaptiveAncStrength)
        advanceTimeBy(25L)
        runCurrent()
        // Must not retry, must not emit timeout rejection, and must preserve 80.
        assertEquals(1, sent.size)
        assertEquals(80, engine.state.value.adaptiveAncStrength)
        assertTrue(feedbackEvents.none { it is AapSessionFeedback.CommandRejected })

        // Consecutive button/slider updates also succeed immediately without blocking.
        assertTrue(engine.sendSettingCommand(AapCommand.SetAdaptiveAncStrength(100)))
        assertEquals(100, engine.state.value.adaptiveAncStrength)
        assertEquals(2, sent.size)

        // If hardware later reports a value, it overrides cleanly.
        engine.onFrameReceived(AapCodec.parseFrame(hex("04 00 04 00 09 00 2E 3C 00 00 00"))!!)
        assertEquals(60, engine.state.value.adaptiveAncStrength)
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
