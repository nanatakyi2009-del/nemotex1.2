package com.nemotex.app.data.studio

import com.nemotex.app.data.remote.AvatarConfigDto
import com.nemotex.app.data.remote.PetConfigDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CustomizationTest {
    @Test
    fun avatarCodecRoundTripsAndRejectsBadJson() {
        val avatar = AvatarConfigDto("plum", "gold", "happy", "headphones")
        val encoded = AvatarCodec.encode(avatar)

        assertEquals(avatar, AvatarCodec.decode(encoded))
        assertNull(AvatarCodec.decode(null))
        assertNull(AvatarCodec.decode("  "))
        assertNull(AvatarCodec.decode("not json"))
        // A partial object is not a valid avatar choice.
        assertNull(AvatarCodec.decode("""{"background":"navy"}"""))
    }

    @Test
    fun defaultsUseIdsFromTheOptionLists() {
        val avatar = CustomizationOptions.defaultAvatar
        val pet = CustomizationOptions.defaultPet

        assertEquals(true, avatar.background in CustomizationOptions.backgrounds)
        assertEquals(true, avatar.body in CustomizationOptions.bodies)
        assertEquals(true, avatar.eyes in CustomizationOptions.eyes)
        assertEquals(true, avatar.accessory in CustomizationOptions.avatarAccessories)
        assertEquals(true, pet.species in CustomizationOptions.petSpecies)
        assertEquals(true, pet.color in CustomizationOptions.petColors)
        assertEquals(true, pet.accessory in CustomizationOptions.petAccessories)
        assertEquals(true, pet.name.length in 1..CustomizationOptions.PET_NAME_MAX)
        assertEquals(PetConfigDto("cat", "coral", "none", "Nemo"), pet)
    }
}
