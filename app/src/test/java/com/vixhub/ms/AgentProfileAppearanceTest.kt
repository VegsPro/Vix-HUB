package com.vixhub.ms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentProfileAppearanceTest {
    @Test
    fun builtInRolesHaveDistinctUsefulAvatarsAndAccents() {
        val profiles = AgentTeamStore.defaults().associateBy { it.id }
        assertEquals("hub", profiles.getValue("boss").avatarId)
        assertEquals("palette", profiles.getValue("designer").avatarId)
        assertEquals("code", profiles.getValue("coder").avatarId)
        assertEquals("bug", profiles.getValue("tester").avatarId)
        assertEquals(4, profiles.values.map { it.avatarId }.distinct().size)
        assertTrue(profiles.values.all { it.accentId in setOf("blue", "cyan", "teal", "steel") })
    }

    @Test
    fun customProfilesReceiveAValidDefaultAppearance() {
        val custom = AgentProfile(
            id = "custom_test",
            name = "Researcher",
            role = "Research",
            description = "Researches APIs"
        )
        assertEquals("spark", custom.avatarId)
        assertEquals("blue", custom.accentId)
    }
}
