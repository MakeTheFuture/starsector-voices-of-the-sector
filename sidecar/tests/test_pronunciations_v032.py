"""Pronunciation list checks for the release: smooth, hyphen-free spellings and quiet scene breaks."""

from __future__ import annotations

import json

from fastapi.testclient import TestClient

from pronunciations import PronunciationLexicon, strip_scene_breaks
from server import create_app
from tests.test_sidecar import SIDECAR_ROOT, MockExpressiveBackend  # noqa: F401

PRON_PATH = SIDECAR_ROOT / "config" / "pronunciations.json"


def _lexicon() -> PronunciationLexicon:
    return PronunciationLexicon.from_json_file(PRON_PATH)


def test_no_hyphens_in_any_spoken_replacement() -> None:
    data = json.loads(PRON_PATH.read_text(encoding="utf-8"))
    bad = [(e["from"], e["to"]) for e in data["replacements"] if "-" in e["to"] or "\u2010" in e["to"] or "\u2011" in e["to"]]
    assert bad == [], f"hyphenated spoken spellings would be read with pauses: {bad}"


def test_user_locked_and_verified_spellings() -> None:
    lex = _lexicon()
    assert lex.apply("The Persean League") == "The Persian League"
    assert lex.apply("the Luddic Path and the Luddic Church") == "the Luddick Path and the Luddick Church"
    assert lex.apply("High Hegemon Baikal Daud of the Hegemony") == "High Hejemon Bykahl Dowd of the Hejemony"
    assert lex.apply("Tri-Tachyon, TriTachyon and Tri-Tach") == "Try tachyon, Try tachyon and Try tack"


def test_major_lore_words_are_smooth() -> None:
    lex = _lexicon()
    expected = {
        "Macario": "Mahkahreeo",
        "Andrada": "Ahndrahdah",
        "Sindrian": "Sindreean",
        "Sindria": "Sindreeuh",
        "Kanta": "Kahntah",
        "Galatia": "Gahlayshuh",
        "Coureuse": "Kooruhz",
        "Askonia": "Askohneeuh",
        "Yaribay": "Yahreebay",
        "Siyavong": "Seeyahvong",
        "Arroyo": "Ahroyo",
        "Sebestyen": "Sehbestyen",
        "Jangala": "Jahngahlah",
        "Diktat": "Diktatt",
        "Ludd": "Lud",
        "Gens": "Jenz",
        "Rao": "Row",
        "Menes": "Mehnehs",
        "TriPad": "Try pad",
        "Dolos": "Dohlos",
        "Cydonia": "Sydohneea",
        "Demarchon": "Deemarkon",
        "Glamor-Rotanev": "Glamor Rotanev",
        "MuniSec": "Myoonisek",
    }
    for src, dst in expected.items():
        assert lex.apply(src) == dst, src
    # Possessives still match
    assert lex.apply("Andrada's Diktat") == "Ahndrahdah's Diktatt"


def test_ship_marks_and_legion_numbers() -> None:
    lex = _lexicon()
    assert lex.apply("Onslaught Mk.I") == "Onslaught Mark One"
    assert lex.apply("Dominator Mk.II") == "Dominator Mark Two"
    assert lex.apply("Eagle Mk.III") == "Eagle Mark Three"
    assert lex.apply("Onslaught Mk. I") == "Onslaught Mark One"
    assert lex.apply("Legion XIV battlegroup") == "Legion Fourteenth battlegroup"
    assert lex.apply("xiv") == "xiv"


def test_scene_breaks_are_silenced() -> None:
    lex = _lexicon()
    assert lex.apply("* * *") == ""
    assert lex.apply("***") == ""
    assert lex.apply("  *  *  *  ") == ""
    assert lex.apply("Before.\n* * *\nAfter.") == "Before.\nAfter."
    assert lex.apply("Before. * * * After.") == "Before. After."
    assert strip_scene_breaks("5*3*2") == "5*3*2"
    assert strip_scene_breaks("Plain line.") == "Plain line."


def test_scene_break_request_returns_silence_without_speaking() -> None:
    backend = MockExpressiveBackend()
    app = create_app(backend=backend)
    with TestClient(app) as client:
        r = client.post("/v1/speak", json={"text": "* * *", "is_narrator": True})
        assert r.status_code == 200
        assert r.headers.get("X-Voiceover-Cache") == "SILENT"
        s = client.post("/v1/speak/stream", json={"text": "* * *", "is_narrator": True})
        assert s.status_code == 200
        assert s.headers.get("X-Voiceover-Cache") == "SILENT"
        assert set(s.content) <= {0}
    assert backend.calls == []
