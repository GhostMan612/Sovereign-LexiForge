#!/usr/bin/env python3
# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""Tests for the ARPAbet -> rhyme-key compiler shared by the full ETL and the seed DB."""
import pytest

from build_lexicon import parse_arpabet


def test_returns_none_when_there_are_no_vowels():
    assert parse_arpabet(["M", "T", "K"]) is None


def test_syllables_stress_and_keys():
    parsed = parse_arpabet("M EH1 L AH0 N K AA2 L IY0".split())
    assert parsed["syllable_count"] == 4
    assert parsed["stress_pattern"] == "1020"
    assert parsed["rhyme_key_primary"] == "EH L AH N K AA L IY"
    assert parsed["rhyme_key_tail"] == "AA L IY"
    assert parsed["vowel_skeleton"] == "EH AH AA IY"
    assert parsed["tail_vowels"] == "AA IY"
    assert parsed["onset"] == "M"
    assert parsed["consonant_tail"] == ""


def test_primary_stress_falls_back_to_last_vowel():
    parsed = parse_arpabet(["S", "AA1", "R", "OW0"])
    assert parsed["stress_pattern"] == "10"
    assert parsed["rhyme_key_primary"] == "AA R OW"


@pytest.mark.parametrize(
    ("word", "phones", "expected_syllables"),
    [
        ("hollow", "HH AA1 L OW0", 2),
        ("folly", "F AA1 L IY0", 2),
        ("petrichor", "P EH1 T R IH0 K AO2 R", 3),
    ],
)
def test_seed_pronunciations(word, phones, expected_syllables):
    parsed = parse_arpabet(phones.split())
    assert parsed is not None
    assert parsed["syllable_count"] == expected_syllables
