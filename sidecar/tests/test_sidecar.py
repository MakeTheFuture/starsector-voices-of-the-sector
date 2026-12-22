"""Comprehensive unit tests for the Voices of the Sector Voice Engine."""

from __future__ import annotations

import io
import math
import struct
import sys
import threading
import time
import wave
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

SIDECAR_ROOT = Path(__file__).resolve().parents[1]
if str(SIDECAR_ROOT) not in sys.path:
    sys.path.insert(0, str(SIDECAR_ROOT))

from backends.base import SynthesisResult, SynthesisStream, TTSBackend, pcm16_to_wav, wav_to_pcm16
from cache import DiskAudioCache
from pronunciations import PronunciationLexicon, normalize_credits, speak_credits
from server import create_app
from voice_catalog import VoiceCatalog, VoiceProfile


def _make_sine_wav(duration_s: float = 0.25, sample_rate: int = 24000) -> bytes:
    n_samples = int(duration_s * sample_rate)
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(sample_rate)
        frames = bytearray()
        for i in range(n_samples):
            val = int(8000 * math.sin(2.0 * math.pi * 440.0 * i / sample_rate))
            frames += struct.pack("<h", val)
        wf.writeframes(bytes(frames))
    return buf.getvalue()


class MockExpressiveBackend(TTSBackend):
    def __init__(self) -> None:
        self.calls: list[tuple[str, str, str]] = []

    @property
    def name(self) -> str:
        return "mock-qwen3-tts-1.7b"

    def health_info(self) -> dict[str, object]:
        return {
            "backend": self.name,
            "device": "mock-cuda:0",
            "cuda_available": True,
            "gpu_name": "Mock RTX 4090",
            "vram_gb": 24.0,
        }

    def synthesize(
        self,
        *,
        text: str,
        profile: VoiceProfile,
        emotion: str = "neutral",
    ) -> SynthesisResult:
        self.calls.append((text, profile.voice_id, emotion))
        return SynthesisResult(
            wav_bytes=_make_sine_wav(0.25, 24000),
            sample_rate=24000,
            duration_seconds=0.25,
        )


def test_pronunciation_lexicon_verified_lore_terms() -> None:
    lexicon = PronunciationLexicon.from_json_file(SIDECAR_ROOT / "config" / "pronunciations.json")
    assert lexicon.rule_count >= 30

    line1 = "By order of High Hegemon Baikal Daud, all Hegemony patrols in Chicomoztoc are on alert."
    rewritten1 = lexicon.apply(line1)
    assert "Hejemon" in rewritten1
    assert "Hejemony" in rewritten1
    assert "Cheekomoztok" in rewritten1
    assert "Hegemony" not in rewritten1

    line2 = "Tri-Tachyon Corporation values discretion. The Hegemony's fleets are an inconvenience."
    rewritten2 = lexicon.apply(line2)
    assert "Try tachyon" in rewritten2
    assert "Hejemony's" in rewritten2

    # Ensure normal English words are never corrupted
    normal = "The merchant ship docked safely at the orbital station with supplies."
    assert lexicon.apply(normal) == normal


def test_voice_catalog_named_npcs_ai_and_determinism() -> None:
    catalog = VoiceCatalog.from_json_file(SIDECAR_ROOT / "config" / "voices.json")

    assert catalog.resolve(person_id="daud").voice_id == "npc_daud"
    assert catalog.resolve(person_id="baird").voice_id == "npc_baird"
    assert catalog.resolve(person_id="sebestyen").voice_id == "npc_sebestyen"
    assert catalog.resolve(person_id="cotton").voice_id == "npc_cotton"
    assert catalog.resolve(person_id="kanta").voice_id == "npc_kanta"
    assert catalog.resolve(person_id="arroyo").voice_id == "npc_arroyo"
    assert catalog.resolve(person_id="reynard_hannan").voice_id == "npc_reynard_hannan"
    assert catalog.resolve(is_narrator=True).voice_id == "narrator_default"

    assert catalog.resolve(is_ai_core=True, ai_core_id="alpha_core").voice_id == "ai_alpha"
    assert catalog.resolve(is_ai_core=True, ai_core_id="beta_core").voice_id == "ai_beta"
    assert catalog.resolve(is_ai_core=True, ai_core_id="gamma_core").voice_id == "ai_gamma"
    assert catalog.resolve(is_ai_core=True, ai_core_id="omega_core").voice_id == "ai_omega"

    # Deterministic per-person lock for generic officers
    v1 = catalog.resolve(person_id="gen_officer_42", faction="hegemony", archetype="soldier", gender="male")
    v2 = catalog.resolve(person_id="gen_officer_42", faction="hegemony", archetype="soldier", gender="male")
    assert v1.voice_id == v2.voice_id
    assert v1.voice_id.startswith("hegemony_soldier_m")


def test_disk_cache_hit_and_miss(tmp_path: Path) -> None:
    cache = DiskAudioCache(tmp_path / "clips")
    key = cache.make_key("npc_daud", "neutral", "Hold position.", "qwen3-tts-1.7b")
    assert cache.get(key) is None
    wav = _make_sine_wav(0.1)
    cache.put(key, wav)
    assert cache.get(key) == wav
    stats = cache.stats()
    assert stats.entries == 1
    assert stats.hits == 1
    assert stats.misses == 1


def test_fastapi_health_voices_and_speak_cache_lifecycle(tmp_path: Path) -> None:
    mock_backend = MockExpressiveBackend()
    app = create_app(backend=mock_backend, cache_dir=tmp_path / "audio_cache")
    client = TestClient(app)

    r_health = client.get("/health")
    assert r_health.status_code == 200
    body = r_health.json()
    assert body["status"] == "ok"
    assert body["engine"]["backend"] == "mock-qwen3-tts-1.7b"
    assert body["lexicon_rules"] >= 30

    r_voices = client.get("/v1/voices")
    assert r_voices.status_code == 200
    assert "npc_daud" in r_voices.json()["profiles"]

    payload = {
        "text": "The Hegemony and Tri-Tachyon both watch this gate.",
        "person_id": "daud",
        "speaker_name": "High Hegemon Baikal Daud",
        "faction": "hegemony",
        "archetype": "soldier",
        "gender": "male",
    }

    # First call -> MISS, synthesizes with rewritten phonetic text
    r1 = client.post("/v1/speak", json=payload)
    assert r1.status_code == 200
    assert r1.headers["X-Voiceover-Cache"] == "MISS"
    assert r1.headers["X-Voiceover-Voice-Id"] == "npc_daud"
    assert r1.content[:4] == b"RIFF"
    assert len(mock_backend.calls) == 1
    spoken_sent, vid, _emo = mock_backend.calls[0]
    assert "Hejemony" in spoken_sent
    assert "Try tachyon" in spoken_sent
    assert vid == "npc_daud"

    # Second identical call -> HIT, does NOT call backend again
    r2 = client.post("/v1/speak", json=payload)
    assert r2.status_code == 200
    assert r2.headers["X-Voiceover-Cache"] == "HIT"
    assert r2.content == r1.content
    assert len(mock_backend.calls) == 1


def test_ignore_endpoints_add_list_remove_clear_and_persist(tmp_path: Path) -> None:
    ignore_file = tmp_path / "ignored_lines.json"
    app = create_app(backend=MockExpressiveBackend(), cache_dir=tmp_path / "audio_cache", ignore_path=ignore_file)
    client = TestClient(app)

    assert client.get("/v1/ignore").json() == {"count": 0, "lines": []}

    line = 'Docking clearance granted.   Proceed to  the "assigned" berth.'
    r_add = client.post("/v1/ignore", json={"text": line})
    assert r_add.status_code == 200
    assert r_add.json() == {"added": True, "count": 1}

    # Duplicate (different whitespace/case/curly quotes) is not added twice
    r_dup = client.post("/v1/ignore", json={"text": "docking clearance granted. proceed to the \u201cassigned\u201d berth."})
    assert r_dup.json()["added"] is False
    assert r_dup.json()["count"] == 1

    client.post("/v1/ignore", json={"text": "Second line."})
    listed = client.get("/v1/ignore").json()
    assert listed["count"] == 2
    assert listed["lines"][0]["text"] == 'Docking clearance granted. Proceed to the "assigned" berth.'
    assert listed["lines"][0]["added"].endswith("Z")

    # File is human-readable pretty JSON and survives a restart
    import json as _json

    on_disk = _json.loads(ignore_file.read_text(encoding="utf-8"))
    assert len(on_disk["lines"]) == 2
    assert "\n  " in ignore_file.read_text(encoding="utf-8")
    client2 = TestClient(create_app(backend=MockExpressiveBackend(), cache_dir=tmp_path / "c2", ignore_path=ignore_file))
    assert client2.get("/v1/ignore").json()["count"] == 2

    # Remove one (unignore) -- matching is normalized
    r_del = client.delete("/v1/ignore", params={"text": "SECOND   line."})
    assert r_del.json() == {"removed": 1, "count": 1}
    assert client.delete("/v1/ignore", params={"text": "never added"}).json()["removed"] == 0

    # Clear all
    r_clear = client.delete("/v1/ignore")
    assert r_clear.json() == {"removed": 1, "count": 0}
    assert client.get("/v1/ignore").json()["count"] == 0
    assert client.post("/v1/ignore", json={"text": ""}).status_code == 422


def test_startup_preload_runs_only_when_enabled(tmp_path: Path) -> None:
    class PreloadBackend(MockExpressiveBackend):
        def __init__(self) -> None:
            super().__init__()
            self.preloaded = threading.Event()

        def preload(self) -> str:
            self.preloaded.set()
            return "models preloaded on Mock RTX"

    # Default with injected mock backend: skipped (unit-test safe)
    b1 = PreloadBackend()
    with TestClient(create_app(backend=b1, cache_dir=tmp_path / "a", ignore_path=tmp_path / "i1.json")) as c1:
        assert c1.get("/health").json()["ready"] is True
    assert not b1.preloaded.is_set()

    # Explicit preload=True runs it in the background and reports ready
    b2 = PreloadBackend()
    app2 = create_app(backend=b2, cache_dir=tmp_path / "b", ignore_path=tmp_path / "i2.json", preload=True)
    with TestClient(app2) as c2:
        assert b2.preloaded.wait(timeout=5)
        for _ in range(100):
            if app2.state.ready:
                break
            time.sleep(0.02)
        assert c2.get("/health").json()["ready"] is True
        assert c2.get("/health").json()["version"] == "0.4.0"

    # VOICEOVER_PRELOAD=0 disables it
    b3 = PreloadBackend()
    with TestClient(create_app(backend=b3, cache_dir=tmp_path / "c", ignore_path=tmp_path / "i3.json", preload=False)):
        pass
    assert not b3.preloaded.is_set()


# ---------------------------------------------------------------------------
# v0.2.0: credits speech rules
# ---------------------------------------------------------------------------


@pytest.mark.parametrize(
    "raw, spoken",
    [
        ("1,048,494¢", "1 million credits"),
        ("1,111,222¢", "1.1 million credits"),
        ("2,480,000¢", "2.5 million credits"),
        ("1,000,000¢", "1 million credits"),
        ("999,999¢", "1 million credits"),
        ("75,000¢", "75 thousand credits"),
        ("142,850¢", "143 thousand credits"),
        ("10,000¢", "10 thousand credits"),
        ("9,999¢", "9,999 credits"),
        ("2,500¢", "2,500 credits"),
        ("750¢", "750 credits"),
        ("1¢", "1 credit"),
        ("3,200,000,000¢", "3.2 billion credits"),
    ],
)
def test_credit_amounts_are_spoken_short(raw: str, spoken: str) -> None:
    assert normalize_credits(raw) == spoken


def test_credit_rules_inside_sentences_and_stray_cent_signs() -> None:
    assert normalize_credits("You have 1,048,494¢ available.") == "You have 1 million credits available."
    assert normalize_credits("You have 1,111,222¢ available.") == "You have 1.1 million credits available."
    assert normalize_credits("It costs 75,000¢.") == "It costs 75 thousand credits."
    assert normalize_credits("Pay 2,500 ¢ now") == "Pay 2,500 credits now"
    # the number "credits" form follows the same rules
    assert normalize_credits("You have 1,048,494 credits.") == "You have 1 million credits."
    assert normalize_credits("A fee of 142,850 credits") == "A fee of 143 thousand credits"
    # already-spoken amounts and ordinary text are left alone
    assert normalize_credits("You have 1.5 million credits.") == "You have 1.5 million credits."
    assert normalize_credits("No money talk here.") == "No money talk here."
    # a stray cent sign never glues onto the next word ("available" -> "a-label")
    out = normalize_credits("balance ¢available")
    assert "¢" not in out
    assert "credits available" in out
    assert "¢" not in normalize_credits("What is ¢ worth?")
    assert speak_credits(0) == "0 credits"


def test_lexicon_apply_runs_credit_rules_before_lore_rewrites() -> None:
    lexicon = PronunciationLexicon.from_json_file(SIDECAR_ROOT / "config" / "pronunciations.json")
    out = lexicon.apply("The Hegemony paid 1,048,494¢ to Tri-Tachyon.")
    assert "Hejemony" in out
    assert "1 million credits" in out
    assert "¢" not in out


def test_speak_sends_rounded_credits_to_the_voice_model(tmp_path: Path) -> None:
    backend = MockExpressiveBackend()
    client = TestClient(create_app(backend=backend, cache_dir=tmp_path / "ac", ignore_path=tmp_path / "i.json"))
    r = client.post("/v1/speak", json={"text": "You have 1,048,494¢ available.", "is_narrator": True})
    assert r.status_code == 200
    assert backend.calls[0][0] == "You have 1 million credits available."


# ---------------------------------------------------------------------------
# v0.2.0: Narrator voices
# ---------------------------------------------------------------------------

NARRATOR_IDS = [
    "narrator_default",
    "narrator_female_calm",
    "narrator_gritty_veteran",
    "narrator_ship_ai",
    "narrator_noir_spacer",
]


def test_narrator_presets_exist_and_are_selectable() -> None:
    catalog = VoiceCatalog.from_json_file(SIDECAR_ROOT / "config" / "voices.json")
    names = {
        "narrator_default": "Sector Narrator",
        "narrator_female_calm": "Calm Female Narrator",
        "narrator_gritty_veteran": "Gritty Veteran",
        "narrator_ship_ai": "Ship AI / TriPad",
        "narrator_noir_spacer": "Noir Spacer",
    }
    for vid in NARRATOR_IDS:
        profile = catalog.get(vid)
        assert profile is not None, vid
        assert profile.archetype == "narrator"
        assert profile.display_name == names[vid]
        assert profile.instruct and profile.ref_text
        assert catalog.resolve(is_narrator=True, requested_voice_id=vid).voice_id == vid

    # unknown ids and non-narrator voices never hijack the Narrator
    assert catalog.resolve(is_narrator=True).voice_id == "narrator_default"
    assert catalog.resolve(is_narrator=True, requested_voice_id="nope").voice_id == "narrator_default"
    assert catalog.resolve(is_narrator=True, requested_voice_id="npc_daud").voice_id == "narrator_default"
    # characters still resolve as before
    assert catalog.resolve(person_id="daud").voice_id == "npc_daud"


def test_speak_uses_selected_narrator_voice(tmp_path: Path) -> None:
    backend = MockExpressiveBackend()
    client = TestClient(create_app(backend=backend, cache_dir=tmp_path / "ac", ignore_path=tmp_path / "i.json"))
    r = client.post(
        "/v1/speak",
        json={"text": "The station looms.", "is_narrator": True, "voice_id": "narrator_noir_spacer"},
    )
    assert r.headers["X-Voiceover-Voice-Id"] == "narrator_noir_spacer"
    assert backend.calls[0][1] == "narrator_noir_spacer"


# ---------------------------------------------------------------------------
# v0.2.0: streaming endpoint, timing logs, cache
# ---------------------------------------------------------------------------


class StreamingMockBackend(MockExpressiveBackend):
    """Yields three 0.1 s PCM chunks, like the real streaming engine."""

    def synthesize_stream(self, *, text: str, profile: VoiceProfile, emotion: str = "neutral") -> SynthesisStream:
        self.calls.append((text, profile.voice_id, emotion))
        chunk = b"\x01\x02" * 2400  # 0.1 s at 24 kHz

        def _chunks():
            for _ in range(3):
                yield chunk

        return SynthesisStream(_chunks(), 24000)


def test_stream_endpoint_miss_then_hit_and_cache_shared_with_speak(tmp_path: Path, caplog: pytest.LogCaptureFixture) -> None:
    backend = StreamingMockBackend()
    client = TestClient(create_app(backend=backend, cache_dir=tmp_path / "ac", ignore_path=tmp_path / "i.json"))
    payload = {"text": "Your fleet approaches Jangala Station.", "is_narrator": True}

    with caplog.at_level("INFO", logger="starsector_voiceover"):
        r1 = client.post("/v1/speak/stream", json=payload)
    assert r1.status_code == 200
    assert r1.headers["X-Voiceover-Cache"] == "MISS"
    assert r1.headers["X-Sample-Rate"] == "24000"
    assert r1.headers["content-type"].startswith("application/octet-stream")
    assert len(r1.content) == 3 * 4800
    assert r1.content[:2] == b"\x01\x02"  # raw PCM, no WAV header
    assert len(backend.calls) == 1

    # timing log line carries every field
    line = next(rec.getMessage() for rec in caplog.records if "endpoint=stream" in rec.getMessage())
    for field in ("voice_id=narrator_default", "chars=38", "cache=MISS", "t_first_chunk_ms=", "t_total_ms=", "audio_s=0.30"):
        assert field in line, (field, line)

    # the finished line is in the shared cache -> HIT on stream and on /v1/speak, no regeneration
    r2 = client.post("/v1/speak/stream", json=payload)
    assert r2.headers["X-Voiceover-Cache"] == "HIT"
    assert r2.headers["X-Sample-Rate"] == "24000"
    assert r2.content == r1.content
    r3 = client.post("/v1/speak", json=payload)
    assert r3.headers["X-Voiceover-Cache"] == "HIT"
    pcm, sr = wav_to_pcm16(r3.content)
    assert sr == 24000 and pcm == r1.content
    assert len(backend.calls) == 1


def test_stream_endpoint_default_backend_slices_full_synthesis(tmp_path: Path) -> None:
    backend = MockExpressiveBackend()  # no native streaming: base class slices the finished line
    client = TestClient(create_app(backend=backend, cache_dir=tmp_path / "ac", ignore_path=tmp_path / "i.json"))
    r = client.post("/v1/speak/stream", json={"text": "Hold position.", "voice_id": "npc_daud"})
    assert r.status_code == 200
    assert r.headers["X-Voiceover-Cache"] == "MISS"
    assert len(r.content) == 0.25 * 24000 * 2
    assert client.post("/v1/speak/stream", json={"text": "  ", "is_narrator": True}).status_code in (400, 422)


def test_speak_logs_timing_fields(tmp_path: Path, caplog: pytest.LogCaptureFixture) -> None:
    client = TestClient(create_app(backend=MockExpressiveBackend(), cache_dir=tmp_path / "ac", ignore_path=tmp_path / "i.json"))
    with caplog.at_level("INFO", logger="starsector_voiceover"):
        client.post("/v1/speak", json={"text": "Hello there.", "is_narrator": True})
    line = next(rec.getMessage() for rec in caplog.records if "endpoint=speak" in rec.getMessage())
    for field in ("voice_id=", "chars=12", "cache=MISS", "t_first_chunk_ms=", "t_total_ms=", "audio_s=0.25"):
        assert field in line, (field, line)


def test_disk_cache_creates_missing_parent_folders(tmp_path: Path) -> None:
    cache = DiskAudioCache(tmp_path / "clips")
    import shutil

    shutil.rmtree(tmp_path / "clips")  # folder disappears after startup (e.g. user cleared it)
    key = cache.make_key("v", "neutral", "x", "b")
    cache.put(key, _make_sine_wav(0.05))
    assert cache.get(key) is not None


def test_synthesis_stream_collects_full_wav() -> None:
    pcm = b"\x10\x00" * 4800
    s = SynthesisStream(iter([pcm[:3000], pcm[3000:]]), 24000)
    got = b"".join(s)
    assert got == pcm
    assert s.finished and s.first_chunk_ms is not None and s.total_ms is not None
    assert s.duration_seconds == pytest.approx(0.2)
    assert wav_to_pcm16(s.wav_bytes()) == (pcm, 24000)
    assert pcm16_to_wav(pcm)[:4] == b"RIFF"


# ---------------------------------------------------------------------------
# v0.2.0: fast (CUDA-graph) Voice Engine wiring, tested with stand-in models
# ---------------------------------------------------------------------------


def _install_fake_models(monkeypatch: pytest.MonkeyPatch, tmp_path: Path, with_faster: bool):
    import types

    import backends.qwen_backend as qb

    events: list[str] = []

    class FakeDesign:
        @classmethod
        def from_pretrained(cls, name, **kw):
            events.append(f"design:{name}")
            return cls()

        def generate_voice_design(self, text, language, instruct, **kw):
            events.append("design_generate")
            return [[0.0] * 10], 24000

    class FakeStock:
        @classmethod
        def from_pretrained(cls, name, **kw):
            events.append(f"stock:{name}")
            return cls()

        def create_voice_clone_prompt(self, ref_audio, ref_text):
            return "prompt"

        def generate_voice_clone(self, text, language, voice_clone_prompt, **kw):
            events.append(f"stock_generate:{text}")
            return [[0.1] * 2400], 24000

    qwen_tts = types.ModuleType("qwen_tts")
    qwen_tts.Qwen3TTSModel = type("Qwen3TTSModel", (), {})  # replaced below per-name
    models = {"VoiceDesign": FakeDesign, "Base": FakeStock}

    class Router:
        @staticmethod
        def from_pretrained(name, **kw):
            return models["VoiceDesign" if "VoiceDesign" in name else "Base"].from_pretrained(name, **kw)

    qwen_tts.Qwen3TTSModel = Router
    monkeypatch.setitem(sys.modules, "qwen_tts", qwen_tts)

    class FakeFaster:
        @classmethod
        def from_pretrained(cls, name, device=None, dtype=None, **kw):
            events.append(f"faster:{name}:{device}")
            return cls()

        def generate_voice_clone(self, text, language, ref_audio, ref_text, xvec_only=False, **kw):
            events.append(f"faster_generate:{text}")
            return [[0.1] * 2400], 24000

        def generate_voice_clone_streaming(self, text, language, ref_audio, ref_text, chunk_size=12, xvec_only=False, **kw):
            events.append(f"faster_stream:{text}:{chunk_size}:{xvec_only}")
            for _ in range(3):
                yield [0.1] * 2400, 24000, {}

    if with_faster:
        fmod = types.ModuleType("faster_qwen3_tts")
        fmod.FasterQwen3TTS = FakeFaster
        monkeypatch.setitem(sys.modules, "faster_qwen3_tts", fmod)
    else:
        monkeypatch.setitem(sys.modules, "faster_qwen3_tts", None)  # import raises ImportError

    sf = types.ModuleType("soundfile")

    def _write(path, data, sr, subtype=None):
        Path(path).write_bytes(pcm16_to_wav(b"\x00\x00" * 100, sr))

    sf.write = _write
    monkeypatch.setitem(sys.modules, "soundfile", sf)

    def _pcm(samples):
        return b"".join(struct.pack("<h", int(max(-1.0, min(1.0, s)) * 32767)) for s in samples)

    monkeypatch.setattr(qb, "_float_chunk_to_pcm16_bytes", _pcm)
    monkeypatch.setattr(qb.QwenTTSBackend, "_torch_dtype", lambda self: "bf16")
    return qb, events


def _profile(voice_id: str = "narrator_default") -> VoiceProfile:
    return VoiceCatalog.from_json_file(SIDECAR_ROOT / "config" / "voices.json").profiles[voice_id]


def test_fast_backend_loads_faster_model_warms_up_and_streams(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    qb, events = _install_fake_models(monkeypatch, tmp_path, with_faster=True)
    backend = qb.QwenTTSBackend(ref_dir=tmp_path / "deep" / "refs")
    backend.warmup_profiles = [_profile()]

    msg = backend.preload()
    assert "fast mode" in msg
    assert any(e.startswith("design:Qwen/Qwen3-TTS-12Hz-1.7B-VoiceDesign") for e in events)
    assert any(e.startswith("faster:Qwen/Qwen3-TTS-12Hz-1.7B-Base:cuda:0") for e in events)
    # reference clip for the default Narrator is created in a folder that did not exist yet
    assert (tmp_path / "deep" / "refs" / "narrator_default.wav").is_file()
    # one-word warm-up so graphs are captured at startup
    assert "faster_stream:Ready.:8:False" in events
    assert "faster_generate:Ready." in events
    assert backend.health_info()["fast_mode"] is True

    # streaming yields PCM16 chunks (0.1 s each) then the full WAV is available for the cache
    s = backend.synthesize_stream(text="Hello.", profile=_profile())
    chunks = list(s)
    assert len(chunks) == 3 and all(len(c) == 4800 for c in chunks)
    assert "faster_stream:Hello.:8:False" in events
    assert wav_to_pcm16(s.wav_bytes())[1] == 24000

    # non-streaming /v1/speak path also uses the fast model
    res = backend.synthesize(text="Short line.", profile=_profile())
    assert "faster_generate:Short line." in events
    assert res.wav_bytes[:4] == b"RIFF" and res.sample_rate == 24000


def test_backend_falls_back_to_standard_model_without_faster_package(monkeypatch: pytest.MonkeyPatch, tmp_path: Path) -> None:
    qb, events = _install_fake_models(monkeypatch, tmp_path, with_faster=False)
    backend = qb.QwenTTSBackend(ref_dir=tmp_path / "refs")
    backend.warmup_profiles = [_profile()]

    msg = backend.preload()
    assert "standard mode" in msg
    assert any(e.startswith("stock:Qwen/Qwen3-TTS-12Hz-1.7B-Base") for e in events)
    assert not any(e.startswith("faster") for e in events)

    s = backend.synthesize_stream(text="Hello.", profile=_profile())  # still works: whole line, then slices
    assert len(b"".join(s)) == 4800
    assert backend.health_info()["fast_mode"] is False
    assert backend.synthesize(text="Again.", profile=_profile()).sample_rate == 24000


def test_transformers_compat_shim_wraps_static_layer(monkeypatch: pytest.MonkeyPatch) -> None:
    import types

    import backends.qwen_backend as qb

    seen: list[tuple] = []

    class StaticLayer:
        def lazy_initialization(self, key_states):
            seen.append((key_states,))
            return "ok"

    cache_utils = types.ModuleType("transformers.cache_utils")
    cache_utils.StaticLayer = StaticLayer
    transformers = types.ModuleType("transformers")
    monkeypatch.setitem(sys.modules, "transformers", transformers)
    monkeypatch.setitem(sys.modules, "transformers.cache_utils", cache_utils)
    monkeypatch.setattr(qb, "_compat_patched", False)

    assert qb.apply_transformers_compat_shim() is True
    # newer callers pass an extra argument; the shim drops it
    assert StaticLayer().lazy_initialization("k", "extra", more=1) == "ok"
    assert seen == [("k",)]
    # applying twice must not wrap twice
    assert qb.apply_transformers_compat_shim() is True
    assert StaticLayer().lazy_initialization("k2", "x") == "ok"



# ---------------------------------------------------------------------------
# v0.3.0: quiet console, friendly messages, player-ready launchers
# ---------------------------------------------------------------------------

import console_quiet  # noqa: E402

NOISY_LINES = [
    "SoX could not be found!\n\n    If you do not have SoX, proceed here:\n     - - - http://sox.sourceforge.net/ - - -\n",
    "Warning: flash-attn is not installed. Will only run the manual PyTorch version.\n",
    "`torch_dtype` is deprecated! Use `dtype` instead!\n",
    "speaker_encoder_config is None. Initializing speaker_encoder model with default values\n",
    "talker_config is None. Initializing talker model with default values\n",
    "code_predictor_config is None. Initializing code_predictor model with default values\n",
    "encoder_config is None. Initializing encoder with default values\n",
    "decoder_config is None. Initializing decoder with default values\n",
]


@pytest.mark.parametrize("line", NOISY_LINES)
def test_console_quiet_drops_known_harmless_notes(line):
    assert console_quiet.is_noise(line)
    sink = io.StringIO()
    stream = console_quiet.NoiseFilterStream(sink)
    stream.write(line)
    assert sink.getvalue() == ""
    assert stream.dropped == 1


def test_console_quiet_never_hides_real_errors():
    sink = io.StringIO()
    stream = console_quiet.NoiseFilterStream(sink)
    real = [
        "Traceback (most recent call last):\n",
        '  File "server.py", line 1, in <module>\n',
        "RuntimeError: CUDA out of memory\n",
        "[Voices of the Sector] Voice Engine READY! You can launch Starsector now.\n",
        "ERROR: Could not load the model weights\n",
    ]
    for line in real:
        assert not console_quiet.is_noise(line)
        stream.write(line)
    assert sink.getvalue() == "".join(real)
    assert stream.dropped == 0


def test_console_quiet_print_style_noise_leaves_no_blank_line():
    sink = io.StringIO()
    stream = console_quiet.NoiseFilterStream(sink)
    # print() writes the text and the line ending as two separate writes
    stream.write("flash-attn is not installed. Falling back.")
    stream.write("\n")
    stream.write("real line")
    stream.write("\n")
    assert sink.getvalue() == "real line\n"


def test_console_quiet_install_is_idempotent_and_keeps_streams_working(monkeypatch):
    monkeypatch.setattr(console_quiet, "_installed", False)
    out, err = io.StringIO(), io.StringIO()
    monkeypatch.setattr(sys, "stdout", out)
    monkeypatch.setattr(sys, "stderr", err)
    assert console_quiet.install() is True
    assert console_quiet.install() is False
    print("hello player")
    print("SoX could not be found!")
    sys.stderr.write("something went wrong\n")
    assert out.getvalue() == "hello player\n"
    assert err.getvalue() == "something went wrong\n"


def test_friendly_start_up_messages(tmp_path, capsys):
    class FriendlyBackend(MockExpressiveBackend):
        def describe_target(self) -> str:
            return "NVIDIA GeForce RTX 4090 (Fast Mode)"

        def preload(self) -> str:
            return "models preloaded"

    app = create_app(
        backend=FriendlyBackend(), cache_dir=tmp_path / "c", ignore_path=tmp_path / "i.json", preload=True
    )
    with TestClient(app):
        for _ in range(200):
            if app.state.ready:
                break
            time.sleep(0.02)
        time.sleep(0.05)
    out = capsys.readouterr().out
    assert "[Voices of the Sector] Starting Voice Engine..." in out
    assert "[Voices of the Sector] Loading voices onto NVIDIA GeForce RTX 4090 (Fast Mode)..." in out
    assert (
        "[Voices of the Sector] Voice Engine READY! You can launch Starsector now. Close this window anytime to stop."
        in out
    )
    for jargon in ("uvicorn", "CUDA", "TTS", "sidecar", "http", "localhost"):
        assert jargon.lower() not in out.lower()


def test_health_reports_version_0_4_0(tmp_path):
    with TestClient(create_app(backend=MockExpressiveBackend(), cache_dir=tmp_path / "c", ignore_path=tmp_path / "i.json")) as c:
        assert c.get("/health").json()["version"] == "0.4.0"


def test_default_backend_target_description_is_plain():
    assert MockExpressiveBackend().describe_target() == "your computer"


def test_launchers_set_up_player_install_with_graphics_card_support_and_keep_the_backslash_fix():
    bat = (SIDECAR_ROOT / "start_voice_engine.bat").read_text(encoding="utf-8")
    ps1 = (SIDECAR_ROOT / "start_voice_engine.ps1").read_text(encoding="utf-8")
    assert 'if "%SCRIPT_DIR:~-1%"=="\\" set "SCRIPT_DIR=%SCRIPT_DIR:~0,-1%"' in bat
    # the developer test setup shortcut is gone from both launchers
    assert "starsector-voiceover-bench" not in bat and "BENCH_VENV" not in bat
    assert "starsector-voiceover-bench" not in ps1 and "BenchVenv" not in ps1
    # first-time setup installs the NVIDIA graphics card build explicitly, then the voice software
    for text in (bat, ps1):
        assert "https://download.pytorch.org/whl/cu124" in text
        assert text.index("cu124") < text.index("[qwen]")
        assert "--port 18421" in text or "$Port" in text
    # no if/else blocks in the batch file, so no stray ")" can ever break it
    assert not any(line.rstrip().endswith("(") or line.strip().startswith(")") for line in bat.splitlines())
    assert "C:\\Users\\User" not in ps1
    spoken = "\n".join(ln for ln in bat.splitlines() if ln.strip().lower().startswith("echo"))
    for jargon in ("venv", "cuda", "tts", "pytorch", "sidecar", "localhost"):
        assert jargon not in spoken.lower(), jargon
