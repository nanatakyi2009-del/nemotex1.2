package com.nemotex.app.data.call

import com.nemotex.app.data.remote.IceCandidateDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IceNegotiationTrackerTest {
    private val tracker = IceNegotiationTracker()

    @Test
    fun delayedOldGenerationLocalCandidateKeepsOldIdentity() {
        val oldSdp = "v=0\na=ice-ufrag:oldfrag\n"
        val newSdp = "v=0\na=ice-ufrag:newfrag\n"
        tracker.onLocalDescription(oldSdp, "rid-1", 1L)
        tracker.onLocalDescription(newSdp, "rid-2", 2L)
        val oldCandidate = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:1 1 UDP 1 1.1.1.1 1 typ host ufrag oldfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        val newCandidate = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:2 1 UDP 1 2.2.2.2 2 typ host ufrag newfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertEquals("rid-1", oldCandidate.restartId)
        assertEquals(1L, oldCandidate.generation)
        assertEquals("rid-2", newCandidate.restartId)
        assertEquals(2L, newCandidate.generation)
    }

    @Test
    fun candidateArrivingBeforeMatchingRemoteDescriptionIsQueued() {
        tracker.beginRemoteNegotiation("rid-1", 1L)
        val candidate = IceCandidateDto(candidate = "c", sdpMid = "0", sdpMLineIndex = 0, restartId = "rid-1", generation = 1L)
        assertEquals(IceNegotiationTracker.RemoteCandidateResult.QUEUED, tracker.addRemoteCandidate(candidate))
    }

    @Test
    fun candidateArrivingAfterRemoteDescriptionInstallationIsApplied() {
        tracker.beginRemoteNegotiation("rid-1", 1L)
        tracker.onRemoteDescriptionInstalled("rid-1", 1L)
        val candidate = IceCandidateDto(candidate = "c", sdpMid = "0", sdpMLineIndex = 0, restartId = "rid-1", generation = 1L)
        assertEquals(IceNegotiationTracker.RemoteCandidateResult.APPLY_NOW, tracker.addRemoteCandidate(candidate))
    }

    @Test
    fun candidateFromWrongRestartIdIsIgnored() {
        tracker.beginRemoteNegotiation("rid-1", 1L)
        val candidate = IceCandidateDto(candidate = "c", sdpMid = "0", sdpMLineIndex = 0, restartId = "rid-2", generation = 1L)
        assertEquals(IceNegotiationTracker.RemoteCandidateResult.IGNORED, tracker.addRemoteCandidate(candidate))
    }

    @Test
    fun candidateFromWrongGenerationIsIgnored() {
        tracker.beginRemoteNegotiation("rid-1", 1L)
        val candidate = IceCandidateDto(candidate = "c", sdpMid = "0", sdpMLineIndex = 0, restartId = "rid-1", generation = 2L)
        assertEquals(IceNegotiationTracker.RemoteCandidateResult.IGNORED, tracker.addRemoteCandidate(candidate))
    }

    @Test
    fun duplicateCandidatesAreDeduped() {
        tracker.beginRemoteNegotiation("rid-1", 1L)
        val candidate = IceCandidateDto(candidate = "c", sdpMid = "0", sdpMLineIndex = 0, restartId = "rid-1", generation = 1L)
        assertEquals(IceNegotiationTracker.RemoteCandidateResult.QUEUED, tracker.addRemoteCandidate(candidate))
        assertEquals(IceNegotiationTracker.RemoteCandidateResult.DUPLICATE, tracker.addRemoteCandidate(candidate))
    }

    @Test
    fun queuedCandidatesFlushOnInstalledRemoteDescription() {
        tracker.beginRemoteNegotiation("rid-1", 1L)
        val candidate = IceCandidateDto(candidate = "c", sdpMid = "0", sdpMLineIndex = 0, restartId = "rid-1", generation = 1L)
        tracker.addRemoteCandidate(candidate)
        val flushed = tracker.onRemoteDescriptionInstalled("rid-1", 1L)
        assertEquals(listOf(candidate), flushed)
    }

    @Test
    fun remoteDescriptionFailureDoesNotApplyQueuedCandidates() {
        tracker.beginRemoteNegotiation("rid-1", 1L)
        val candidate = IceCandidateDto(candidate = "c", sdpMid = "0", sdpMLineIndex = 0, restartId = "rid-1", generation = 1L)
        tracker.addRemoteCandidate(candidate)
        tracker.onRemoteDescriptionFailed("rid-1", 1L)
        // After failure, a later install returns nothing for the failed negotiation.
        assertTrue(tracker.onRemoteDescriptionInstalled("rid-1", 1L).isEmpty())
    }

    @Test
    fun delayedOldGenerationCandidateWithoutUfragIsNotMislabeled() {
        val oldSdp = "v=0\na=ice-ufrag:oldfrag\n"
        val newSdp = "v=0\na=ice-ufrag:newfrag\n"
        tracker.onLocalDescription(oldSdp, "rid-1", 1L)
        tracker.onLocalDescription(newSdp, "rid-2", 2L)
        // Old candidate arrives late and has no ufrag: it must not inherit rid-2.
        val oldCandidate = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:1 1 UDP 1 1.1.1.1 1 typ host", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertNull(oldCandidate.restartId)
        assertNull(oldCandidate.generation)
    }

    @Test
    fun newCandidateArrivingBeforeLocalDescriptionIsRegisteredIsNotMislabeled() {
        val oldSdp = "v=0\na=ice-ufrag:oldfrag\n"
        tracker.onLocalDescription(oldSdp, "rid-1", 1L)
        // New candidate arrives before its own local description is registered.
        val candidate = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:2 1 UDP 1 2.2.2.2 2 typ host ufrag newfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertNull(candidate.restartId)
        assertNull(candidate.generation)
        // Registering the new description later maps its ufrag for future candidates.
        val newSdp = "v=0\na=ice-ufrag:newfrag\n"
        tracker.onLocalDescription(newSdp, "rid-2", 2L)
        val later = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:3 1 UDP 1 3.3.3.3 3 typ host ufrag newfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertEquals("rid-2", later.restartId)
        assertEquals(2L, later.generation)
    }

    @Test
    fun candidatesWithValidOldAndNewUfragsKeepTheirIdentity() {
        val oldSdp = "v=0\na=ice-ufrag:oldfrag\n"
        val newSdp = "v=0\na=ice-ufrag:newfrag\n"
        tracker.onLocalDescription(oldSdp, "rid-1", 1L)
        tracker.onLocalDescription(newSdp, "rid-2", 2L)
        val oldCandidate = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:1 1 UDP 1 1.1.1.1 1 typ host ufrag oldfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        val newCandidate = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:2 1 UDP 1 2.2.2.2 2 typ host ufrag newfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertEquals("rid-1", oldCandidate.restartId)
        assertEquals(1L, oldCandidate.generation)
        assertEquals("rid-2", newCandidate.restartId)
        assertEquals(2L, newCandidate.generation)
    }

    @Test
    fun unknownOrMissingUfragDuringActiveRestartIsNotAssigned() {
        val restartSdp = "v=0\na=ice-ufrag:restartfrag\n"
        tracker.onLocalDescription(restartSdp, "rid-9", 9L)
        tracker.beginRemoteNegotiation("rid-9", 9L)
        val missing = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:1 1 UDP 1 1.1.1.1 1 typ host", sdpMid = "0", sdpMLineIndex = 0),
        )
        val unknown = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:2 1 UDP 1 2.2.2.2 2 typ host ufrag nope", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertNull(missing.restartId)
        assertNull(missing.generation)
        assertNull(unknown.restartId)
        assertNull(unknown.generation)
    }

    @Test
    fun initialCallCandidatesWithoutRestartMetadataStayUntagged() {
        val initialSdp = "v=0\na=ice-ufrag:initialfrag\n"
        tracker.onLocalDescription(initialSdp, null, null)
        val candidate = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:1 1 UDP 1 1.1.1.1 1 typ host ufrag initialfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertNull(candidate.restartId)
        assertNull(candidate.generation)
        // Candidate with no ufrag also stays untagged.
        val noUfrag = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:2 1 UDP 1 2.2.2.2 2 typ host", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertNull(noUfrag.restartId)
        assertNull(noUfrag.generation)
    }

    @Test
    fun outOfOrderCallbacksDoNotCrossGenerations() {
        val oldSdp = "v=0\na=ice-ufrag:oldfrag\n"
        val newSdp = "v=0\na=ice-ufrag:newfrag\n"
        // Register in normal order.
        tracker.onLocalDescription(oldSdp, "rid-1", 1L)
        tracker.onLocalDescription(newSdp, "rid-2", 2L)
        // Delayed old candidate arrives after the new description is registered.
        val delayedOld = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:1 1 UDP 1 1.1.1.1 1 typ host ufrag oldfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertEquals("rid-1", delayedOld.restartId)
        assertEquals(1L, delayedOld.generation)
        // Candidate without ufrag that arrives late is not promoted to rid-2.
        val unknown = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:9 1 UDP 1 9.9.9.9 9 typ host", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertNull(unknown.restartId)
        assertNull(unknown.generation)
    }
}
