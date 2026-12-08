#!/usr/bin/env python3
"""Property-based tests for queries.reverse_search (TQ-M14).

Hypothesis (pinned in etl/requirements-dev.txt) generates query strings;
the invariants are the ones a hand-written suite cannot enumerate: any
query returns at most `limit` rows with unique word ids, the search is
deterministic, and a query with no searchable tokens returns nothing.

Alphabet discipline: letters, digits, and spaces only. The FTS5 MATCH
expression reverse_search builds quotes every term, but punctuation can
still smuggle FTS5 syntax (a `*` mid-token, a `^` anchor) past the
tokenizer — those characters are not part of this property's alphabet.
Punctuation-only input is covered separately by the token-less test, which
is the only punctuation shape with a pinned outcome.
"""

from hypothesis import given, settings, strategies as st

import queries
from test_recall_eval import build_recall_db

_QUERY_TEXT = st.text(
    alphabet=st.characters(whitelist_categories=("L", "N", "Zs")),
    max_size=40,
)
_LIMITS = st.integers(min_value=1, max_value=20)


@given(query=_QUERY_TEXT, limit=_LIMITS)
@settings(max_examples=50, deadline=None)
def test_reverse_search_invariants(query, limit):
    conn = build_recall_db()
    try:
        results = queries.reverse_search(conn, query, limit=limit)
        assert isinstance(results, list)
        assert len(results) <= limit
        ids = [word_id for word_id, _ in results]
        assert len(ids) == len(set(ids)), f"duplicate word ids for {query!r}: {ids}"
        assert all(
            isinstance(word_id, int) and isinstance(lemma, str)
            for word_id, lemma in results
        )
    finally:
        conn.close()


@given(query=_QUERY_TEXT)
@settings(max_examples=50, deadline=None)
def test_reverse_search_is_deterministic(query):
    conn = build_recall_db()
    try:
        first = queries.reverse_search(conn, query, limit=10)
        second = queries.reverse_search(conn, query, limit=10)
        assert first == second, f"nondeterministic results for {query!r}"
    finally:
        conn.close()


@given(st.text(alphabet=" \t.,;:!?()[]{}\"'-\n", min_size=1, max_size=20))
@settings(max_examples=25, deadline=None)
def test_tokenless_query_returns_nothing(query):
    conn = build_recall_db()
    try:
        assert queries.reverse_search(conn, query, limit=10) == []
    finally:
        conn.close()
