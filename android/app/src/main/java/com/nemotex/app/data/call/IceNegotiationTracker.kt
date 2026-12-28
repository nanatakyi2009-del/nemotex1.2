package com.nemotex.app.data.call

import com.nemotex.app.data.remote.IceCandidateDto

/**
 * Tracks ICE negotiation identity and negotiation-specific remote candidate
 * queues. This is pure Kotlin so unit tests can exercise the real queue and
 * identity rules without Android WebRTC.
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

    private var latestLocalIdentity: LocalIdentity? = null
    private val localUfragIdentities = mutableMapOf<String, LocalIdentity>()
    private var activeRemoteKey: NegotiationKey? = null
    private var installedRemoteKey: NegotiationKey? = null
    private val pending = mutableMapOf<NegotiationKey, MutableList<IceCandidateDto>>()
    private val seen = mutableSetOf<String>()

    fun reset() {
        latestLocalIdentity = null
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
     */
    fun onLocalDescription(sdp: String, restartId: String?, generation: Long?) {
        val identity = LocalIdentity(restartId, generation)
        latestLocalIdentity = identity
        parseUfrag(sdp)?.let { localUfragIdentities[it] = identity }
    }

    fun tagLocalCandidate(candidate: IceCandidateDto): IceCandidateDto {
        val ufrag = parseCandidateUfrag(candidate.candidate)
        val identity = ufrag?.let { localUfragIdentities[it] } ?: latestLocalIdentity
        return candidate.copy(
            restartId = identity?.restartId,
            generation = identity?.generation,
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
