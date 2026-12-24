"""v0.4.0 tests: ready-made bundled voices, Quality/Fast voice model choice, Ship Radio Effect,
saved audio size limit, pronunciation changes refreshing saved clips, and release files."""

from __future__ import annotations

import io
import json
import os
import shutil
import sys
import time
import wave
from pathlib import Path

import numpy as np
import pytest
from fastapi.testclient import TestClient

SIDECAR_ROOT = Path(__file__).resolve().parents[1]
if str(SIDECAR_ROOT) not in sys.path:
    sys.path.insert(0, str(SIDECAR_ROOT))

from backends.base import wav_to_pcm16
from cache import DiskAudioCache, pronunciations_fingerprint
from radio_fx import RadioEffect, apply_radio_effect_wav
from server import create_app
from test_sidecar import MockExpressiveBackend, _install_fake_models, _make_sine_wav, _profile

ROOT = SIDECAR_ROOT.parent


def _app(tmp_path, backend=None, **kw):
    return create_app(
        backend=backend or MockExpressiveBackend(),
        cache_dir=tmp_path / "cache",
        ignore_path=tmp_path / "ignored.json",
        **kw,
    )


# ----------------------------------------------------------------------------- bundled voices + lazy voice creation


def _bundled(tmp_path, voice_id="narrator_default", text="A neutral sample sentence for this voice."):
    d = tmp_path / "bundled"
    d.mkdir(exist_ok=True)
    (d / f"{voice_id}.wav").write_bytes(_make_sine_wav(0.3))
    (d / f"{voice_id}.txt").write_text(text, encoding="utf-8")
    return d


def test_bundled_narrator_skips_voice_creation_model_at_startup(monkeypatch, tmp_path):
    qb, events = _install_fake_models(monkeypatch, tmp_path, with_faster=True)
    bundled = _bundled(tmp_path)
    backend = qb.QwenTTSBackend(ref_dir=tmp_path / "refs", bundled_ref_dir=bundled)
    backend.warmup_profiles = [_profile()]
    backend.preload()
    assert not any(e.startswith("design:") for e in events)
    assert any(e.startswith("faster:Qwen/Qwen3-TTS-12Hz-1.7B-Base") for e in events)
    assert not (tmp_path / "refs" / "narrator_default.wav").exists()
    assert backend.needs_voice_creation(_profile()) is False
    assert backend.health_info()["design_model_loaded"] is False


def test_voice_creation_model_loads_only_when_a_voice_has_no_reference(monkeypatch, tmp_path):
    qb, events = _install_fake_models(monkeypatch, tmp_path, with_faster=True)
    bundled = _bundled(tmp_path)
    backend = qb.QwenTTSBackend(ref_dir=tmp_path / "refs", bundled_ref_dir=bundled)
    backend.warmup_profiles = [_profile()]
    backend.preload()
    # a bundled voice speaks without the voice-creation model
    backend.synthesize(text="Hello.", profile=_profile())
    assert not any(e.startswith("design") for e in events)
    # a voice with no bundled or saved reference is created on demand
    other = _profile("hegemony_soldier_m1")
    assert backend.needs_voice_creation(other) is True
    backend.synthesize(text="Hello.", profile=other)
    assert any(e.startswith("design:Qwen/Qwen3-TTS-12Hz-1.7B-VoiceDesign") for e in events)
    assert (tmp_path / "refs" / "hegemony_soldier_m1.wav").is_file()
    assert backend.needs_voice_creation(other) is False


def test_bundled_reference_wins_over_saved_reference_and_uses_its_own_transcript(monkeypatch, tmp_path):
    qb, _events = _install_fake_models(monkeypatch, tmp_path, with_faster=True)
    bundled = _bundled(tmp_path, text="Bundled words.")
    refs = tmp_path / "refs"
    refs.mkdir()
    (refs / "narrator_default.wav").write_bytes(_make_sine_wav(0.3))
    backend = qb.QwenTTSBackend(ref_dir=refs, bundled_ref_dir=bundled)
    path, text = backend.find_reference(_profile())
    assert path == bundled / "narrator_default.wav"
    assert text == "Bundled words."
    (bundled / "narrator_default.wav").unlink()
    path, text = backend.find_reference(_profile())
    assert path == refs / "narrator_default.wav" and text == _profile().ref_text


def test_bundled_transcript_is_passed_to_the_speaking_model(monkeypatch, tmp_path):
    qb, _events = _install_fake_models(monkeypatch, tmp_path, with_faster=True)
    seen = []
    import faster_qwen3_tts

    orig = faster_qwen3_tts.FasterQwen3TTS.generate_voice_clone

    def spy(self, text, language, ref_audio, ref_text, **kw):
        seen.append((Path(ref_audio).name, Path(ref_audio).parent.name, ref_text))
        return orig(self, text, language, ref_audio, ref_text, **kw)

    monkeypatch.setattr(faster_qwen3_tts.FasterQwen3TTS, "generate_voice_clone", spy)
    bundled = _bundled(tmp_path, text="Bundled words.")
    backend = qb.QwenTTSBackend(ref_dir=tmp_path / "refs", bundled_ref_dir=bundled)
    backend.synthesize(text="Line.", profile=_profile())
    stream = backend.synthesize_stream(text="Streamed.", profile=_profile())
    list(stream)
    assert seen and all(s[1] == "bundled" and s[2] == "Bundled words." for s in seen)


def test_server_uses_bundled_folder_next_to_the_voice_engine(monkeypatch, tmp_path):
    qb, _events = _install_fake_models(monkeypatch, tmp_path, with_faster=True)
    bundled = _bundled(tmp_path)
    backend = qb.QwenTTSBackend(ref_dir=tmp_path / "cache" / "voice_refs")
    app = _app(tmp_path, backend=backend, bundled_ref_dir=bundled)
    with TestClient(app):
        assert app.state.backend.bundled_ref_dir == bundled


def test_bundled_folder_readme_and_generator_script_exist():
    readme = (SIDECAR_ROOT / "bundled_voice_refs" / "README.txt").read_text(encoding="utf-8")
    assert "<voice_id>.wav" in readme and "<voice_id>.txt" in readme
    script = SIDECAR_ROOT / "scripts" / "generate_bundled_refs.py"
    sys.path.insert(0, str(script.parent))
    import generate_bundled_refs as gen

    profiles = json.loads((SIDECAR_ROOT / "config" / "voices.json").read_text(encoding="utf-8"))["profiles"]
    assert len(gen.NARRATORS) == 5
    for vid in gen.NARRATORS + gen.CORE_FACTION_VOICES:
        assert vid in profiles, vid
    lore_words = ("hegemony", "sector", "persean", "domain", "ludd", "tritachyon", "jump-point", "starsector")
    for sentence in gen.REFERENCE_SENTENCES:
        assert not any(w in sentence.lower() for w in lore_words), sentence


# ----------------------------------------------------------------------------- Quality (1.7B) vs Fast / Low-VRAM (0.6B)


def test_model_size_selects_base_model(monkeypatch, tmp_path):
    qb, events = _install_fake_models(monkeypatch, tmp_path, with_faster=True)
    monkeypatch.delenv("VOTS_MODEL_SIZE", raising=False)
    default = qb.QwenTTSBackend(ref_dir=tmp_path / "r1")
    assert default.model_size == "1.7b" and default.name == "qwen3-tts-1.7b"
    small = qb.QwenTTSBackend(ref_dir=tmp_path / "r2", model_size="0.6b")
    small.warmup_profiles = [_profile()]
    small.preload()
    assert any(e.startswith("faster:Qwen/Qwen3-TTS-12Hz-0.6B-Base") for e in events)
    assert small.name == "qwen3-tts-0.6b"
    info = small.health_info()
    assert info["model_size"] == "0.6b" and info["base_model"] == "Qwen/Qwen3-TTS-12Hz-0.6B-Base"


def test_model_size_from_environment(monkeypatch, tmp_path):
    qb, _events = _install_fake_models(monkeypatch, tmp_path, with_faster=True)
    monkeypatch.setenv("VOTS_MODEL_SIZE", "0.6B")
    assert qb.QwenTTSBackend(ref_dir=tmp_path / "r").model_size == "0.6b"
    monkeypatch.setenv("VOTS_MODEL_SIZE", "nonsense")
    assert qb.QwenTTSBackend(ref_dir=tmp_path / "r").model_size == "1.7b"


def test_switching_model_size_reloads_the_speaking_model(monkeypatch, tmp_path):
    qb, events = _install_fake_models(monkeypatch, tmp_path, with_faster=True)
    backend = qb.QwenTTSBackend(ref_dir=tmp_path / "r")
    backend.synthesize(text="One.", profile=_profile("narrator_default"))
    assert backend.set_model_size("0.6b") is True
    assert backend.set_model_size("0.6b") is False
    backend.synthesize(text="Two.", profile=_profile("narrator_default"))
    assert any(e.startswith("faster:Qwen/Qwen3-TTS-12Hz-0.6B-Base") for e in events)
    with pytest.raises(ValueError):
        backend.set_model_size("3b")


def test_settings_endpoint_and_health_report_model_size(monkeypatch, tmp_path):
    monkeypatch.delenv("VOTS_MODEL_SIZE", raising=False)
    qb, events = _install_fake_models(monkeypatch, tmp_path, with_faster=True)
    backend = qb.QwenTTSBackend(ref_dir=tmp_path / "cache" / "voice_refs", bundled_ref_dir=tmp_path / "nb")
    with TestClient(_app(tmp_path, backend=backend)) as c:
        assert c.get("/health").json()["model_size"] == "1.7b"
        assert c.get("/settings").json()["model_size"] == "1.7b"
        body = {"text": "Hold position.", "voice_id": "npc_daud"}
        assert c.post("/v1/speak", json=body).headers["X-Voiceover-Cache"] == "MISS"
        r = c.post("/settings", json={"model_size": "0.6b"})
        assert r.status_code == 200 and r.json()["model_size"] == "0.6b"
        h = c.get("/health").json()
        assert h["model_size"] == "0.6b" and h["engine"]["model_size"] == "0.6b"
        # clips saved with Quality are not reused for Fast
        assert c.post("/v1/speak", json=body).headers["X-Voiceover-Cache"] == "MISS"
        assert c.post("/v1/speak", json=body).headers["X-Voiceover-Cache"] == "HIT"
        assert c.post("/settings", json={"model_size": "big"}).status_code == 400
        assert c.post("/settings", json={"model_size": "1.7B"}).json()["model_size"] == "1.7b"
        assert c.post("/v1/speak", json=body).headers["X-Voiceover-Cache"] == "HIT"


def test_settings_env_default_model_size(monkeypatch, tmp_path):
    monkeypatch.setenv("VOTS_MODEL_SIZE", "0.6b")
    with TestClient(_app(tmp_path)) as c:
        assert c.get("/health").json()["model_size"] == "0.6b"


# ----------------------------------------------------------------------------- Ship Radio Effect


def _band_energy(pcm: bytes, sr: int, lo: float, hi: float) -> float:
    x = np.frombuffer(pcm, dtype="<i2").astype(np.float64)
    spec = np.abs(np.fft.rfft(x)) ** 2
    freqs = np.fft.rfftfreq(x.size, 1.0 / sr)
    return float(spec[(freqs >= lo) & (freqs < hi)].sum())


def _tones_wav(seconds=1.0, sr=24000):
    t = np.arange(int(seconds * sr)) / sr
    x = 0.3 * np.sin(2 * np.pi * 1000 * t) + 0.3 * np.sin(2 * np.pi * 80 * t) + 0.2 * np.sin(2 * np.pi * 8000 * t)
    buf = io.BytesIO()
    with wave.open(buf, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(sr)
        wf.writeframes((x * 32767).astype("<i2").tobytes())
    return buf.getvalue()


def test_radio_effect_filters_voice_band_and_matches_loudness():
    src = _tones_wav()
    out = apply_radio_effect_wav(src)
    a, sr = wav_to_pcm16(src)
    b, sr2 = wav_to_pcm16(out)
    assert sr == sr2 and len(a) == len(b)
    low_before, low_after = _band_energy(a, sr, 0, 200), _band_energy(b, sr, 0, 200)
    high_before, high_after = _band_energy(a, sr, 6000, 12000), _band_energy(b, sr, 6000, 12000)
    assert low_after < low_before * 0.1
    assert high_after < high_before * 0.1
    rms = lambda p: float(np.sqrt(np.mean((np.frombuffer(p, dtype="<i2").astype(np.float64)) ** 2)))
    assert 0.8 < rms(b) / rms(a) < 1.25
    assert np.max(np.abs(np.frombuffer(b, dtype="<i2").astype(np.int32))) <= 32767


def test_radio_effect_streaming_chunks_match_whole_line():
    pcm, sr = wav_to_pcm16(_tones_wav())
    whole = RadioEffect(sr, seed=1)
    a = whole.process(pcm)
    chunked = RadioEffect(sr, seed=1)
    parts = [chunked.process(pcm[i : i + 3200]) for i in range(0, len(pcm), 3200)]
    b = b"".join(parts)
    xa = np.frombuffer(a, dtype="<i2").astype(np.float64)
    xb = np.frombuffer(b, dtype="<i2").astype(np.float64)
    assert xa.size == xb.size
    assert np.max(np.abs(xa - xb)) < 200  # streaming chunks sound the same as the whole line


def test_radio_effect_request_changes_audio_and_cache_key(tmp_path):
    with TestClient(_app(tmp_path)) as c:
        plain = {"text": "All ships, report in.", "voice_id": "npc_daud"}
        radio = {**plain, "radio_effect": True}
        r1 = c.post("/v1/speak", json=plain)
        r2 = c.post("/v1/speak", json=radio)
        assert r1.headers["X-Voiceover-Cache"] == "MISS" and r2.headers["X-Voiceover-Cache"] == "MISS"
        assert r1.content != r2.content
        assert wav_to_pcm16(r1.content)[0] != wav_to_pcm16(r2.content)[0]
        assert c.post("/v1/speak", json=radio).content == r2.content
        assert c.post("/v1/speak", json=plain).content == r1.content
        assert len(list((tmp_path / "cache" / "clips").glob("*.wav"))) == 2


def test_radio_effect_streaming_is_cached_separately(tmp_path):
    with TestClient(_app(tmp_path)) as c:
        plain = {"text": "Docking clamps engaged.", "voice_id": "npc_daud"}
        radio = {**plain, "radio_effect": True}
        s1 = c.post("/v1/speak/stream", json=plain)
        s2 = c.post("/v1/speak/stream", json=radio)
        assert s1.headers["X-Voiceover-Cache"] == "MISS" and s2.headers["X-Voiceover-Cache"] == "MISS"
        assert s1.content != s2.content and len(s1.content) == len(s2.content)
        hit = c.post("/v1/speak/stream", json=radio)
        assert hit.headers["X-Voiceover-Cache"] == "HIT" and hit.content == s2.content
        # the non-streaming endpoint shares the radio clip
        again = c.post("/v1/speak", json=radio)
        assert again.headers["X-Voiceover-Cache"] == "HIT"
        assert wav_to_pcm16(again.content)[0] == s2.content


# ----------------------------------------------------------------------------- saved audio size limit + pronunciations


def _age(path: Path, seconds_ago: float) -> None:
    t = time.time() - seconds_ago
    os.utime(path, (t, t))


def test_cache_limit_removes_least_recently_used_clips_only(tmp_path):
    clips = tmp_path / "audio_cache" / "clips"
    refs = tmp_path / "audio_cache" / "voice_refs"
    bundled = tmp_path / "bundled_voice_refs"
    refs.mkdir(parents=True)
    bundled.mkdir()
    (refs / "npc_daud.wav").write_bytes(b"r" * 5000)
    (bundled / "narrator_default.wav").write_bytes(b"b" * 5000)
    cache = DiskAudioCache(clips, max_cache_mb=10_000 / (1024 * 1024))
    keys = [cache.make_key("v", "neutral", f"line {i}", "b") for i in range(4)]
    for i, k in enumerate(keys[:3]):
        cache.put(k, b"x" * 3000)
        _age(clips / f"{k}.wav", 100 - i)
    assert cache.get(keys[0]) is not None  # oldest clip is used again, so it becomes recent
    cache.put(keys[3], b"x" * 3000)
    remaining = {p.stem for p in clips.glob("*.wav")}
    assert keys[1] not in remaining  # least recently used clip was removed
    assert keys[0] in remaining and keys[3] in remaining
    assert cache.stats().total_bytes <= cache.max_bytes
    assert (refs / "npc_daud.wav").is_file() and (bundled / "narrator_default.wav").is_file()


def test_default_cache_limit_is_500_mb_and_settings_can_change_it(monkeypatch, tmp_path):
    monkeypatch.delenv("VOTS_MAX_CACHE_MB", raising=False)
    with TestClient(_app(tmp_path)) as c:
        assert c.get("/health").json()["cache"]["max_cache_mb"] == 500
        assert c.post("/settings", json={"max_cache_mb": 250}).json()["max_cache_mb"] == 250
        assert c.get("/settings").json()["max_cache_mb"] == 250
        assert c.post("/settings", json={"max_cache_mb": 0}).status_code == 422


def test_pronunciations_fingerprint_changes_with_file(tmp_path):
    p = tmp_path / "pronunciations.json"
    p.write_text('{"replacements": []}', encoding="utf-8")
    a = pronunciations_fingerprint(p)
    p.write_text('{"replacements": [{"from": "a", "to": "b"}]}', encoding="utf-8")
    assert pronunciations_fingerprint(p) != a
    assert pronunciations_fingerprint(tmp_path / "missing.json") == "none"


def test_editing_pronunciations_refreshes_saved_clips(tmp_path):
    pron = tmp_path / "pronunciations.json"
    shutil.copy(SIDECAR_ROOT / "config" / "pronunciations.json", pron)
    body = {"text": "The merchant ship docked safely.", "voice_id": "npc_daud"}
    with TestClient(_app(tmp_path, pronunciations_path=pron)) as c:
        assert c.post("/v1/speak", json=body).headers["X-Voiceover-Cache"] == "MISS"
        assert c.post("/v1/speak", json=body).headers["X-Voiceover-Cache"] == "HIT"
        fp1 = c.get("/health").json()["cache"]["pronunciations_fingerprint"]
    data = json.loads(pron.read_text(encoding="utf-8"))
    data["replacements"].append({"from": "merchant", "to": "merchant"})
    pron.write_text(json.dumps(data), encoding="utf-8")
    with TestClient(_app(tmp_path, pronunciations_path=pron)) as c:
        assert c.get("/health").json()["cache"]["pronunciations_fingerprint"] != fp1
        assert c.post("/v1/speak", json=body).headers["X-Voiceover-Cache"] == "MISS"


# ----------------------------------------------------------------------------- release files


def test_release_metadata_and_repo_files():
    pyproject = (SIDECAR_ROOT / "pyproject.toml").read_text(encoding="utf-8")
    assert 'version = "0.4.1"' in pyproject
    assert 'license = "MIT"' in pyproject
    assert 'authors = [{ name = "MakeTheFuture" }]' in pyproject
    assert "scipy" in pyproject
    notices = (ROOT / "THIRD_PARTY_NOTICES.md").read_text(encoding="utf-8")
    for name in ("Qwen3-TTS", "faster-qwen3-tts", "LunaLib", "PyTorch", "Transformers", "FastAPI", "libsndfile", "SciPy"):
        assert name in notices, name
    ignore = (ROOT / ".gitignore").read_text(encoding="utf-8")
    for entry in ("analysis/", "videos/raw/", "dist/", "*.class", "__pycache__/", ".venv/", "sidecar/audio_cache/", "sidecar/logs/"):
        assert entry in ignore, entry
