"""v0.3.1 tests: one-at-a-time job queue, cancellation, voice-creation time limit, live status, quiet console."""

from __future__ import annotations

import asyncio
import json
import os
import subprocess
import sys
import threading
import time
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

SIDECAR_ROOT = Path(__file__).resolve().parents[1]
if str(SIDECAR_ROOT) not in sys.path:
    sys.path.insert(0, str(SIDECAR_ROOT))

import console_quiet
from backends.base import JobCancelled, SynthesisStream
from job_queue import JobQueue
from server import create_app
from test_sidecar import MockExpressiveBackend, _install_fake_models, _profile
from voice_catalog import VoiceProfile


def _wait_for(cond, timeout=3.0):
    end = time.time() + timeout
    while time.time() < end:
        if cond():
            return True
        time.sleep(0.01)
    return cond()


# ----------------------------------------------------------------------------- job queue


def test_cancelled_waiting_job_never_starts_and_does_not_count():
    q = JobQueue()
    gate = threading.Event()
    ran: list[str] = []

    def slow(job):
        gate.wait(3)
        ran.append("first")
        return "one"

    first = q.submit_call(slow)
    assert _wait_for(lambda: q.busy)
    second = q.submit_call(lambda j: ran.append("second") or "two")
    third = q.submit_call(lambda j: ran.append("third") or "three")
    assert q.queue_depth == 2
    second.cancel()
    assert q.queue_depth == 1  # cancelled lines never count as waiting
    gate.set()
    assert first.wait_blocking(3) == "one"
    assert third.wait_blocking(3) == "three"
    with pytest.raises(JobCancelled):
        second.wait_blocking(1)
    assert ran == ["first", "third"]  # the cancelled one never ran
    q.shutdown()


def test_running_stream_stops_between_chunks_and_is_closed():
    q = JobQueue()
    closed = threading.Event()
    produced: list[int] = []

    def make(job):
        def gen():
            try:
                for i in range(1000):
                    produced.append(i)
                    time.sleep(0.01)
                    yield b"\x01\x00" * 10
            finally:
                closed.set()

        return gen()

    job = q.submit_stream(make)
    it = job.chunks(timeout=2)
    next(it)
    job.cancel()
    assert closed.wait(2), "the audio source must be closed right after cancelling"
    assert len(produced) < 50  # stopped early, did not run all 1000 steps
    assert _wait_for(lambda: not q.busy)
    # the next line starts straight away
    nxt = q.submit_call(lambda j: "ok")
    assert nxt.wait_blocking(2) == "ok"
    q.shutdown()


def test_worker_survives_a_crashing_job():
    q = JobQueue()

    def boom(job):
        raise RuntimeError("model exploded")

    bad = q.submit_call(boom)
    with pytest.raises(RuntimeError):
        bad.wait_blocking(2)
    good = q.submit_call(lambda j: "still alive")
    assert good.wait_blocking(2) == "still alive"
    q.shutdown()


def test_cancel_all_replaces_everything_but_the_new_line():
    q = JobQueue()
    gate = threading.Event()
    a = q.submit_call(lambda j: gate.wait(3) or "a")
    assert _wait_for(lambda: q.busy)
    b = q.submit_call(lambda j: "b")
    c = q.submit_call(lambda j: "c")
    assert q.cancel_all(except_job=c) == 2
    assert a.cancelled and b.cancelled and not c.cancelled
    gate.set()
    assert c.wait_blocking(3) == "c"
    q.shutdown()


# ----------------------------------------------------------------------------- backend: lock release, design limits


def _fake_backend(monkeypatch, tmp_path, with_faster=True):
    qb, events = _install_fake_models(monkeypatch, tmp_path, with_faster=with_faster)
    backend = qb.QwenTTSBackend(ref_dir=tmp_path / "refs")
    return qb, backend, events


def test_cancelled_stream_releases_the_graphics_card(monkeypatch, tmp_path):
    qb, backend, events = _fake_backend(monkeypatch, tmp_path)
    cancel = threading.Event()
    stream = backend.synthesize_stream(text="Hello there.", profile=_profile(), cancel_event=cancel)
    it = iter(stream)
    assert len(next(it)) == 4800
    assert backend._lock.locked()  # busy while a line is being made
    cancel.set()
    assert list(it) == []  # stops at the next piece of audio
    assert not backend._lock.locked()  # ...and the card is free again
    # a later line is not held up
    assert backend.synthesize(text="Next.", profile=_profile()).sample_rate == 24000


def test_abandoned_stream_that_is_closed_releases_the_card(monkeypatch, tmp_path):
    qb, backend, events = _fake_backend(monkeypatch, tmp_path)
    stream = backend.synthesize_stream(text="Hello there.", profile=_profile())
    it = iter(stream)
    next(it)
    it.close()  # what the job queue does when a connection drops
    assert not backend._lock.locked()


def test_waiting_for_the_card_can_be_cancelled(monkeypatch, tmp_path):
    qb, backend, events = _fake_backend(monkeypatch, tmp_path)
    cancel = threading.Event()
    result: list[object] = []

    def run():
        try:
            backend.synthesize(text="Waiting.", profile=_profile(), cancel_event=cancel)
            result.append("done")
        except JobCancelled:
            result.append("cancelled")

    with backend._gpu():  # somebody else is using the card
        t = threading.Thread(target=run)
        t.start()
        time.sleep(0.3)
        cancel.set()
        t.join(3)
    assert result == ["cancelled"]


def test_new_voice_creation_has_a_token_cap_and_is_reported_live(monkeypatch, tmp_path):
    qb, backend, events = _fake_backend(monkeypatch, tmp_path)
    seen: dict[str, object] = {}
    states: list[dict] = []

    class Design:
        def generate_voice_design(self, text, language, instruct, **kw):
            seen.update(kw)
            states.append(backend.engine_state.snapshot())
            return [[0.0] * 10], 24000

    backend._design_model = Design()
    profile = _profile("narrator_gritty_veteran")
    assert backend.needs_voice_creation(profile) is True
    backend._ensure_reference_clip(profile)
    assert seen["max_new_tokens"] == qb.DESIGN_MAX_NEW_TOKENS
    assert states[0]["design_in_progress"] is True
    assert states[0]["design_voice_name"] == profile.display_name
    after = backend.engine_state.snapshot()
    assert after["design_in_progress"] is False and after["design_voice_name"] is None
    assert backend.needs_voice_creation(profile) is False


def test_voice_creation_that_hangs_is_stopped_and_retried_later(monkeypatch, tmp_path):
    qb, backend, events = _fake_backend(monkeypatch, tmp_path)
    release = threading.Event()
    calls: list[int] = []

    class Design:
        def generate_voice_design(self, text, language, instruct, **kw):
            calls.append(1)
            release.wait(10)
            return [[0.0] * 10], 24000

    backend._design_model = Design()
    backend.design_timeout_seconds = 0.3
    profile = _profile("narrator_ship_ai")
    t0 = time.time()
    with pytest.raises(qb.VoiceCreationError) as err:
        with backend._gpu():
            backend._ensure_reference_clip(profile)
    assert time.time() - t0 < 3
    assert "longer than" in str(err.value)
    assert not backend._lock.locked()
    snap = backend.engine_state.snapshot()
    assert snap["design_in_progress"] is False
    assert snap["last_error"]
    # asking again straight away does not start another long attempt
    with pytest.raises(qb.VoiceCreationError):
        backend._ensure_reference_clip(profile)
    assert len(calls) == 1
    release.set()


def test_token_caps_for_spoken_lines():
    import backends.qwen_backend as qb

    assert qb.max_tokens_for_line("Hi.") == qb.LINE_TOKENS_MIN
    assert qb.LINE_TOKENS_MIN < qb.max_tokens_for_line("x" * 200) < qb.LINE_TOKENS_MAX
    assert qb.max_tokens_for_line("x" * 4000) == qb.LINE_TOKENS_MAX


def test_spoken_lines_pass_their_token_cap_to_the_model(monkeypatch, tmp_path):
    qb, backend, events = _fake_backend(monkeypatch, tmp_path)
    seen: list[dict] = []

    class Fast:
        def generate_voice_clone_streaming(self, text, language, ref_audio, ref_text, **kw):
            seen.append(kw)
            yield [0.1] * 2400, 24000, {}

        def generate_voice_clone(self, text, language, ref_audio, ref_text, **kw):
            seen.append(kw)
            return [[0.1] * 2400], 24000

    backend._base_model = Fast()
    backend._using_faster = True
    list(backend.synthesize_stream(text="Hello.", profile=_profile()))
    backend.synthesize(text="Hello.", profile=_profile())
    assert all(kw["max_new_tokens"] == qb.LINE_TOKENS_MIN for kw in seen) and len(seen) == 2


# ----------------------------------------------------------------------------- server: live status, headers, disconnects


class SlowStreamBackend(MockExpressiveBackend):
    def __init__(self, new_voice: bool = False, pieces: int = 400) -> None:
        super().__init__()
        self.new_voice = new_voice
        self.pieces = pieces
        self.closed = threading.Event()
        self.started = threading.Event()
        self.produced = 0

    def needs_voice_creation(self, profile: VoiceProfile) -> bool:
        return self.new_voice

    def synthesize_stream(self, *, text, profile, emotion="neutral", cancel_event=None):
        self.started.set()

        def _chunks():
            try:
                for _ in range(self.pieces):
                    if cancel_event is not None and cancel_event.is_set():
                        return
                    self.produced += 1
                    time.sleep(0.02)
                    yield b"\x01\x02" * 2400
            finally:
                self.closed.set()

        return SynthesisStream(_chunks(), 24000)


def test_health_reports_live_engine_status(tmp_path):
    backend = MockExpressiveBackend()
    app = create_app(backend=backend, cache_dir=tmp_path / "c", ignore_path=tmp_path / "i.json")
    client = TestClient(app)
    body = client.get("/health").json()
    assert body["version"] == "0.4.0"
    assert body["busy"] is False and body["queue_depth"] == 0
    assert body["design_in_progress"] is False and body["design_voice_name"] is None
    assert body["last_error"] is None
    backend.engine_state.begin_design("Enki Ortega")
    live = client.get("/health").json()
    assert live["design_in_progress"] is True and live["design_voice_name"] == "Enki Ortega"
    backend.engine_state.end_design()
    backend.engine_state.set_error("Creating the voice took too long")
    assert client.get("/health").json()["last_error"] == "Creating the voice took too long"


def test_stream_headers_announce_a_brand_new_voice(tmp_path):
    backend = SlowStreamBackend(new_voice=True, pieces=2)
    app = create_app(backend=backend, cache_dir=tmp_path / "c", ignore_path=tmp_path / "i.json")
    client = TestClient(app)
    r = client.post("/v1/speak/stream", json={"text": "Hello there.", "person_id": "daud", "voice_id": "npc_daud"})
    assert r.status_code == 200
    assert r.headers["X-Voiceover-New-Voice"] == "1"
    assert r.headers["X-Voiceover-Voice-Name"]
    assert "X-Voiceover-Busy" in r.headers and "X-Voiceover-Queue-Depth" in r.headers
    # an existing voice does not carry the new-voice header
    backend.new_voice = False
    r2 = client.post("/v1/speak/stream", json={"text": "Another line entirely.", "voice_id": "npc_daud"})
    assert "X-Voiceover-New-Voice" not in r2.headers


async def _call_asgi(app, path, payload, disconnect_after: float | None):
    """Calls the app like a real web client; optionally hangs up after the given number of seconds."""
    body = json.dumps(payload).encode()
    sent_body = False
    sent: list[dict] = []
    hang_up = asyncio.Event()

    async def receive():
        nonlocal sent_body
        if not sent_body:
            sent_body = True
            return {"type": "http.request", "body": body, "more_body": False}
        await hang_up.wait()
        return {"type": "http.disconnect"}

    async def send(message):
        sent.append(message)

    scope = {
        "type": "http",
        "asgi": {"version": "3.0", "spec_version": "2.4"},
        "http_version": "1.1",
        "method": "POST",
        "path": path,
        "raw_path": path.encode(),
        "query_string": b"",
        "root_path": "",
        "scheme": "http",
        "headers": [(b"content-type", b"application/json"), (b"content-length", str(len(body)).encode())],
        "client": ("127.0.0.1", 5000),
        "server": ("127.0.0.1", 18421),
        "state": {},
    }
    task = asyncio.ensure_future(app(scope, receive, send))
    if disconnect_after is not None:
        await asyncio.sleep(disconnect_after)
        hang_up.set()
    await asyncio.wait_for(task, 10)
    return sent


def test_dropped_connection_cancels_the_line_and_frees_the_engine(tmp_path):
    backend = SlowStreamBackend()
    app = create_app(backend=backend, cache_dir=tmp_path / "c", ignore_path=tmp_path / "i.json")
    jobs = app.state.jobs

    sent = asyncio.run(_call_asgi(app, "/v1/speak/stream", {"text": "A very long line indeed.", "voice_id": "npc_daud"}, 0.3))
    assert sent[0]["type"] == "http.response.start" and sent[0]["status"] == 200
    assert backend.closed.wait(2), "the audio source was closed after the hang-up"
    assert backend.produced < 100  # stopped early instead of producing all 400 pieces
    assert _wait_for(lambda: not jobs.busy)
    # nothing is stuck: the next line starts and finishes straight away
    backend.synthesize_stream = lambda **kw: SynthesisStream(iter([b"\x01\x02" * 2400]), 24000)  # type: ignore[assignment]
    t0 = time.time()
    r = TestClient(app).post("/v1/speak/stream", json={"text": "Next line please.", "voice_id": "npc_daud"})
    assert r.status_code == 200 and len(r.content) == 4800
    assert time.time() - t0 < 2


def test_replace_others_cancels_the_older_lines(tmp_path):
    backend = SlowStreamBackend()
    app = create_app(backend=backend, cache_dir=tmp_path / "c", ignore_path=tmp_path / "i.json")
    jobs = app.state.jobs

    async def scenario():
        first = asyncio.ensure_future(
            _call_asgi(app, "/v1/speak/stream", {"text": "The old line that goes on.", "voice_id": "npc_daud"}, 0.8)
        )
        await asyncio.sleep(0.3)
        assert jobs.busy
        backend.synthesize_stream = lambda **kw: SynthesisStream(iter([b"\x01\x02" * 2400]), 24000)  # type: ignore[assignment]
        second = await _call_asgi(
            app, "/v1/speak/stream", {"text": "The new line.", "voice_id": "npc_daud", "replace_others": True}, None
        )
        assert any(m.get("body") == b"\x01\x02" * 2400 for m in second if m["type"] == "http.response.body")
        return await first

    sent_first = asyncio.run(scenario())
    assert backend.closed.is_set()  # the old line was cancelled the moment the new one arrived
    assert sent_first[0]["status"] == 200


def test_speak_returns_a_clear_error_when_the_voice_cannot_be_made(tmp_path):
    class Failing(MockExpressiveBackend):
        def synthesize(self, *, text, profile, emotion="neutral", cancel_event=None):
            raise RuntimeError("could not create the voice")

    client = TestClient(create_app(backend=Failing(), cache_dir=tmp_path / "c", ignore_path=tmp_path / "i.json"))
    r = client.post("/v1/speak", json={"text": "Hello there.", "voice_id": "npc_daud"})
    assert r.status_code == 503
    assert client.get("/health").json()["last_error"] == "could not create the voice"


# ----------------------------------------------------------------------------- quiet console


def test_missing_audio_tool_check_has_its_error_output_discarded(monkeypatch):
    commands: list[str] = []
    monkeypatch.setattr(console_quiet.shutil, "which", lambda name: None)
    monkeypatch.setattr(os, "popen", lambda cmd, mode="r", buffering=-1: commands.append(cmd))
    original = os.popen
    with console_quiet.quiet_audio_tool_check():
        os.popen("sox -h")
        os.popen("echo hello")
    assert os.popen is original  # put back afterwards
    assert commands[0].startswith("sox -h") and ("2>nul" in commands[0] or "2>/dev/null" in commands[0])
    assert commands[1] == "echo hello"  # other commands are untouched


def test_audio_tool_check_is_left_alone_when_the_tool_is_installed(monkeypatch):
    commands: list[str] = []
    monkeypatch.setattr(console_quiet.shutil, "which", lambda name: "/usr/bin/sox")
    monkeypatch.setattr(os, "popen", lambda cmd, mode="r", buffering=-1: commands.append(cmd))
    with console_quiet.quiet_audio_tool_check():
        os.popen("sox -h")
    assert commands == ["sox -h"]


def test_real_shell_message_about_the_missing_audio_tool_is_gone():
    """Runs the same kind of check the voice libraries run, with no SoX on the path, and looks at the real console output."""
    code = (
        "import os, sys; sys.path.insert(0, %r)\n"
        "import console_quiet\n"
        "with console_quiet.quiet_audio_tool_check():\n"
        "    os.popen('sox -h').read()\n"
        "os.popen('definitely_not_a_real_tool_xyz').read()\n"
    ) % str(SIDECAR_ROOT)
    env = {"PATH": "/usr/bin:/bin"}
    out = subprocess.run([sys.executable, "-c", code], capture_output=True, text=True, env=env, timeout=30)
    assert "sox" not in out.stderr.lower(), out.stderr
    assert "definitely_not_a_real_tool_xyz" in out.stderr  # other problems still show


def test_console_filter_also_drops_the_raw_windows_message():
    text = "'sox' is not recognized as an internal or external command,\noperable program or batch file.\n"
    assert console_quiet.is_noise("'sox' is not recognized as an internal or external command,")
    assert console_quiet.is_noise("operable program or batch file.")
    assert not console_quiet.is_noise("'ffmpeg' is a different message")
    assert text


# ----------------------------------------------------------------------------- reset helper


def _reset_bat() -> str:
    return (SIDECAR_ROOT / "reset_voice_engine.bat").read_text(encoding="ascii")


def test_reset_helper_only_deletes_two_folders_next_to_itself():
    bat = _reset_bat()
    lines = [ln.strip() for ln in bat.splitlines()]
    deletes = [ln for ln in lines if ln.lower().startswith(("rmdir", "rd ", "del ", "erase"))]
    assert deletes == ['rmdir /s /q "%TARGET_DIR%"']  # one single delete command, on one variable
    assert 'set "CLIPS_DIR=%SCRIPT_DIR%\\audio_cache\\clips"' in bat
    assert 'set "SETUP_DIR=%SCRIPT_DIR%\\.venv"' in bat
    assert "%~dp0" in bat
    # the only two folders it can ever delete are checked again right before deleting
    assert 'if /i "%TARGET_DIR%"=="%CLIPS_DIR%" goto delete_it' in bat
    assert 'if /i "%TARGET_DIR%"=="%SETUP_DIR%" goto delete_it' in bat
    # never touches anything else the player cares about
    commands = "\n".join(ln for ln in bat.splitlines() if not ln.strip().lower().startswith(("rem", "echo")))
    for forbidden in ("ignored_lines", "voice_refs", "saves", "..\\", "%USERPROFILE%", "%APPDATA%", "C:\\", "D:\\"):
        assert forbidden not in commands, forbidden
    assert "if not exist \"%SCRIPT_DIR%\\server.py\" goto wrong_place" in bat


def test_reset_helper_has_the_menu_and_asks_before_deleting():
    bat = _reset_bat()
    assert "[1] Clear saved voice audio cache" in bat
    assert "[2] Reinstall Voice Engine" in bat
    assert "[3] Cancel" in bat
    assert 'choice /c 123 /n' in bat and 'choice /c YN /n' in bat
    # the exact folder is shown before the Y/N question
    assert bat.index("echo    %TARGET_DIR%") < bat.index("choice /c YN")
    # confirmation N / cancel leads away from the delete step
    assert "if errorlevel 2 goto cancelled" in bat
    assert bat.index(":confirm") < bat.index("rmdir")


def test_reset_helper_is_safe_for_folder_names_with_parentheses_and_plain_language():
    bat = _reset_bat()
    # no if/else or for blocks that a ")" in a folder name could break
    assert not any(ln.rstrip().endswith("(") or ln.strip().startswith(")") for ln in bat.splitlines())
    assert "\r\n" in (SIDECAR_ROOT / "reset_voice_engine.bat").read_bytes().decode("ascii")
    spoken = "\n".join(ln for ln in bat.splitlines() if ln.strip().lower().startswith("echo"))
    for jargon in ("venv", "uv ", "cuda", "tts", "http", "thread", "lock", "dry-run", "fallback", "modal", "sidecar"):
        assert jargon not in spoken.lower(), jargon
