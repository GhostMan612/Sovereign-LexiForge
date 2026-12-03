package com.sovereign.lexiforge.ai

import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OpenAiCompatibleLlmProviderTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `optional cloud uses the same saved Soul and dynamic context without copying files`() {
        val store = PersonaMemoryStore(File(temporary.root, "persona"))
        store.saveFile(PersonaFile.SOUL, "A concise lyric etymologist")
        store.saveFile(PersonaFile.INTENT, "A dark chorus")
        store.appendMemory("I prefer Greek roots")
        val context = JSONObject().put("creative_context", store.contextSlice("Greek", "night", 97, "2-1-4-2")).toString()
        val provider = OpenAiCompatibleLlmProvider(personaStore = store)
        val body = JSONObject(provider.buildRequestBody("Compose a hook", context, emptyList()))
        val system = body.getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(system.contains("Soul:\nA concise lyric etymologist"))
        assertTrue(system.contains("dark chorus"))
        assertTrue(system.contains("Greek roots"))
        assertTrue(system.contains("bpm=97"))
        assertEquals("Compose a hook", body.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertFalse(body.has("tools"))
    }
}
