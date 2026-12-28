package com.nemotex.app.data.call

import com.nemotex.app.data.remote.IceCandidateDto
import org.junit.Assert.assertEquals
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
}
