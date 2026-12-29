package com.nemotex.app.data.call

import com.nemotex.app.data.remote.IceCandidateDto

/**
 * Tracks ICE negotiation identity and negotiation-specific remote candidate
 * queues. This is pure Kotlin so unit tests can exercise the real queue and
 * identity rules without Android WebRTC.
 *
 * Local candidate identity rules:
 * - A local candidate is tagged only when its ICE ufrag can be mapped to a
 *   local description registered with [onLocalDescription].
 * - A candidate whose ufrag is identifiable but not yet registered is buffered
 *   and flushed (with the correct identity) when that ufrag is registered.
 * - There is no fallback to the most recently registered negotiation.
 * - A candidate with no usable ufrag is never assigned an identity. It is
 *   returned untagged; callers decide whether to submit it.
 * - Unknown or missing ufrags are never silently assigned to an active
 *   restart.
 */
class IceNegotiationTracker {
    data class NegotiationKey(val restartId: String?, val generation: Long?)

    enum class RemoteCandidateResult {
        IGNORED,
        DUPLICATE,
        QUEUED,
        APPLY_NOW,
    }

    private data class LocalIdentity(val restartId: String?, val generation: Long?)

    private val localUfragIdentities = mutableMapOf<String, LocalIdentity>()
    private val pendingLocalCandidates = mutableMapOf<String, MutableList<IceCandidateDto>>()
    private val seenLocalCandidates = mutableSetOf<String>()
    private var activeRemoteKey: NegotiationKey? = null
    private var installedRemoteKey: NegotiationKey? = null
    private val pending = mutableMapOf<NegotiationKey, MutableList<IceCandidateDto>>()
    private val seen = mutableSetOf<String>()

    fun reset() {
        localUfragIdentities.clear()
        pendingLocalCandidates.clear()
        seenLocalCandidates.clear()
        activeRemoteKey = null
        installedRemoteKey = null
        pending.clear()
        seen.clear()
    }

    /**
     * Registers a local description's identity. Returns any buffered local
     * candidates whose ufrag matches and flushes them with that identity.
     */
    fun onLocalDescription(sdp: String, restartId: String?, generation: Long?): List<IceCandidateDto> {
        val identity = LocalIdentity(restartId, generation)
        val ufrag = parseUfrag(sdp)
        if (ufrag != null) {
            localUfragIdentities[ufrag] = identity
        }
        if (ufrag == null) return emptyList()
        val buffered = pendingLocalCandidates.remove(ufrag) ?: return emptyList()
        val flushed = mutableListOf<IceCandidateDto>()
        for (candidate in buffered) {
            flushed += candidate.copy(
                restartId = identity.restartId,
                generation = identity.generation,
            )
        }
        return flushed
    }

    /**
     * Discards buffered candidates for a failed local description. When [sdp]
     * is null, discards all buffered local candidates.
     */
    fun onLocalDescriptionFailed(sdp: String? = null) {
        val ufrag = sdp?.let { parseUfrag(it) }
        if (ufrag != null) {
            pendingLocalCandidates.remove(ufrag)
        } else if (sdp == null) {
            pendingLocalCandidates.clear()
        }
    }

    /**
     * Tags a locally gathered candidate. Returns the candidate to send now,
     * or null when it is buffered for later flushing or is a duplicate.
     */
    fun tagLocalCandidate(candidate: IceCandidateDto): IceCandidateDto? {
        val ufrag = parseCandidateUfrag(candidate.candidate)
        val key = localDedupKey(candidate)
        if (!seenLocalCandidates.add(key)) {
            // Duplicate candidate: do not send again.
            return null
        }
        if (ufrag == null) {
            // No usable ufrag: never assign an identity. Already deduped above.
            return candidate
        }
        val identity = localUfragIdentities[ufrag]
        if (identity == null) {
            // Identifiable but not yet registered: buffer until registration.
            pendingLocalCandidates.getOrPut(ufrag) { mutableListOf() } += candidate
            // Keep the dedup entry so repeats do not re-buffer.
            return null
        }
        return candidate.copy(
            restartId = identity.restartId,
            generation = identity.generation,
        )
    }

    fun beginRemoteNegotiation(restartId: String?, generation: Long?) {
        activeRemoteKey = NegotiationKey(restartId, generation)
    }

    fun addRemoteCandidate(candidate: IceCandidateDto): RemoteCandidateResult {
        val key = NegotiationKey(candidate.restartId, candidate.generation)
        if (key != activeRemoteKey) return RemoteCandidateResult.IGNORED
        val dedupKey = "${key.restartId}|${key.generation}|${candidate.candidate}|${candidate.sdpMid}|${candidate.sdpMLineIndex}"
        if (!seen.add(dedupKey)) return RemoteCandidateResult.DUPLICATE
        return if (installedRemoteKey == key) {
            RemoteCandidateResult.APPLY_NOW
        } else {
            pending.getOrPut(key) { mutableListOf() } += candidate
            RemoteCandidateResult.QUEUED
        }
    }

    fun onRemoteDescriptionInstalled(restartId: String?, generation: Long?): List<IceCandidateDto> {
        val key = NegotiationKey(restartId, generation)
        if (key != activeRemoteKey) return emptyList()
        installedRemoteKey = key
        return pending.remove(key) ?: emptyList()
    }

    fun onRemoteDescriptionFailed(restartId: String?, generation: Long?) {
        val key = NegotiationKey(restartId, generation)
        pending.remove(key)
        if (installedRemoteKey == key) installedRemoteKey = null
    }

    private fun parseUfrag(sdp: String): String? =
        Regex("a=ice-ufrag:([^\\s\\\\]+)").find(sdp)?.groupValues?.getOrNull(1)

    private fun parseCandidateUfrag(candidate: String): String? =
        Regex("(?:^|\\s)ufrag\\s+([^\\s\\\\]+)").find(candidate)?.groupValues?.getOrNull(1)

    private fun localDedupKey(candidate: IceCandidateDto): String =
        "${candidate.candidate}|${candidate.sdpMid}|${candidate.sdpMLineIndex}"
}