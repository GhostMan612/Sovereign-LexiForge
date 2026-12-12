// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.ai
import org.junit.runner.RunWith

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C2-B14 (MB-M2 / MC-m5): the schema-driven argument validator.
 * The hardened tool schemas are the single source for the length/range
 * half — required/enum failures stay hand-rolled in the registry with
 * their specific codes, so this file pins only what the validator owns.
 */
@RunWith(com.sovereign.lexiforge.qa.DelegatingSeededOrderRunner::class)
class ToolArgValidatorTest {
    private val lookupSpec = ToolSpec(
        "lookup_word", "Look up a word",
        """{"type":"object","properties":{"lemma":{"type":"string","minLength":1,"maxLength":64}},"required":["lemma"]}""",
    )
    private val rhymeSpec = ToolSpec(
        "find_rhymes", "Find rhymes",
        """{"type":"object","properties":{"word":{"type":"string","minLength":1,"maxLength":64},"syllables":{"type":"integer","minimum":1,"maximum":12}},"required":["word"]}""",
    )
    private val ontologySpec = ToolSpec(
        "get_ontology", "Get neighbours",
        """{"type":"object","properties":{"word":{"type":"string","minLength":1},"relation":{"type":"string","enum":["SYN","ANT"]}},"required":["word","relation"]}""",
    )

    @Test fun `a valid call has no violations`() {
        assertTrue(ToolArgValidator.validate(ToolCall("lookup_word", mapOf("lemma" to "rain")), lookupSpec).isEmpty())
        assertTrue(ToolArgValidator.validate(ToolCall("find_rhymes", mapOf("word" to "rain", "syllables" to "2")), rhymeSpec).isEmpty())
    }

    @Test fun `a missing required arg is a violation`() {
        val violations = ToolArgValidator.validate(ToolCall("lookup_word", emptyMap()), lookupSpec)
        assertEquals(1, violations.size)
        assertEquals("lemma", violations.single().arg)
        assertTrue(violations.single().reason.contains("required"))
    }

    @Test fun `a blank required arg is a violation`() {
        val violations = ToolArgValidator.validate(ToolCall("lookup_word", mapOf("lemma" to "  ")), lookupSpec)
        assertEquals(1, violations.size)
        assertEquals("lemma", violations.single().arg)
    }

    @Test fun `an over-long arg is a violation`() {
        val violations = ToolArgValidator.validate(ToolCall("lookup_word", mapOf("lemma" to "x".repeat(65))), lookupSpec)
        assertEquals(1, violations.size)
        assertTrue(violations.single().reason.contains("maxLength"))
    }

    @Test fun `a non-integer syllable count is a violation`() {
        val violations = ToolArgValidator.validate(ToolCall("find_rhymes", mapOf("word" to "rain", "syllables" to "abc")), rhymeSpec)
        assertEquals(1, violations.size)
        assertTrue(violations.single().reason.contains("integer"))
    }

    @Test fun `a syllable count over the maximum is a violation`() {
        val violations = ToolArgValidator.validate(ToolCall("find_rhymes", mapOf("word" to "rain", "syllables" to "13")), rhymeSpec)
        assertEquals(1, violations.size)
        assertTrue(violations.single().reason.contains("maximum"))
    }

    @Test fun `a syllable count under the minimum is a violation`() {
        val violations = ToolArgValidator.validate(ToolCall("find_rhymes", mapOf("word" to "rain", "syllables" to "0")), rhymeSpec)
        assertEquals(1, violations.size)
        assertTrue(violations.single().reason.contains("minimum"))
    }

    @Test fun `an enum value outside the schema is a violation`() {
        val violations = ToolArgValidator.validate(
            ToolCall("get_ontology", mapOf("word" to "rain", "relation" to "NOPE")), ontologySpec,
        )
        assertEquals(1, violations.size)
        assertTrue(violations.single().reason.contains("SYN"))
    }

    @Test fun `an undeclared extra arg is ignored`() {
        assertTrue(
            ToolArgValidator.validate(
                ToolCall("lookup_word", mapOf("lemma" to "rain", "extra" to "anything")),
                lookupSpec,
            ).isEmpty(),
        )
    }

    @Test fun `an unparseable schema never blocks a call`() {
        assertTrue(ToolArgValidator.validate(ToolCall("lookup_word", mapOf("lemma" to "rain")), lookupSpec.copy(parametersJson = "not json")).isEmpty())
    }

    @Test fun `validateBounds covers only length and range`() {
        // Missing required + bad enum are the registry's hand-rolled
        // checks, not this gate's — a call missing its relation reports
        // nothing here and still gets its specific error in execute().
        assertTrue(ToolArgValidator.validateBounds(ToolCall("get_ontology", mapOf("word" to "rain")), ontologySpec).isEmpty())
        assertTrue(ToolArgValidator.validateBounds(ToolCall("get_ontology", mapOf("word" to "rain", "relation" to "NOPE")), ontologySpec).isEmpty())
        // ...but an over-long word is caught.
        val violations = ToolArgValidator.validateBounds(ToolCall("lookup_word", mapOf("lemma" to "x".repeat(65))), lookupSpec)
        assertEquals(1, violations.size)
    }
}
