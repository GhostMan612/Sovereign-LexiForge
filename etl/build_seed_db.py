#!/usr/bin/env python3
# Copyright (c) 2026 Glenn Lee Clark IV
# SPDX-License-Identifier: MIT

"""
Build a compact, self-contained seed lexicon.db for fresh installs.

No external corpora are required. The curated seed contains exactly 68 high-value words
with full senses, CMU-style phonetics/rhyme keys, ontology edges, morphemes,
doublets, and recursive PIE lineages, so every screen has real data offline.

Usage:
    python build_seed_db.py --schema schema.sql \
        --out ../android/app/src/main/assets/lexicon.db
"""
import argparse
import sqlite3
from pathlib import Path

from build_lexicon import (
    ERA_BY_LANG,
    _begin_immediate,
    finalize_db,
    get_or_create_etym_node,
    get_or_create_morpheme,
    parse_arpabet,
)

# lemma, pos, IPA, hyphenation, ARPAbet variants, freq rank, first era, etymology summary, senses
SEED_WORDS = [
    dict(lemma="vigilant", pos="adj", ipa="/ˈvɪdʒ.ɪ.lənt/", hyph=["vig", "i", "lant"],
         arpabet=["V IH1 JH AH0 L AH0 N T"], freq=6000, era="15c Latin",
         etym="From Latin vigilans, present participle of vigilare 'to keep watch', from vigil 'awake'.",
         senses=[("Watchful and alert to possible danger or difficulty.", [], "The vigilant guard watched the gate.")]),
    dict(lemma="melancholy", pos="adj", ipa="/ˈmɛl.ən.kɒl.i/", hyph=["mel", "an", "chol", "y"],
         arpabet=["M EH1 L AH0 N K AA2 L IY0"], freq=900, era="17c Middle French",
         etym="From French mélancolie, from Latin melancholia, from Ancient Greek μελαγχολία 'black bile' — one of the four humours.",
         senses=[("Of a gloomy or sombre temperament; deeply pensive.", ["literary"], "A melancholy autumn afternoon."),
                 ("A pensive sadness without a definite cause.", [], "He sank into a quiet melancholy.")]),
    dict(lemma="petrichor", pos="noun", ipa="/ˈpɛtrɪkɔːr/", hyph=["pet", "ri", "chor"],
         arpabet=["P EH1 T R IH0 K AO2 R"], freq=42000, era="20c Modern English",
         etym="Coined 1964 from Ancient Greek πέτρα 'rock' and ἰχώρ 'fluid', for the earthy scent after rain.",
         senses=[("The distinctive earthy scent or smell produced when rain falls on dry soil.", ["rare"], "The petrichor after the storm filled the courtyard.")]),
    dict(lemma="sorrow", pos="noun", ipa="/ˈsɒr.oʊ/", hyph=["sor", "row"],
         arpabet=["S AA1 R OW0"], freq=1100, era="Old English",
         etym="From Old English sorg, from Proto-Germanic *surgō, of uncertain deeper origin.",
         senses=[("A feeling of deep distress caused by loss or disappointment.", [], "She hid her sorrow behind a smile."),
                 ("A cause of grief.", ["literary"], "Share your sorrows with me.")]),
    dict(lemma="sadness", pos="noun", ipa="/ˈsæd.nəs/", hyph=["sad", "ness"],
         arpabet=["S AE1 D N AH0 S"], freq=1800, era="Middle English",
         etym="From sad (Old English sæd 'sated, weary') + -ness.",
         senses=[("The state or feeling of being sad.", [], "A sudden sadness overcame him.")]),
    dict(lemma="joy", pos="noun", ipa="/dʒɔɪ/", hyph=["joy"],
         arpabet=["JH OY1"], freq=550, era="Old French",
         etym="From Old French joie, from Latin gaudium 'joy'.",
         senses=[("A feeling of great pleasure and happiness.", [], "Tears of joy ran down her face.")]),
    dict(lemma="cordial", pos="adj", ipa="/ˈkɔːr.dʒəl/", hyph=["cor", "dial"],
         arpabet=["K AO1 R D Y AH0 L"], freq=3400, era="15c Latin",
         etym="From Latin cordialis 'of the heart', from cor 'heart', from PIE *ḱḗr.",
         senses=[("Warm and friendly; heartfelt.", [], "A cordial invitation to stay."),
                 ("(of a drink) sweet and fruity.", [], "A cordial glass by the fire.")]),
    dict(lemma="fragile", pos="adj", ipa="/ˈfrædʒ.aɪl/", hyph=["frag", "ile"],
         arpabet=["F R AE1 JH AH0 L"], freq=2600, era="16c Latin",
         etym="From Latin fragilis 'breakable', from frangere 'to break', from PIE *bʰreg-.",
         senses=[("Easily broken or damaged.", [], "The fragile glassware was wrapped in silk.")]),
    dict(lemma="frail", pos="adj", ipa="/freɪl/", hyph=["frail"],
         arpabet=["F R EY1 L"], freq=3200, era="14c Old French",
         etym="Doublet of fragile: via Old French fraile from Latin fragilis.",
         senses=[("Weak and delicate.", [], "A frail old man with a steady gaze.")]),
    dict(lemma="guard", pos="noun", ipa="/ɡɑːrd/", hyph=["guard"],
         arpabet=["G AA1 R D"], freq=780, era="14c Old French",
         etym="Doublet of ward: from Old French garder, from Proto-Germanic *warduz 'guard'.",
         senses=[("A person or thing that protects.", [], "The guard stood at the gate.")]),
    dict(lemma="ward", pos="noun", ipa="/wɔːrd/", hyph=["ward"],
         arpabet=["W AO1 R D"], freq=1400, era="Old English",
         etym="From Old English weard 'guard', from Proto-Germanic *warduz, from PIE *war-.",
         senses=[("A person or place under protection.", [], "The child was made a ward of the court.")]),
    dict(lemma="shirt", pos="noun", ipa="/ʃɜːrt/", hyph=["shirt"],
         arpabet=["SH ER1 T"], freq=950, era="Old English",
         etym="Doublet of skirt: Old English scyrte, from Proto-Germanic *skurtijō.",
         senses=[("An article of clothing worn on the upper body.", [], "A linen shirt.")]),
    dict(lemma="skirt", pos="noun", ipa="/skɜːrt/", hyph=["skirt"],
         arpabet=["S K ER1 T"], freq=1600, era="Middle English",
         etym="Doublet of shirt: from Old Norse skyrta, a garment 'shirt'.",
         senses=[("A garment hanging from the waist.", [], "A woollen skirt.")]),
    dict(lemma="host", pos="noun", ipa="/hoʊst/", hyph=["host"],
         arpabet=["HH OW1 S T"], freq=620, era="13c Old French",
         etym="Doublet of guest: from Latin hostis 'stranger, enemy', from Proto-Germanic *gastiz.",
         senses=[("A person who receives guests.", [], "The host greeted everyone at the door.")]),
    dict(lemma="guest", pos="noun", ipa="/ɡɛst/", hyph=["guest"],
         arpabet=["G EH1 S T"], freq=740, era="Old English",
         etym="From Old English giest, from Proto-Germanic *gastiz, doublet of host.",
         senses=[("A person invited to visit.", [], "She was the guest of honour.")]),
    dict(lemma="hollow", pos="adj", ipa="/ˈhɒl.oʊ/", hyph=["hol", "low"],
         arpabet=["HH AA1 L OW0"], freq=1900, era="Old English",
         etym="From Old English holh 'hollow place', related to hol 'hole'.",
         senses=[("Having a space or cavity inside.", [], "The hollow trunk echoed.")]),
    dict(lemma="folly", pos="noun", ipa="/ˈfɒl.i/", hyph=["fol", "ly"],
         arpabet=["F AA1 L IY0"], freq=2700, era="13c Old French",
         etym="From Old French folie, from fol 'fool'.",
         senses=[("Foolish behaviour; an absurd idea.", [], "Building a tower of sand was pure folly.")]),
    dict(lemma="melody", pos="noun", ipa="/ˈmɛl.ə.di/", hyph=["mel", "o", "dy"],
         arpabet=["M EH1 L AH0 D IY0"], freq=880, era="14c Old French",
         etym="From Old French melodie, from Greek melōidía 'song', from melos 'song' + aoidē 'ode'.",
         senses=[("A sequence of notes that is musically satisfying.", [], "A haunting melody on the violin.")]),
    dict(lemma="black", pos="adj", ipa="/blæk/", hyph=["black"],
         arpabet=["B L AE1 K"], freq=140, era="Old English",
         etym="From Old English blæc, from Proto-Germanic *blakaz 'burnt'.",
         senses=[("Of the darkest colour; absorbing all light.", [], "A black winter sky.")]),
    dict(lemma="bile", pos="noun", ipa="/baɪl/", hyph=["bile"],
         arpabet=["B AY1 L"], freq=5100, era="16c Latin",
         etym="From Latin bilis, one of the four humours (black bile → melancholy).",
         senses=[("A bitter yellow fluid secreted by the liver.", [], "Black bile was thought to cause melancholy.")]),
    dict(lemma="heart", pos="noun", ipa="/hɑːrt/", hyph=["heart"],
         arpabet=["HH AA1 R T"], freq=170, era="Old English",
         etym="From Old English heorte, from Proto-Germanic *hertô, from PIE *ḱḗr.",
         senses=[("A muscular organ that pumps blood.", [], "Her heart beat wildly."),
                 ("The centre of emotion or affection.", ["figurative"], "He gave his heart to the city.")]),
    dict(lemma="bear", pos="verb", ipa="/bɛr/", hyph=["bear"],
         arpabet=["B EH1 R"], freq=480, era="Old English",
         etym="From Old English beran 'carry', from Proto-Germanic *beraną, from PIE *bʰer-.",
         senses=[("To carry or support.", [], "She bore the weight alone."),
                 ("To endure without complaint.", [], "He could bear the cold no longer.")]),
    dict(lemma="carry", pos="verb", ipa="/ˈkær.i/", hyph=["car", "ry"],
         arpabet=["K AE1 R IY0"], freq=300, era="13c Old French",
         etym="From Old English carian / Old French carier, from Latin carrus 'wagon'.",
         senses=[("To support and move from one place to another.", [], "Carry the lantern carefully.")]),
    dict(lemma="song", pos="noun", ipa="/sɔːŋ/", hyph=["song"],
         arpabet=["S AO1 NG"], freq=260, era="Old English",
         etym="From Old English sang, from Proto-Germanic *sangwaz 'singing'.",
         senses=[("A short musical composition with words.", [], "She hummed an old song.")]),
    dict(lemma="poem", pos="noun", ipa="/ˈpoʊ.əm/", hyph=["po", "em"],
         arpabet=["P OW1 AH0 M"], freq=760, era="16c Greek",
         etym="From Greek poiema 'something made', from poiein 'to make'.",
         senses=[("A piece of writing in verse.", [], "A poem about rain and memory.")]),
    dict(lemma="rhyme", pos="noun", ipa="/raɪm/", hyph=["rhyme"],
         arpabet=["R AY1 M"], freq=1300, era="13c Old French",
         etym="From Old French rime, from Proto-Germanic *rīm 'number, series'.",
         senses=[("Correspondence of sound between lines of verse.", [], "A perfect rhyme on the final syllable.")]),
    dict(lemma="word", pos="noun", ipa="/wɜːrd/", hyph=["word"],
         arpabet=["W ER1 D"], freq=80, era="Old English",
         etym="From Old English word, from Proto-Germanic *wurdą, from PIE *wérd-.",
         senses=[("A unit of language carrying meaning.", [], "Choose each word with care.")]),
    dict(lemma="root", pos="noun", ipa="/ruːt/", hyph=["root"],
         arpabet=["R UW1 T"], freq=380, era="Old English / Latin",
         etym="From Old English rōt and Latin radix, both from PIE *wrād-.",
         senses=[("The part of a plant below ground.", [], "The root broke the stone."),
                 ("The origin or basis of something.", [], "The root of the word is ancient.")]),
    dict(lemma="gold", pos="noun", ipa="/ɡoʊld/", hyph=["gold"],
         arpabet=["G OW1 L D"], freq=330, era="Old English",
         etym="From Old English gold, from Proto-Germanic *gulþą, from PIE *gʰel- 'to shine'.",
         senses=[("A precious yellow metal.", [], "Living gold against obsidian.")]),
    dict(lemma="night", pos="noun", ipa="/naɪt/", hyph=["night"],
         arpabet=["N AY1 T"], freq=160, era="Old English",
         etym="From Old English niht, from Proto-Germanic *nahts, from PIE *nókʷts.",
         senses=[("The period of darkness between sunset and sunrise.", [], "A hollow night, heavy gold.")]),
    dict(lemma="light", pos="noun", ipa="/laɪt/", hyph=["light"],
         arpabet=["L AY1 T"], freq=110, era="Old English",
         etym="From Old English lēoht, from Proto-Germanic *leuhtaz, from PIE *lewk-.",
         senses=[("The natural agent that makes things visible.", [], "A thin light through the blinds.")]),
    dict(lemma="cold", pos="adj", ipa="/koʊld/", hyph=["cold"],
         arpabet=["K OW1 L D"], freq=290, era="Old English",
         etym="From Old English ceald, from Proto-Germanic *kalbaz.",
         senses=[("Of low temperature.", [], "Ancient roots in the cold.")]),
    dict(lemma="old", pos="adj", ipa="/oʊld/", hyph=["old"],
         arpabet=["OW1 L D"], freq=100, era="Old English",
         etym="From Old English eald, from Proto-Germanic *aldaz.",
         senses=[("Having lived for a long time.", [], "An old story, retold.")]),
    dict(lemma="stone", pos="noun", ipa="/stoʊn/", hyph=["stone"],
         arpabet=["S T OW1 N"], freq=340, era="Old English",
         etym="From Old English stān, from Proto-Germanic *stainaz.",
         senses=[("A hard, solid piece of rock.", [], "The stone remembers every footstep.")]),
    dict(lemma="rain", pos="noun", ipa="/reɪn/", hyph=["rain"],
         arpabet=["R EY1 N"], freq=410, era="Old English",
         etym="From Old English rægn, from Proto-Germanic *regnaz.",
         senses=[("Water falling from clouds in drops.", [], "The smell of rain on hot stone.")]),
    dict(lemma="smell", pos="verb", ipa="/smɛl/", hyph=["smell"],
         arpabet=["S M EH1 L"], freq=620, era="Middle English",
         etym="From Middle English smellen, of Germanic origin.",
         senses=[("To perceive an odour.", [], "I smell rain and old paper.")]),
    dict(lemma="dark", pos="adj", ipa="/dɑːrk/", hyph=["dark"],
         arpabet=["D AA1 R K"], freq=190, era="Old English",
         etym="From Old English deorc, from Proto-Germanic *derkaz.",
          senses=[("Having little or no light.", [], "A dark, warm study.")]),
    dict(lemma="deep", pos="adj", ipa="/diːp/", hyph=["deep"],
         arpabet=["D IY1 P"], freq=230, era="Old English",
         etym="From Old English dēop, from Proto-Germanic *deupaz.",
         senses=[("Extending far down from the surface.", [], "A deep well of memory.")]),
    dict(lemma="blue", pos="adj", ipa="/bluː/", hyph=["blue"],
         arpabet=["B L UW1"], freq=200, era="13c Old French",
         etym="From Old French bleu, from Proto-Germanic *blēwaz.",
         senses=[("Of the colour of a clear sky.", [], "A blue flame in the dusk.")]),
    dict(lemma="green", pos="adj", ipa="/ɡriːn/", hyph=["green"],
         arpabet=["G R IY1 N"], freq=210, era="Old English",
         etym="From Old English grēne, from Proto-Germanic *grōniz.",
         senses=[("Of the colour of growing plants.", [], "Green moss on the old stone.")]),
    dict(lemma="river", pos="noun", ipa="/ˈrɪv.ər/", hyph=["riv", "er"],
         arpabet=["R IH1 V ER0"], freq=280, era="13c Old French",
         etym="From Old French rivere, from Latin ripa 'bank'.",
         senses=[("A large natural stream of water.", [], "The river carried the light away.")]),
    dict(lemma="ocean", pos="noun", ipa="/ˈoʊ.ʃən/", hyph=["o", "cean"],
         arpabet=["OW1 SH AH0 N"], freq=350, era="13c Greek",
         etym="From Greek ōkeanos, the primordial river encircling the earth.",
         senses=[("A very large body of salt water.", [], "The ocean beyond the harbour.")]),
    dict(lemma="emotion", pos="noun", ipa="/ɪˈmoʊ.ʃən/", hyph=["e", "mo", "tion"],
         arpabet=["IH0 M OW1 SH AH0 N"], freq=390, era="16c Latin",
         etym="From Latin emovere 'move out', from e- + movere 'move'.",
         senses=[("A strong feeling deriving from one's circumstances.", [], "Melancholy is a quiet emotion.")]),
    dict(lemma="tree", pos="noun", ipa="/triː/", hyph=["tree"],
         arpabet=["T R IY1"], freq=180, era="Old English",
         etym="From Old English trēo, from Proto-Germanic *trēwą.",
         senses=[("A woody perennial plant.", [], "A root tree in living gold.")]),
    dict(lemma="leaf", pos="noun", ipa="/liːf/", hyph=["leaf"],
         arpabet=["L IY1 F"], freq=430, era="Old English",
         etym="From Old English lēaf, from Proto-Germanic *laubą.",
         senses=[("A flattened outgrowth of a plant.", [], "A single leaf turned gold.")]),
    dict(lemma="wind", pos="noun", ipa="/wɪnd/", hyph=["wind"],
         arpabet=["W IH1 N D"], freq=300, era="Old English",
         etym="From Old English wind, from Proto-Germanic *windaz, from PIE *wónt-.",
         senses=[("Moving air.", [], "The wind through the pines.")]),
    dict(lemma="fire", pos="noun", ipa="/faɪər/", hyph=["fire"],
         arpabet=["F AY1 R"], freq=240, era="Old English",
         etym="From Old English fȳr, from Proto-Germanic *fūr, from PIE *péh₂wr̥.",
         senses=[("The heat and light of combustion.", [], "A small fire against the cold.")]),
    dict(lemma="water", pos="noun", ipa="/ˈwɔː.tər/", hyph=["wa", "ter"],
         arpabet=["W AO1 T ER0"], freq=120, era="Old English",
         etym="From Old English wæter, from Proto-Germanic *watōr, from PIE *wódr̥.",
         senses=[("A clear colourless liquid.", [], "Water over the old stones.")]),
    dict(lemma="earth", pos="noun", ipa="/ɜːrθ/", hyph=["earth"],
         arpabet=["ER1 TH"], freq=270, era="Old English",
         etym="From Old English eorþe, from Proto-Germanic *erþō.",
         senses=[("The planet we live on; soil.", [], "The earth after rain.")]),
    dict(lemma="star", pos="noun", ipa="/stɑːr/", hyph=["star"],
         arpabet=["S T AA1 R"], freq=250, era="Old English",
         etym="From Old English steorra, from Proto-Germanic *sternō, from PIE *h₂stḗr.",
         senses=[("A luminous celestial body.", [], "A compass star in living gold.")]),
    dict(lemma="moon", pos="noun", ipa="/muːn/", hyph=["moon"],
         arpabet=["M UW1 N"], freq=290, era="Old English",
         etym="From Old English mōna, from Proto-Germanic *mēnô, from PIE *méh₁nōt.",
         senses=[("Earth's natural satellite.", [], "The moon hung low and gold.")]),
    dict(lemma="sun", pos="noun", ipa="/sʌn/", hyph=["sun"],
         arpabet=["S AH1 N"], freq=150, era="Old English",
         etym="From Old English sunne, from Proto-Germanic *sunnō, from PIE *séh₂u̯l.",
         senses=[("The star at the centre of our solar system.", [], "The sun broke through the rain.")]),
    dict(lemma="sky", pos="noun", ipa="/skaɪ/", hyph=["sky"],
         arpabet=["S K AY1"], freq=220, era="13c Old Norse",
         etym="From Old Norse ský 'cloud', from Proto-Germanic *skūjō.",
         senses=[("The region of air above the earth.", [], "A sky of obsidian and gold.")]),
    dict(lemma="winter", pos="noun", ipa="/ˈwɪn.tər/", hyph=["win", "ter"],
         arpabet=["W IH1 N T ER0"], freq=310, era="Old English",
         etym="From Old English winter, from Proto-Germanic *wintruz.",
         senses=[("The coldest season of the year.", [], "Winter pressed against the door.")]),
    dict(lemma="summer", pos="noun", ipa="/ˈsʌm.ər/", hyph=["sum", "mer"],
         arpabet=["S AH1 M ER0"], freq=320, era="Old English",
         etym="From Old English sumor, from Proto-Germanic *sumuraz.",
         senses=[("The warmest season of the year.", [], "A slow, languid summer.")]),
    dict(lemma="dream", pos="noun", ipa="/driːm/", hyph=["dream"],
         arpabet=["D R IY1 M"], freq=350, era="Middle English",
         etym="From Middle English dreem, probably from Old Norse draumr.",
         senses=[("A series of images during sleep.", [], "A dream of ancient roots.")]),
    dict(lemma="sleep", pos="verb", ipa="/sliːp/", hyph=["sleep"],
         arpabet=["S L IY1 P"], freq=260, era="Old English",
         etym="From Old English slǣpan, from Proto-Germanic *slēpaną.",
         senses=[("To rest with eyes closed.", [], "The house fell asleep.")]),
    dict(lemma="memory", pos="noun", ipa="/ˈmɛm.ər.i/", hyph=["mem", "o", "ry"],
         arpabet=["M EH1 M AH0 R IY0"], freq=440, era="13c Latin",
         etym="From Latin memoria, from memor 'mindful', from PIE *smer-.",
         senses=[("The faculty of storing and recalling information.", [], "A memory of petrichor.")]),
    dict(lemma="echo", pos="noun", ipa="/ˈɛk.oʊ/", hyph=["ech", "o"],
         arpabet=["EH1 K OW0"], freq=1200, era="14c Greek",
         etym="From Greek ēkhō, a nymph who repeated words, from ēkhein 'to sound'.",
         senses=[("A sound reflected from a surface.", [], "An echo in the hollow hall.")]),
    dict(lemma="shadow", pos="noun", ipa="/ˈʃæd.oʊ/", hyph=["shad", "ow"],
         arpabet=["SH AE1 D OW0"], freq=410, era="Old English",
         etym="From Old English sceadu, from Proto-Germanic *skadwaz.",
         senses=[("A dark area produced by a body intercepting light.", [], "The shadow of the root tree.")]),
    dict(lemma="language", pos="noun", ipa="/ˈlæŋ.ɡwɪdʒ/", hyph=["lan", "guage"],
         arpabet=["L AE1 NG G W AH0 JH"], freq=180, era="13c Latin",
         etym="From Latin lingua 'tongue', from PIE *dn̥ǵʰwéh₂s.",
         senses=[("A system of words used for communication.", [], "The language of roots and rhymes.")]),
    dict(lemma="voice", pos="noun", ipa="/vɔɪs/", hyph=["voice"],
         arpabet=["V OY1 S"], freq=190, era="13c Latin",
         etym="From Latin vox 'voice', from PIE *wḱ-.",
         senses=[("The sound produced by the vocal organs.", [], "A low voice in the dark.")]),
    dict(lemma="silence", pos="noun", ipa="/ˈsaɪ.ləns/", hyph=["si", "lence"],
         arpabet=["S AY1 L AH0 N S"], freq=470, era="12c Latin",
         etym="From Latin silentium, from silere 'to be quiet'.",
         senses=[("The absence of sound.", [], "A silence heavy with gold.")]),
    dict(lemma="dawn", pos="noun", ipa="/dɔːn/", hyph=["dawn"],
         arpabet=["D AO1 N"], freq=700, era="Old English",
         etym="From Old English dagung, from dæg 'day'.",
         senses=[("The first appearance of light in the morning.", [], "Dawn over the river.")]),
    dict(lemma="dusk", pos="noun", ipa="/dʌsk/", hyph=["dusk"],
         arpabet=["D AH1 S K"], freq=900, era="Old English",
         etym="From Old English duscoh 'twilight'.",
         senses=[("The darker stage of twilight.", [], "A blue flame at dusk.")]),
    dict(lemma="amber", pos="noun", ipa="/ˈæm.bər/", hyph=["am", "ber"],
         arpabet=["AE1 M B ER0"], freq=1800, era="13c Arabic",
         etym="From Arabic ʿanbar, via Old French ambre.",
         senses=[("A fossil resin, yellow to brown.", [], "Amber light in the old hall.")]),
    dict(lemma="nostalgia", pos="noun", ipa="/nɒˈstæl.dʒə/", hyph=["nos", "tal", "gia"],
         arpabet=["N AA0 S T AE1 L JH IY0"], freq=3400, era="19c New Latin",
         etym="Coined 1770 from Ancient Greek νόστος 'homecoming' + ἄλγος 'pain' — the ache of longing for home.",
         senses=[("A sentimental longing for a past time or place.", ["literary"], "A sudden nostalgia for rainy afternoons.")]),
    dict(lemma="silver", pos="noun", ipa="/ˈsɪl.vər/", hyph=["sil", "ver"],
         arpabet=["S IH1 L V ER0"], freq=430, era="Old English",
         etym="From Old English seolfor, from Proto-Germanic *silubrą.",
         senses=[("A precious grey-white metal.", [], "Silver threads in the dark.")]),
]

ONTOLOGY = {
    "melancholy": {"SYN": ["sorrow", "sadness"], "ANT": ["joy"], "HYPER": ["emotion"]},
    "sorrow": {"SYN": ["melancholy", "sadness"], "ANT": ["joy"], "HYPER": ["emotion"]},
    "sadness": {"SYN": ["sorrow", "melancholy"], "ANT": ["joy"], "HYPER": ["emotion"]},
    "joy": {"ANT": ["sorrow", "sadness", "melancholy"], "HYPER": ["emotion"]},
    "fragile": {"SYN": ["frail"]},
    "frail": {"SYN": ["fragile"]},
    "guard": {"SYN": ["ward"]},
    "ward": {"SYN": ["guard"]},
    "host": {"ANT": ["guest"]},
    "guest": {"ANT": ["host"]},
    "light": {"ANT": ["dark", "shadow"]},
    "dark": {"ANT": ["light"]},
    "cold": {"ANT": ["fire", "summer"]},
    "rain": {"HYPER": ["water"]},
    "river": {"HYPER": ["water"]},
    "ocean": {"HYPER": ["water"]},
    "tree": {"MERO": ["root", "leaf"]},
    "root": {"HYPER": ["tree"]},
    "fire": {"ANT": ["water", "cold"]},
    "melody": {"HYPER": ["song"]},
    "poem": {"HYPER": ["language"]},
    "word": {"HYPER": ["language"]},
}

MORPHEMES = {
    "melancholy": [("melan-", "prefix", "black", "grc"), ("-chol-", "root", "bile", "grc"), ("-y", "suffix", "state of", "en")],
    "petrichor": [("petra", "root", "rock", "grc"), ("ichor", "root", "fluid", "grc")],
    "cordial": [("cord-", "root", "heart", "la"), ("-ial", "suffix", "relating to", "la")],
    "fragile": [("frag-", "root", "break", "la"), ("-ile", "suffix", "able to", "la")],
    "frail": [("frail", "root", "break", "la")],
    "guard": [("ward", "root", "protect", "gem-pro")],
    "ward": [("ward", "root", "protect", "gem-pro")],
    "hollow": [("hol-", "root", "hole", "ang"), ("-low", "suffix", "characterised by", "en")],
    "melody": [("mel-", "root", "song", "grc"), ("-ody", "suffix", "ode", "grc")],
    "sorrow": [("sor-", "root", "care", "ang"), ("-row", "suffix", "state", "en")],
    "heart": [("heort", "root", "heart", "ang")],
    "language": [("lingua", "root", "tongue", "la"), ("-age", "suffix", "abstract noun", "fr")],
    "nostalgia": [("nost-", "root", "homecoming", "grc"), ("-algia", "suffix", "pain", "grc")],
}

DOUBLETS = [
    ("fragile", "frail", "Latin fragilis"),
    ("guard", "ward", "Proto-Germanic *warduz"),
    ("shirt", "skirt", "Proto-Germanic *skurtijō"),
    ("host", "guest", "Proto-Germanic *gastiz"),
]

# lemma -> ordered (lang, lemma, gloss) ancestors, child first, ending at PIE.
LINEAGES = {
    "melancholy": [("fro", "melancolie", "melancholy"), ("la", "melancholia", "black bile"),
                   ("grc", "melancholia", "black bile"), ("grc", "melas", "black"), ("ine-pro", "*mel-", "dark")],
    "heart": [("ang", "heorte", "heart"), ("gem-pro", "*hertô", "heart"), ("ine-pro", "*ḱḗr", "heart")],
    "bear": [("ang", "beran", "carry"), ("gem-pro", "*beraną", "carry"), ("ine-pro", "*bʰer-", "carry")],
    "cordial": [("la", "cordialis", "heartfelt"), ("la", "cor", "heart"), ("ine-pro", "*ḱḗr", "heart")],
    "fragile": [("la", "fragilis", "breakable"), ("la", "frangere", "to break"), ("ine-pro", "*bʰreg-", "break")],
    "ward": [("gem-pro", "*warduz", "guard"), ("ine-pro", "*war-", "watch")],
    "petrichor": [("grc", "petra", "rock"), ("grc", "ichor", "fluid")],
    "word": [("ang", "word", "word"), ("gem-pro", "*wurdą", "word"), ("ine-pro", "*wérd-", "word")],
    "light": [("ang", "lēoht", "light"), ("gem-pro", "*leuhtaz", "light"), ("ine-pro", "*lewk-", "light")],
    "night": [("ang", "niht", "night"), ("gem-pro", "*nahts", "night"), ("ine-pro", "*nókʷts", "night")],
    "water": [("ang", "wæter", "water"), ("gem-pro", "*watōr", "water"), ("ine-pro", "*wódr̥", "water")],
    "star": [("ang", "steorra", "star"), ("gem-pro", "*sternō", "star"), ("ine-pro", "*h₂stḗr", "star")],
    "root": [("ang", "rōt", "root"), ("gem-pro", "*wrōtiz", "root"), ("ine-pro", "*wrād-", "root")],
    "nostalgia": [("grc", "nostos", "homecoming"), ("grc", "algos", "pain")],
}


def build(schema: Path, out: Path) -> Path:
    # SQ-m7: build to a .tmp file and promote by atomic replace — the old
    # shape unlinked `out` first, so a crash mid-build left a torn seed DB
    # at the asset path and destroyed the previous good one. A failed build
    # now leaves the previous artifact untouched (same DP-P1 shape as
    # build_lexicon.build and slim_from_full.main).
    # SQ-m6: the connection opens with isolation_level=None (autocommit),
    # so every write rides an explicit transaction: _begin_immediate for
    # the insert phase (committed before finalize_db, whose VACUUM cannot
    # run inside a transaction), then finalize_db's own phased commits.
    tmp_out = out.with_name(out.name + ".tmp")
    if tmp_out.exists():
        tmp_out.unlink()
    conn = sqlite3.connect(tmp_out, isolation_level=None)
    try:
        conn.executescript(schema.read_text(encoding="utf-8"))
        _begin_immediate(conn)
        cur = conn.cursor()
        lemma_to_ids: dict[str, list[int]] = {}
        etym_cache: dict[tuple[str, str], int] = {}
        morph_cache: dict[tuple[str, str], int] = {}

        for entry in SEED_WORDS:
            lemma = entry["lemma"]
            cur.execute(
                """INSERT OR IGNORE INTO words
                   (lemma, lemma_lower, pos, ipa, syllable_text, freq_rank, first_era, etymology_summary)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?)""",
                (lemma, lemma.lower(), entry["pos"], entry["ipa"],
                 "·".join(entry["hyph"]), entry["freq"], entry["era"], entry["etym"]),
            )
            cur.execute("SELECT id FROM words WHERE lemma_lower = ? AND pos = ?", (lemma.lower(), entry["pos"]))
            wid = cur.fetchone()[0]
            lemma_to_ids.setdefault(lemma.lower(), []).append(wid)

            for order, (definition, tags, example) in enumerate(entry["senses"]):
                cur.execute(
                    "INSERT INTO senses (word_id, sense_order, definition, tags, example) VALUES (?, ?, ?, ?, ?)",
                    (wid, order, definition, "|".join(tags) or None, example),
                )

            for variant, phones in enumerate(entry["arpabet"]):
                parsed = parse_arpabet(phones.split())
                if not parsed:
                    continue
                cur.execute(
                    """INSERT INTO phonetics (word_id, pron_variant, arpabet, rhyme_key_primary,
                       rhyme_key_tail, vowel_skeleton, tail_vowels, consonant_tail, onset)
                       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                    (wid, variant, parsed["arpabet"], parsed["rhyme_key_primary"],
                     parsed["rhyme_key_tail"], parsed["vowel_skeleton"], parsed["tail_vowels"],
                     parsed["consonant_tail"], parsed["onset"]),
                )
                if variant == 0:
                    cur.execute(
                        "UPDATE words SET syllable_count = ?, stress_pattern = ? WHERE id = ?",
                        (parsed["syllable_count"], parsed["stress_pattern"], wid),
                    )

            if lemma.lower() in MORPHEMES:
                for position, (form, kind, meaning, origin) in enumerate(MORPHEMES[lemma.lower()]):
                    mid = get_or_create_morpheme(cur, morph_cache, form, kind, origin, meaning)
                    cur.execute(
                        "INSERT OR IGNORE INTO word_morphemes (word_id, morpheme_id, position) VALUES (?, ?, ?)",
                        (wid, mid, position),
                    )

        for src_lemma, relations in ONTOLOGY.items():
            for src_id in lemma_to_ids.get(src_lemma.lower(), []):
                for rel_type, targets in relations.items():
                    for target in targets:
                        for dst_id in lemma_to_ids.get(target.lower(), []):
                            if src_id != dst_id:
                                cur.execute(
                                    "INSERT OR IGNORE INTO ontology_edges VALUES (?, ?, ?, 'seed')",
                                    (src_id, dst_id, rel_type),
                                )

        for a_lemma, b_lemma, hint in DOUBLETS:
            for a in lemma_to_ids.get(a_lemma.lower(), []):
                for b in lemma_to_ids.get(b_lemma.lower(), []):
                    if a != b:
                        lo, hi = (a, b) if a < b else (b, a)
                        cur.execute(
                            "INSERT OR IGNORE INTO doublet_pairs (word_id_a, word_id_b, shared_root_hint) VALUES (?, ?, ?)",
                            (lo, hi, hint),
                        )

        for lemma, ancestors in LINEAGES.items():
            for wid in lemma_to_ids.get(lemma.lower(), []):
                child = get_or_create_etym_node(cur, etym_cache, "en", lemma.lower(), word_id=wid)
                for lang,ancestor_lemma, gloss in ancestors:
                    parent = get_or_create_etym_node(cur, etym_cache, lang, ancestor_lemma, gloss=gloss)
                    rel = "inh" if lang in {"ang", "enm", "gem-pro", "ine-pro"} else "bor"
                    if child != parent:
                        cur.execute(
                            "INSERT OR IGNORE INTO etymology_edges (child_id, parent_id, rel_type) VALUES (?, ?, ?)",
                            (child, parent, rel),
                        )
                    if lang == "ine-pro":
                        cur.execute(
                            "INSERT OR IGNORE INTO pie_roots (root_lemma, core_meaning, etym_node_id) VALUES (?, ?, ?)",
                            (ancestor_lemma, gloss, parent),
                        )
                    child = parent

        conn.commit()
        finalize_db(conn)
    except BaseException:
        # Windows cannot unlink a DB held by an open connection (WinError 32);
        # close before removing the partial build (the finally close below
        # is then a no-op).
        conn.close()
        tmp_out.unlink(missing_ok=True)
        raise
    finally:
        conn.close()
    tmp_out.replace(out)
    return out


def main() -> None:
    parser = argparse.ArgumentParser(description="Build the compact offline seed lexicon.db")
    parser.add_argument("--schema", type=Path, default=Path(__file__).with_name("schema.sql"))
    parser.add_argument("--out", type=Path,
                        default=Path(__file__).resolve().parent.parent / "android/app/src/main/assets/lexicon.db")
    args = parser.parse_args()
    args.out.parent.mkdir(parents=True, exist_ok=True)
    db = build(args.schema, args.out)
    print(f"Built seed {db} ({db.stat().st_size / 1024:.1f} KB, {len(SEED_WORDS)} words)")


if __name__ == "__main__":
    main()
