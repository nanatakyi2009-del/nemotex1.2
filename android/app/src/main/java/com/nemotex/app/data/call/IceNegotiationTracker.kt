package com.nemotex.app.data.call

import com.nemotex.app.data.remote.IceCandidateDto

/**
 * Tracks ICE negotiation identity and negotiation-specific remote candidate
 * queues. This is pure Kotlin so unit tests can exercise the real queue and
 * identity rules without Android WebRTC.
 *
 * Candidate identity rules:
 * - A local candidate is tagged only when its ICE ufrag can be mapped to a
 *   local description that was registered with [onLocalDescription].
 * - There is no fallback to the most recently registered negotiation. A
 *   candidate that cannot be associated with a registered negotiation keeps
 *   its existing (usually null) identity instead of being mislabeled.
 * - Initial-call candidates therefore keep null restart metadata.
 * - Unknown or missing ufrags are never silently assigned to an active
 *   restart; such candidates are left untagged and handled safely by callers.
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
    private var activeRemoteKey: NegotiationKey? = null
    private var installedRemoteKey: NegotiationKey? = null
    private val pending = mutableMapOf<NegotiationKey, MutableList<IceCandidateDto>>()
    private val seen = mutableSetOf<String>()

    fun reset() {
        localUfragIdentities.clear()
        activeRemoteKey = null
        installedRemoteKey = null
        pending.clear()
        seen.clear()
    }

    /**
     * Records the identity of a local description. Candidates are later tagged
     * by the ufrag in their SDP, so a delayed callback from an older negotiation
     * keeps the older identity even after a newer negotiation starts.
     *
     * If the SDP has no ice-ufrag, no mapping is recorded and candidates from
     * that negotiation cannot be identified by ufrag.
     */
    fun onLocalDescription(sdp: String, restartId: String?, generation: Long?) {
        val identity = LocalIdentity(restartId, generation)
        parseUfrag(sdp)?.let { localUfragIdentities[it] = identity }
    }

    /**
     * Tags a locally gathered candidate with the negotiation that produced it.
     *
     * Returns the candidate unchanged when its ufrag is missing or unknown, so
     * a candidate is never assigned a restart identity merely because that
     * identity happens to be the latest one. This also covers candidates that
     * arrive before their local description has been registered.
     */
    fun tagLocalCandidate(candidate: IceCandidateDto): IceCandidateDto {
        val ufrag = parseCandidateUfrag(candidate.candidate)
        val identity = ufrag?.let { localUfragIdentities[it] } ?: return candidate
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
        Regex("a=ice-ufrag:(\\S+)").find(sdp)?.groupValues?.getOrNull(1)

    private fun parseCandidateUfrag(candidate: String): String? =
        Regex("(?:^|\\s)ufrag\\s+(\\S+)").find(candidate)?.groupValues?.getOrNull(1)
}