// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import com.sovereign.lexiforge.data.lexicon.LexiconRepository
import com.sovereign.lexiforge.data.studio.StudioDao
import com.sovereign.lexiforge.voice.VoiceOutputEngine
import io.mockk.mockk
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MC-1 / MC-M9: schema-validation suite for the 11 [ToolSpec]s.
 *
 * `parametersJson` used to be parsed only at cloud request-build time
 * ([OpenAiCompatibleLlmProvider.buildRequestBody]), so a malformed schema
 * shipped silently and was discovered by a failed cloud call, if at all.
 * Every spec is validated here: parseable JSON, object type, every required
 * parameter present in `properties`, and every parameter carrying a
 * non-blank description plus an enum / bound where one applies. The
 * negative tests prove a malformed schema fails this suite.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class ToolSpecSchemaValidationTest {
    private val registry = LexiconToolRegistry(
        mockk<LexiconRepository>(),
        mockk<StudioDao>(relaxed = true),
        mockk<VoiceOutputEngine>(relaxed = true),
    )

    @Test
    fun `all eleven tool specs pass schema validation`() {
        val specs = registry.toolSpecs()
        assertEquals(11, specs.size)
        assertEquals(
            setOf(
                "lookup_word", "find_rhymes", "get_ontology", "trace_etymology",
                "get_etymology", "find_root_cousins", "reverse_search",
                "pin_to_mindmap", "speak_word", "open_word", "remember_preference",
            ),
            specs.map { it.name }.toSet(),
        )
        specs.forEach { validateSpec(it) }
    }

    @Test
    fun `every parameter of every tool carries a description`() {
        var total = 0
        var described = 0
        registry.toolSpecs().forEach { spec ->
            val properties = JSONObject(spec.parametersJson).getJSONObject("properties")
            for (key in properties.keys()) {
                total++
                val description = properties.getJSONObject(key).optString("description", "")
                assertTrue("${spec.name}.$key has no description", description.isNotBlank())
                described++
            }
        }
        // 16 parameters across the 11 tools; if this count moves, the
        // description coverage above must have moved with it.
        assertEquals(16, total)
        assertEquals(total, described)
    }

    @Test
    fun `get_ontology relation enum lists every real relation including DERIVED and MERO`() {
        val relation = paramOf("get_ontology", "relation")
        assertEquals(
            setOf("SYN", "ANT", "HYPER", "HYPO", "DERIVED", "MERO"),
            enumValues(relation),
        )
        assertTrue(enumValues(relation).contains("DERIVED"))
        assertTrue(enumValues(relation).contains("MERO"))
        val required = JSONObject(specOf("get_ontology").parametersJson).getJSONArray("required")
        assertTrue("relation must be required, not silently defaulted", jsonStrings(required).contains("relation"))
    }

    @Test
    fun `open_word target enum matches the synonyms the router actually accepts`() {
        // MC-m8: the enum used to list only dossier/root_map while execute()
        // also honoured root, roots and etymology as Root Map targets.
        assertEquals(
            setOf("dossier", "root_map", "root", "roots", "etymology"),
            enumValues(paramOf("open_word", "target")),
        )
    }

    @Test
    fun `speak_word mode and pin_to_mindmap branch_type are enums`() {
        assertEquals(
            setOf("normal", "sound_it_out"),
            enumValues(paramOf("speak_word", "mode")),
        )
        assertEquals(
            setOf("rhyme", "rhymes", "synonyms", "root cousins"),
            enumValues(paramOf("pin_to_mindmap", "branch_type")),
        )
    }

    @Test
    fun `find_rhymes syllables is a bounded integer`() {
        val syllables = paramOf("find_rhymes", "syllables")
        assertEquals("integer", syllables.getString("type"))
        assertEquals(1, syllables.getInt("minimum"))
    }

    @Test
    fun `real specs survive the cloud request-build path they are parsed on`() {
        // The only place parametersJson was parsed before this suite.
        val provider = OpenAiCompatibleLlmProvider()
        val body = JSONObject(provider.buildRequestBody("test", "{}", registry.toolSpecs()))
        val tools = body.getJSONArray("tools")
        assertEquals(11, tools.length())
        for (i in 0 until tools.length()) {
            val function = tools.getJSONObject(i).getJSONObject("function")
            val parameters = function.getJSONObject("parameters")
            assertEquals("object", parameters.getString("type"))
            assertTrue(parameters.getJSONObject("properties").length() > 0)
        }
    }

    // -- negative tests: a malformed schema must fail ------------------------

    @Test
    fun `malformed parameters JSON fails validation`() {
        assertThrows(JSONException::class.java) {
            validateSpec(ToolSpec("broken", "Broken spec", "{not json"))
        }
    }

    @Test
    fun `a required parameter missing from properties fails validation`() {
        assertThrows(AssertionError::class.java) {
            validateSpec(
                ToolSpec(
                    "broken", "Broken spec",
                    """{"type":"object","properties":{"word":{"type":"string","description":"A word."}},"required":["word","relation"]}""",
                ),
            )
        }
    }

    @Test
    fun `a parameter without a description fails validation`() {
        assertThrows(AssertionError::class.java) {
            validateSpec(
                ToolSpec(
                    "broken", "Broken spec",
                    """{"type":"object","properties":{"word":{"type":"string"}},"required":["word"]}""",
                ),
            )
        }
    }

    @Test
    fun `an empty enum fails validation`() {
        assertThrows(AssertionError::class.java) {
            validateSpec(
                ToolSpec(
                    "broken", "Broken spec",
                    """{"type":"object","properties":{"mode":{"type":"string","enum":[],"description":"A mode."}},"required":[]}""",
                ),
            )
        }
    }

    @Test
    fun `a non-object parameters schema fails validation`() {
        assertThrows(AssertionError::class.java) {
            validateSpec(
                ToolSpec(
                    "broken", "Broken spec",
                    """{"type":"array","properties":{},"required":[]}""",
                ),
            )
        }
    }

    // -- helpers ---------------------------------------------------------------

    private fun specOf(name: String): ToolSpec =
        registry.toolSpecs().first { it.name == name }

    private fun paramOf(toolName: String, paramName: String): JSONObject =
        JSONObject(specOf(toolName).parametersJson)
            .getJSONObject("properties").getJSONObject(paramName)

    private fun enumValues(param: JSONObject): Set<String> =
        jsonStrings(param.getJSONArray("enum"))

    private fun jsonStrings(array: JSONArray): Set<String> =
        (0 until array.length()).map { array.getString(it) }.toSet()

    /**
     * Structural contract for one spec. Throws [JSONException] on
     * unparseable JSON and [AssertionError] on any contract violation, so
     * both failure modes surface as a failing test.
     */
    private fun validateSpec(spec: ToolSpec) {
        assertTrue("${spec.name} has no description", spec.description.isNotBlank())
        val schema = JSONObject(spec.parametersJson)
        assertEquals("${spec.name}: parameters must be a JSON object schema", "object", schema.getString("type"))
        assertTrue("${spec.name}: schema has no properties", schema.has("properties"))
        val properties = schema.getJSONObject("properties")
        assertTrue("${spec.name}: schema declares no parameters", properties.length() > 0)
        val required = if (schema.has("required")) schema.getJSONArray("required") else JSONArray()
        for (i in 0 until required.length()) {
            val name = required.getString(i)
            assertTrue("${spec.name}: required parameter $name is not in properties", properties.has(name))
        }
        assertFalse("${spec.name}: duplicate required entries", jsonStrings(required).size != required.length())
        for (key in properties.keys()) {
            val param = properties.getJSONObject(key)
            assertTrue(
                "${spec.name}.$key: type must be a JSON Schema type",
                param.has("type") && param.getString("type") in
                    setOf("string", "integer", "number", "boolean", "array", "object"),
            )
            assertTrue(
                "${spec.name}.$key: every parameter needs a description",
                param.optString("description", "").isNotBlank(),
            )
            if (param.has("enum")) {
                val values = param.getJSONArray("enum")
                assertTrue("${spec.name}.$key: enum must list at least two values", values.length() >= 2)
            }
            if (param.optString("type") == "integer") {
                assertTrue("${spec.name}.$key: integer parameters need a minimum bound", param.has("minimum"))
            }
            if (param.has("minLength")) {
                assertTrue("${spec.name}.$key: minLength must be at least 1", param.getInt("minLength") >= 1)
            }
        }
    }
}
