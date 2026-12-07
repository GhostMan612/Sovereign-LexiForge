// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.lexicon

/**
 * P11 (audit #3 Kotlin §P11, k3): `@JvmInline` value-class IDs for the
 * lexicon. A word id, an etymology-node id and a map-node id used to be
 * interchangeable `Long`s at every call site — `traceEtymology(wordId)`
 * would happily accept a node id, and `findRootCousins(etymNodeId)` a word
 * id. The wrappers make that a compile error instead of a wrong query.
 *
 * Zero runtime behaviour change: a value class erases to its underlying
 * `Long` (no allocation, no boxing at the call sites that matter), and the
 * repository unwraps to `.value` only where SQL binds a raw long. The
 * stored lexicon schema is untouched — these are API types, not columns.
 */
@JvmInline
value class WordId(val value: Long)

@JvmInline
value class EtymologyNodeId(val value: Long)
