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
        val oldSdp = "v=0\\na=ice-ufrag:oldfrag\\n"
        val newSdp = "v=0\\na=ice-ufrag:newfrag\\n"
        tracker.onLocalDescription(oldSdp, "rid-1", 1L)
        tracker.onLocalDescription(newSdp, "rid-2", 2L)
        val oldCandidate = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:1 1 UDP 1 1.1.1.1 1 typ host ufrag oldfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        val newCandidate = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:2 1 UDP 1 2.2.2.2 2 typ host ufrag newfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertEquals("rid-1", oldCandidate!!.restartId)
        assertEquals(1L, oldCandidate.generation)
        assertEquals("rid-2", newCandidate!!.restartId)
        assertEquals(2L, newCandidate.generation)
    }

    @Test
    fun candidateArrivingBeforeMatchingRegistrationIsBufferedAndFlushed() {
        val newSdp = "v=0\\na=ice-ufrag:newfrag\\n"
        val candidate = IceCandidateDto(candidate = "candidate:2 1 UDP 1 2.2.2.2 2 typ host ufrag newfrag", sdpMid = "0", sdpMLineIndex = 0)
        // Arrives before its local description is registered.
        assertNull(tracker.tagLocalCandidate(candidate))
        // Registration flushes it with the correct identity.
        val flushed = tracker.onLocalDescription(newSdp, "rid-2", 2L)
        assertEquals(1, flushed.size)
        assertEquals("candidate:2 1 UDP 1 2.2.2.2 2 typ host ufrag newfrag", flushed[0].candidate)
        assertEquals("rid-2", flushed[0].restartId)
        assertEquals(2L, flushed[0].generation)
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
        assertTrue(tracker.onRemoteDescriptionInstalled("rid-1", 1L).isEmpty())
    }

    @Test
    fun delayedOldGenerationCandidateWithoutUfragIsNotMislabeled() {
        val oldSdp = "v=0\\na=ice-ufrag:oldfrag\\n"
        val newSdp = "v=0\\na=ice-ufrag:newfrag\\n"
        tracker.onLocalDescription(oldSdp, "rid-1", 1L)
        tracker.onLocalDescription(newSdp, "rid-2", 2L)
        val oldCandidate = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:1 1 UDP 1 1.1.1.1 1 typ host", sdpMid = "0", sdpMLineIndex = 0),
        )
        // Untagged candidate is still returned (no ufrag), but never rid-2.
        assertEquals(null, oldCandidate!!.restartId)
        assertEquals(null, oldCandidate.generation)
    }

    @Test
    fun newCandidateArrivingBeforeLocalDescriptionIsRegisteredIsNotMislabeled() {
        val oldSdp = "v=0\\na=ice-ufrag:oldfrag\\n"
        tracker.onLocalDescription(oldSdp, "rid-1", 1L)
        val buffered = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:2 1 UDP 1 2.2.2.2 2 typ host ufrag newfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertNull(buffered)
        val newSdp = "v=0\\na=ice-ufrag:newfrag\\n"
        val flushed = tracker.onLocalDescription(newSdp, "rid-2", 2L)
        assertEquals(1, flushed.size)
        assertEquals("rid-2", flushed[0].restartId)
        assertEquals(2L, flushed[0].generation)
    }

    @Test
    fun candidatesWithValidOldAndNewUfragsKeepTheirIdentity() {
        val oldSdp = "v=0\\na=ice-ufrag:oldfrag\\n"
        val newSdp = "v=0\\na=ice-ufrag:newfrag\\n"
        tracker.onLocalDescription(oldSdp, "rid-1", 1L)
        tracker.onLocalDescription(newSdp, "rid-2", 2L)
        val oldCandidate = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:1 1 UDP 1 1.1.1.1 1 typ host ufrag oldfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        val newCandidate = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:2 1 UDP 1 2.2.2.2 2 typ host ufrag newfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertEquals("rid-1", oldCandidate!!.restartId)
        assertEquals(1L, oldCandidate.generation)
        assertEquals("rid-2", newCandidate!!.restartId)
        assertEquals(2L, newCandidate.generation)
    }

    @Test
    fun unknownOrMissingUfragDuringActiveRestartIsNotAssigned() {
        val restartSdp = "v=0\\na=ice-ufrag:restartfrag\\n"
        tracker.onLocalDescription(restartSdp, "rid-9", 9L)
        tracker.beginRemoteNegotiation("rid-9", 9L)
        val missing = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:1 1 UDP 1 1.1.1.1 1 typ host", sdpMid = "0", sdpMLineIndex = 0),
        )
        val unknown = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:2 1 UDP 1 2.2.2.2 2 typ host ufrag nope", sdpMid = "0", sdpMLineIndex = 0),
        )
        // missing ufrag: returned untagged (not buffered)
        assertEquals(null, missing!!.restartId)
        assertEquals(null, missing.generation)
        // unknown but identifiable ufrag: buffered (null) pending registration
        assertNull(unknown)
    }

    @Test
    fun initialCallCandidatesWithoutRestartMetadataStayUntagged() {
        val initialSdp = "v=0\\na=ice-ufrag:initialfrag\\n"
        tracker.onLocalDescription(initialSdp, null, null)
        val candidate = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:1 1 UDP 1 1.1.1.1 1 typ host ufrag initialfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertEquals(null, candidate!!.restartId)
        assertEquals(null, candidate.generation)
        val noUfrag = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:2 1 UDP 1 2.2.2.2 2 typ host", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertEquals(null, noUfrag!!.restartId)
        assertEquals(null, noUfrag.generation)
    }

    @Test
    fun failedNegotiationDoesNotFlushBufferedCandidateUnderAnotherGeneration() {
        val newSdp = "v=0\\na=ice-ufrag:newfrag\\n"
        tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:2 1 UDP 1 2.2.2.2 2 typ host ufrag newfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        // Failed SDP installation: discard buffered candidates.
        tracker.onLocalDescriptionFailed(newSdp)
        val flushed = tracker.onLocalDescription(newSdp, "rid-2", 2L)
        assertTrue(flushed.isEmpty())
    }

    @Test
    fun replacedNegotiationDoesNotFlushUnderWrongGeneration() {
        val oldSdp = "v=0\\na=ice-ufrag:oldfrag\\n"
        val newSdp = "v=0\\na=ice-ufrag:newfrag\\n"
        tracker.onLocalDescription(oldSdp, "rid-1", 1L)
        // Candidate for new ufrag buffered.
        tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:2 1 UDP 1 2.2.2.2 2 typ host ufrag newfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        // Registering old ufrag again does not flush newfrag candidate.
        val flushed = tracker.onLocalDescription(oldSdp, "rid-1", 1L)
        assertTrue(flushed.isEmpty())
        // New ufrag registration flushes it with new identity.
        val flushedNew = tracker.onLocalDescription(newSdp, "rid-2", 2L)
        assertEquals(1, flushedNew.size)
        assertEquals("rid-2", flushedNew[0].restartId)
    }

    @Test
    fun duplicateLocalCandidatesAreSentOnlyOnce() {
        val candidate = IceCandidateDto(candidate = "candidate:1 1 UDP 1 1.1.1.1 1 typ host", sdpMid = "0", sdpMLineIndex = 0)
        val first = tracker.tagLocalCandidate(candidate)
        val second = tracker.tagLocalCandidate(candidate)
        assertTrue(first != null)
        assertNull(second)
    }

    @Test
    fun duplicateBufferedCandidatesAreSentOnlyOnce() {
        val candidate = IceCandidateDto(candidate = "candidate:2 1 UDP 1 2.2.2.2 2 typ host ufrag newfrag", sdpMid = "0", sdpMLineIndex = 0)
        assertNull(tracker.tagLocalCandidate(candidate))
        // Duplicate before registration is ignored.
        assertNull(tracker.tagLocalCandidate(candidate))
        val flushed = tracker.onLocalDescription("v=0\\na=ice-ufrag:newfrag\\n", "rid-2", 2L)
        assertEquals(1, flushed.size)
    }

    @Test
    fun outOfOrderCallbacksDoNotCrossGenerations() {
        val oldSdp = "v=0\\na=ice-ufrag:oldfrag\\n"
        val newSdp = "v=0\\na=ice-ufrag:newfrag\\n"
        tracker.onLocalDescription(oldSdp, "rid-1", 1L)
        tracker.onLocalDescription(newSdp, "rid-2", 2L)
        val delayedOld = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:1 1 UDP 1 1.1.1.1 1 typ host ufrag oldfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertEquals("rid-1", delayedOld!!.restartId)
        assertEquals(1L, delayedOld.generation)
        val unknown = tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:9 1 UDP 1 9.9.9.9 9 typ host", sdpMid = "0", sdpMLineIndex = 0),
        )
        assertEquals(null, unknown!!.restartId)
        assertEquals(null, unknown.generation)
    }

    @Test
    fun teardownClearsBufferedCandidates() {
        tracker.tagLocalCandidate(
            IceCandidateDto(candidate = "candidate:2 1 UDP 1 2.2.2.2 2 typ host ufrag newfrag", sdpMid = "0", sdpMLineIndex = 0),
        )
        tracker.reset()
        val flushed = tracker.onLocalDescription("v=0\\na=ice-ufrag:newfrag\\n", "rid-2", 2L)
        assertTrue(flushed.isEmpty())
    }
}