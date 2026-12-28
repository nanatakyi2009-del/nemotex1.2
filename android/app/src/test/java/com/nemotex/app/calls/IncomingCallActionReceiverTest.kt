package com.nemotex.app.calls

import android.content.Intent
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IncomingCallActionReceiverTest {
    @After
    fun clearBridge() {
        CallServiceBridge.acceptCall = null
        CallServiceBridge.declineCall = null
        CallServiceBridge.endCall = null
    }

    @Test
    fun onReceiveReturnsBeforeTheAsyncActionFinishes() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = AtomicBoolean(false)
        CallServiceBridge.acceptCall = { callId ->
            assertEquals("call-1", callId)
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
            finished.set(true)
        }
        val intent = Intent(RuntimeEnvironment.getApplication(), IncomingCallActionReceiver::class.java).apply {
            action = IncomingCallActionReceiver.ACTION_ACCEPT
            putExtra(IncomingCallActionReceiver.EXTRA_CALL_ID, "call-1")
        }

        IncomingCallActionReceiver().onReceive(RuntimeEnvironment.getApplication(), intent)

        // The receiver hands work to a coroutine, so onReceive returns first.
        assertTrue(started.await(5, TimeUnit.SECONDS))
        assertFalse(finished.get())
        release.countDown()

        val deadline = System.currentTimeMillis() + 5_000
        while (!finished.get() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("The async action did not finish", finished.get())
    }

    @Test
    fun onReceiveDoesNotCrashWhenTheBridgeThrows() {
        val finished = AtomicBoolean(false)
        CallServiceBridge.declineCall = {
            try {
                throw IllegalStateException("network failure")
            } finally {
                finished.set(true)
            }
        }
        val intent = Intent(RuntimeEnvironment.getApplication(), IncomingCallActionReceiver::class.java).apply {
            action = IncomingCallActionReceiver.ACTION_DECLINE
            putExtra(IncomingCallActionReceiver.EXTRA_CALL_ID, "call-2")
        }

        IncomingCallActionReceiver().onReceive(RuntimeEnvironment.getApplication(), intent)

        val deadline = System.currentTimeMillis() + 5_000
        while (!finished.get() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue(finished.get())
    }

    @Test
    fun dispatchAwaitsColdStartDeclineAndIgnoresUnknownActions() = runBlocking {
        val seen = AtomicReference<String?>(null)
        CallServiceBridge.declineCall = { callId ->
            kotlinx.coroutines.delay(20)
            seen.set(callId)
        }

        assertTrue(IncomingCallActionReceiver.dispatch(IncomingCallActionReceiver.ACTION_DECLINE, "call-3"))
        assertEquals("call-3", seen.get())
        assertFalse(IncomingCallActionReceiver.dispatch("unknown", "call-3"))
        assertFalse(IncomingCallActionReceiver.dispatch(IncomingCallActionReceiver.ACTION_ACCEPT, "  "))
    }

    @Test
    fun pendingResultFinishesWhenTheActionTakesUnusuallyLong() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        CallServiceBridge.acceptCall = {
            started.countDown()
            // Simulates a slow recovery request that outlives the broadcast.
            release.await(5, TimeUnit.SECONDS)
        }
        val finished = AtomicBoolean(false)

        IncomingCallActionReceiver().handleAction(
            action = IncomingCallActionReceiver.ACTION_ACCEPT,
            callId = "call-slow",
            finishAction = { finished.set(true) },
            timeoutMs = 100,
        )

        assertTrue("The async action did not start", started.await(5, TimeUnit.SECONDS))
        val deadline = System.currentTimeMillis() + 5_000
        while (!finished.get() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue("The pending result must finish even when the action is slow", finished.get())
        release.countDown()
    }

    @Test
    fun unsupportedActionDoesNothing() {
        val called = AtomicBoolean(false)
        CallServiceBridge.acceptCall = { called.set(true) }
        val intent = Intent(RuntimeEnvironment.getApplication(), IncomingCallActionReceiver::class.java).apply {
            action = "other.action"
            putExtra(IncomingCallActionReceiver.EXTRA_CALL_ID, "call-4")
        }

        IncomingCallActionReceiver().onReceive(RuntimeEnvironment.getApplication(), intent)

        Thread.sleep(50)
        assertFalse(called.get())
    }
}
