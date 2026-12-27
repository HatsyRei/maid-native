package com.hatsyrei.maidnative.domain

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelProfilesTest {

    private val models = EndpointModels()
        .add(listOf("chat", "embed"))
        .update("chat") { it.copy(displayName = "Chat", contextSize = 131072, levels = listOf("low", "max")) }
        .update("embed") { it.copy(hidden = true) }

    @Test
    fun `round-trips through its JSON, order and an empty level list kept`() {
        val withNone = models.add(listOf("plain")).update("plain") { it.copy(levels = emptyList()) }
        val decoded = EndpointModels.decode(JSONObject(withNone.encode()!!.toString()))
        assertEquals(withNone, decoded)
        assertEquals(listOf("chat", "embed", "plain"), decoded.profiles.keys.toList())
    }

    @Test
    fun `modalities set by the user win over the endpoint's, each on its own, and survive storage`() {
        val set = models.update("chat") { it.copy(modalities = Modalities(vision = Support.YES)) }
            .update("embed") { it.copy(modalities = Modalities(vision = Support.NO, audio = Support.NO)) }
        val decoded = EndpointModels.decode(JSONObject(set.encode()!!.toString()))
        assertEquals(set, decoded)
        val reported = Modalities(vision = Support.NO, audio = Support.NO)
        assertEquals(Modalities(Support.YES, Support.NO), decoded.modalities("chat", reported))
        assertEquals(Modalities(Support.YES, Support.UNKNOWN), decoded.modalities("chat", Modalities.UNKNOWN))
        assertEquals(Modalities(Support.NO, Support.NO), decoded.modalities("embed", Modalities(Support.YES, Support.YES)))
        assertEquals(reported, decoded.modalities("other", reported))
    }

    @Test
    fun `nothing set stores nothing, and absent reads as nothing set`() {
        assertNull(EndpointModels().encode())
        assertEquals(EndpointModels(), EndpointModels.decode(null))
    }

    @Test
    fun `hidden models leave the list unless in use, and only-configured drops the rest`() {
        val all = listOf("chat", "embed", "other")
        assertEquals(listOf("chat", "other"), models.visible(all, "chat"))
        assertEquals(listOf("chat", "embed", "other"), models.visible(all, "embed"))
        assertEquals(listOf("chat"), models.copy(onlyConfigured = true).visible(all, "chat"))
    }

    @Test
    fun `adding keeps what an existing row already has`() {
        assertEquals(models.profiles.getValue("chat"), models.add(listOf("chat"), hidden = true).profiles.getValue("chat"))
    }

    @Test
    fun `bulk hide and remove touch only the given rows, and keep the rest in order`() {
        val withOther = models.add(listOf("other"))
        val hidden = withOther.setHidden(listOf("chat", "other", "missing"), true)
        assertEquals(listOf(true, true, true), hidden.profiles.values.map { it.hidden })
        assertEquals(listOf("chat", "embed", "other"), hidden.profiles.keys.toList())
        assertEquals("Chat", hidden.profiles.getValue("chat").displayName)
        assertEquals(listOf("embed"), withOther.remove(listOf("chat", "other")).profiles.keys.toList())
    }

    @Test
    fun `a model's own levels replace the global ones, and a global effort it lacks reads as plain on`() {
        val global = listOf("low", "medium", "high")
        assertEquals(listOf("low", "max"), models.levels("chat", global))
        assertEquals(global, models.levels("embed", global))
        assertEquals(Thinking(effort = "low"), models.thinking("chat", Thinking(effort = "low")))
        assertEquals(Thinking(), models.thinking("chat", Thinking(effort = "high")))
        assertEquals(Thinking(effort = "high"), models.thinking("embed", Thinking(effort = "high")))
        assertEquals(Thinking.OFF, models.thinking("chat", Thinking.OFF))
    }
}
