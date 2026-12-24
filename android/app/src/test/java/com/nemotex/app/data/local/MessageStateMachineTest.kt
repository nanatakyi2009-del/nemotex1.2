package com.nemotex.app.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageStateMachineTest {

    @Test
    fun `happy path goes pending to sending to sent to delivered to read`() {
        var status = MessageStatus.PENDING
        status = MessageStateMachine.transition(status, MessageStatus.SENDING)
        status = MessageStateMachine.transition(status, MessageStatus.SENT)
        status = MessageStateMachine.transition(status, MessageStatus.DELIVERED)
        status = MessageStateMachine.transition(status, MessageStatus.READ)
        assertEquals(MessageStatus.READ, status)
    }

    @Test
    fun `sent message can be read directly when receipts are disabled`() {
        assertEquals(
            MessageStatus.READ,
            MessageStateMachine.transition(MessageStatus.SENT, MessageStatus.READ),
        )
    }

    @Test
    fun `failure is allowed while pending or sending and retry goes back to sending`() {
        assertTrue(MessageStateMachine.canTransition(MessageStatus.PENDING, MessageStatus.FAILED))
        assertTrue(MessageStateMachine.canTransition(MessageStatus.SENDING, MessageStatus.FAILED))
        assertEquals(
            MessageStatus.SENDING,
            MessageStateMachine.transition(MessageStatus.FAILED, MessageStatus.SENDING),
        )
        assertTrue(MessageStateMachine.isRetryable(MessageStatus.FAILED))
        assertFalse(MessageStateMachine.isRetryable(MessageStatus.SENT))
    }

    @Test
    fun `confirmed states never move backwards`() {
        assertFalse(MessageStateMachine.canTransition(MessageStatus.READ, MessageStatus.PENDING))
        assertFalse(MessageStateMachine.canTransition(MessageStatus.DELIVERED, MessageStatus.SENT))
        assertFalse(MessageStateMachine.canTransition(MessageStatus.SENT, MessageStatus.PENDING))
        assertFalse(MessageStateMachine.canTransition(MessageStatus.SENT, MessageStatus.FAILED))
    }

    @Test(expected = IllegalStateException::class)
    fun `transition throws on an illegal change`() {
        MessageStateMachine.transition(MessageStatus.READ, MessageStatus.SENDING)
    }

    @Test
    fun `queued check covers only unconfirmed states`() {
        assertTrue(MessageStateMachine.isQueued(MessageStatus.PENDING))
        assertTrue(MessageStateMachine.isQueued(MessageStatus.SENDING))
        assertTrue(MessageStateMachine.isQueued(MessageStatus.FAILED))
        assertFalse(MessageStateMachine.isQueued(MessageStatus.SENT))
        assertFalse(MessageStateMachine.isQueued(MessageStatus.DELIVERED))
        assertFalse(MessageStateMachine.isQueued(MessageStatus.READ))
    }
}
