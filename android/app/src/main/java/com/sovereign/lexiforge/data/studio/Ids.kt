// Copyright (c) 2026 Glenn Lee Clark IV
// SPDX-License-Identifier: MIT

package com.sovereign.lexiforge.data.studio

/**
 * P11 (audit #3 Kotlin §P11, k3): `@JvmInline` value-class IDs for the
 * studio, mirroring [com.sovereign.lexiforge.data.lexicon.WordId] and
 * [com.sovereign.lexiforge.data.lexicon.EtymologyNodeId]. A map id and a
 * node id used to be interchangeable `Long`s at every DAO call — `pinWord`
 * would happily accept a node id as the map. The wrappers make that a
 * compile error instead of a row in the wrong map.
 *
 * Zero runtime behaviour change: a value class erases to its underlying
 * `Long`, Room 2.6 binds it as the `INTEGER` column it always was, and
 * the stored studio schema is untouched — no migration, no schema-JSON
 * change. `@Insert` still returns the raw row `Long`; call sites wrap it
 * (`MapNodeId(rowId)`) where a typed id is needed.
 */
@JvmInline
value class MapId(val value: Long)

@JvmInline
value class MapNodeId(val value: Long)
