package com.nemotex.app.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationSupportTest {
    private val conversationId = "123e4567-e89b-42d3-a456-426614174000"

    @Test
    fun runtimePermissionIsNeededOnlyOnAndroid13AndNewer() {
        assertFalse(NotificationPermission.requiresRuntimePermission(32))
        assertTrue(NotificationPermission.requiresRuntimePermission(33))
        assertTrue(NotificationPermission.requiresRuntimePermission(36))

        assertFalse(NotificationPermission.needsRequest(32, granted = false))
        assertFalse(NotificationPermission.needsRequest(33, granted = true))
        assertTrue(NotificationPermission.needsRequest(33, granted = false))
        assertTrue(NotificationPermission.needsRequest(36, granted = false))
    }

    @Test
    fun notificationConversationIdIsValidatedBeforeUse() {
        assertEquals(conversationId, NotificationTap.validConversationId(conversationId))
        assertEquals(
            conversationId,
            NotificationTap.validConversationId("  ${conversationId.uppercase()}  "),
        )
        assertNull(NotificationTap.validConversationId(null))
        assertNull(NotificationTap.validConversationId(""))
        assertNull(NotificationTap.validConversationId("not-a-uuid"))
        assertNull(NotificationTap.validConversationId("../../chat"))
        assertNull(NotificationTap.validConversationId("${conversationId}0"))
        assertNull(NotificationTap.validConversationId("123e4567-e89b-42d3-a456-42661417400g"))
    }

    @Test
    fun pendingTargetKeepsOnlyAValidConversationUntilConsumed() {
        val target = PendingNotificationTarget()

        target.onNotificationOpened("bad-id")
        assertNull(target.id.value)

        target.onNotificationOpened(conversationId)
        assertEquals(conversationId, target.id.value)

        val next = "123e4567-e89b-42d3-a456-426614174001"
        target.onNotificationOpened(next)
        assertEquals(next, target.id.value)

        target.consume()
        assertNull(target.id.value)
    }

    @Test
    fun visibleConversationSuppressesOnlyItsOwnNotification() {
        ConversationVisibility.clear()
        ConversationVisibility.onConversationVisible(conversationId)

        assertTrue(ConversationVisibility.isVisible(conversationId))
        assertFalse(ConversationVisibility.isVisible("123e4567-e89b-42d3-a456-426614174001"))
        assertFalse(ConversationVisibility.isVisible(null))

        // Another chat cannot clear the visible one; its own hide does.
        ConversationVisibility.onConversationHidden("123e4567-e89b-42d3-a456-426614174001")
        assertTrue(ConversationVisibility.isVisible(conversationId))
        ConversationVisibility.onConversationHidden(conversationId)
        assertFalse(ConversationVisibility.isVisible(conversationId))

        ConversationVisibility.onConversationVisible(conversationId)
        ConversationVisibility.clear()
        assertFalse(ConversationVisibility.isVisible(conversationId))
    }
}
