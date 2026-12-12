package com.sovereign.lexiforge.ai

import com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner
import org.junit.runner.RunWith
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** MC-2: the uniform ok/fail envelope contract, pinned at the unit level. */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class ToolResultEnvelopeTest {

    @Test
    fun `ok wraps the payload unchanged`() {
        assertEquals("ok: melancholy (adj, 4 syl): a gloomy mood", ToolResult.ok("melancholy (adj, 4 syl): a gloomy mood"))
        assertEquals("ok: pinned:melancholy", ToolResult.ok("pinned:melancholy"))
    }

    @Test
    fun `okEmpty is an ok result carrying a human sentence, never blank`() {
        val result = ToolResult.okEmpty("no rhymes found for 'melancholy' in the lexicon")
        assertEquals("ok: empty — no rhymes found for 'melancholy' in the lexicon", result)
        assertTrue(ToolResult.isOk(result))
        assertTrue(ToolResult.isEmptyOk(result))
        assertEquals("empty — no rhymes found for 'melancholy' in the lexicon", ToolResult.payloadOf(result))
        assertTrue(ToolResult.listItems(result).isEmpty())
    }

    @Test
    fun `error names the tool and code and always carries a fix hint`() {
        val result = ToolResult.error(
            "get_ontology", "unknown_relation",
            "'RELATED' is not a known relation",
            "use one of SYN, ANT, HYPER, HYPO, DERIVED, MERO",
        )
        assertEquals(
            "error: get_ontology:unknown_relation — 'RELATED' is not a known relation. " +
                "Fix: use one of SYN, ANT, HYPER, HYPO, DERIVED, MERO.",
            result,
        )
        assertTrue(ToolResult.isError(result))
        assertFalse(ToolResult.isOk(result))
        assertFalse(ToolResult.isEmptyOk(result))
        assertNull(ToolResult.payloadOf(result))
        assertEquals("get_ontology:unknown_relation", ToolResult.errorCode(result))
        assertTrue(ToolResult.listItems(result).isEmpty())
    }

    @Test
    fun `errorCode is null for ok results`() {
        assertNull(ToolResult.errorCode(ToolResult.ok("holly,molly")))
        assertNull(ToolResult.errorCode(ToolResult.okEmpty("no rhymes found")))
    }

    @Test
    fun `listItems splits a list payload and strips the truncation note`() {
        val result = ToolResult.ok(
            "holly,molly,jolly | truncated: more than 20 rhymes exist; showing the first 20",
        )
        assertEquals(listOf("holly", "molly", "jolly"), ToolResult.listItems(result))
        assertEquals(
            listOf("holly", "molly", "jolly"),
            ToolResult.listItems(ToolResult.ok("holly, molly ,jolly")),
        )
        assertTrue(ToolResult.listItems(ToolResult.ok("")).isEmpty())
    }

    @Test
    fun `legacy bare payloads parse as ok, never as errors`() {
        // A mocked or older caller returning the pre-envelope shape must
        // still be readable; only the "error: " prefix means failure.
        assertFalse(ToolResult.isError("holly,molly,jolly"))
        assertEquals("holly,molly,jolly", ToolResult.payloadOf("holly,molly,jolly"))
        assertEquals(listOf("holly", "molly", "jolly"), ToolResult.listItems("holly,molly,jolly"))
        assertFalse(ToolResult.isError("not_found"))
        assertEquals("not_found", ToolResult.payloadOf("not_found"))
    }
}
