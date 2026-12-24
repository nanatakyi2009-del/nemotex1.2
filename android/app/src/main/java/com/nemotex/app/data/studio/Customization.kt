package com.nemotex.app.data.studio

import com.nemotex.app.data.remote.AvatarConfigDto
import com.nemotex.app.data.remote.PetConfigDto
import kotlinx.serialization.json.Json

/**
 * Allowed option ids for the avatar and pet studio.
 * They match the backend allowlists in backend/src/users/customization.ts.
 */
object CustomizationOptions {
    val backgrounds = listOf("navy", "coral", "turquoise", "mist", "plum")
    val bodies = listOf("coral", "turquoise", "mist", "gold", "lilac")
    val eyes = listOf("dot", "wide", "sleepy", "happy", "star")
    val avatarAccessories = listOf("none", "hat", "glasses", "headphones", "crown")

    val petSpecies = listOf("cat", "dog", "bunny", "bot", "dragon")
    val petColors = listOf("navy", "coral", "turquoise", "mist", "gold")
    val petAccessories = listOf("none", "bow", "scarf", "sparkle")

    val defaultAvatar = AvatarConfigDto(
        background = "navy",
        body = "coral",
        eyes = "dot",
        accessory = "none",
    )
    val defaultPet = PetConfigDto(
        species = "cat",
        color = "coral",
        accessory = "none",
        name = "Nemo",
    )

    const val PET_NAME_MAX = 20
}

/** Encodes the peer avatar choices for the local chat cache. */
object AvatarCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(config: AvatarConfigDto): String =
        json.encodeToString(AvatarConfigDto.serializer(), config)

    fun decode(text: String?): AvatarConfigDto? {
        if (text.isNullOrBlank()) return null
        return runCatching { json.decodeFromString(AvatarConfigDto.serializer(), text) }.getOrNull()
    }
}
