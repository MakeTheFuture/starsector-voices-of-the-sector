"""One-at-a-time job queue for the Voice Engine's graphics card.

Everything that needs the graphics card (speaking a line, creating a new voice) runs on ONE worker. Each job
carries a cancel flag: when the game drops its connection, or a newer line replaces an older one, the old job is
marked cancelled straight away. A queued job that was cancelled never starts; a running one stops at the next
step (before any graphics work and between every piece of audio). A cancelled job can therefore never hold up
the lines behind it or waste graphics work.
"""

from __future__ import annotations

import asyncio
import logging
import queue
import threading
from collections import deque
from typing import Any, Awaitable, Callable, Deque, Dict, Iterator, List, Optional

from backends.base import EngineState, JobCancelled

logger = logging.getLogger("starsector_voiceover")

_END = object()


class Job:
    """One piece of work for the graphics card, plus the way to read its results and to cancel it."""

    def __init__(self, kind: str, label: str = "", voice_name: Optional[str] = None) -> None:
        self.kind = kind
        self.label = label
        self.voice_name = voice_name
        self.cancel_event = threading.Event()
        self.state = "queued"  # queued -> running -> done | cancelled | failed
        self.error: Optional[BaseException] = None
        self.result: Any = None
        self._out: "queue.Queue[Any]" = queue.Queue()
        self._finished = threading.Event()
        self._loop: Optional[asyncio.AbstractEventLoop] = None
        self._wakeup: Optional[asyncio.Event] = None
        self._owner: Optional["JobQueue"] = None

    # -- control ----------------------------------------------------------------------------------
    @property
    def cancelled(self) -> bool:
        return self.cancel_event.is_set()

    @property
    def finished(self) -> bool:
        return self._finished.is_set()

    def cancel(self) -> None:
        """The result is no longer needed. Safe to call any number of times, from any thread."""
        if self.finished:
            return
        self.cancel_event.set()
        if self._owner is not None:
            self._owner._job_cancelled(self)

    def attach_loop(self, loop: asyncio.AbstractEventLoop) -> None:
        """Lets the worker wake up an async reader (the web server) when new audio is ready."""
        self._loop = loop
        self._wakeup = asyncio.Event()

    # -- worker side ---------------------------------------------------------------------------------
    def _emit(self, item: Any) -> None:
        self._out.put(item)
        loop, wakeup = self._loop, self._wakeup
        if loop is not None and wakeup is not None:
            try:
                loop.call_soon_threadsafe(wakeup.set)
            except RuntimeError:
                pass  # the web server is shutting down

    def _finish(self, state: str) -> None:
        if self._finished.is_set():
            return
        self.state = state
        self._finished.set()
        self._emit(_END)

    # -- reader side ---------------------------------------------------------------------------------
    def chunks(self, timeout: Optional[float] = None) -> Iterator[bytes]:
        """Blocking iterator over the produced chunks (used by tests and simple callers)."""
        while True:
            try:
                item = self._out.get(timeout=timeout)
            except queue.Empty:
                return
            if item is _END:
                if self.error is not None and not isinstance(self.error, JobCancelled):
                    raise self.error
                return
            yield item

    async def aiter(
        self,
        is_disconnected: Optional[Callable[[], Awaitable[bool]]] = None,
        poll_seconds: float = 0.25,
    ) -> "AsyncIteratorOfBytes":
        """Async iterator over the produced chunks. Cancels the job when the client has gone away."""
        if self._wakeup is None:
            self.attach_loop(asyncio.get_running_loop())
        assert self._wakeup is not None
        try:
            while True:
                try:
                    item = self._out.get_nowait()
                except queue.Empty:
                    self._wakeup.clear()
                    try:
                        item = self._out.get_nowait()
                    except queue.Empty:
                        try:
                            await asyncio.wait_for(self._wakeup.wait(), timeout=poll_seconds)
                        except asyncio.TimeoutError:
                            pass
                        if is_disconnected is not None and await is_disconnected():
                            self.cancel()
                            return
                        continue
                if item is _END:
                    if self.error is not None and not isinstance(self.error, JobCancelled):
                        logger.warning("Voice job ended with a problem: %s", self.error)
                    return
                yield item
                if is_disconnected is not None and await is_disconnected():
                    self.cancel()
                    return
        finally:
            self.cancel()  # no-op when the job already finished

    async def wait(
        self,
        is_disconnected: Optional[Callable[[], Awaitable[bool]]] = None,
        poll_seconds: float = 0.25,
    ) -> Any:
        """Waits for a single-result job. Raises the job's error, or JobCancelled when it was cancelled."""
        if self._wakeup is None:
            self.attach_loop(asyncio.get_running_loop())
        assert self._wakeup is not None
        try:
            while not self.finished:
                self._wakeup.clear()
                if self.finished:
                    break
                try:
                    await asyncio.wait_for(self._wakeup.wait(), timeout=poll_seconds)
                except asyncio.TimeoutError:
                    pass
                if not self.finished and is_disconnected is not None and await is_disconnected():
                    self.cancel()
                    raise JobCancelled()
            if self.error is not None:
                raise self.error
            if self.state == "cancelled":
                raise JobCancelled()
            return self.result
        finally:
            self.cancel()

    def wait_blocking(self, timeout: Optional[float] = None) -> Any:
        self._finished.wait(timeout)
        if self.error is not None:
            raise self.error
        if self.state == "cancelled":
            raise JobCancelled()
        return self.result


AsyncIteratorOfBytes = Any  # (typing helper: an async generator of bytes)


class JobQueue:
    """A single worker that runs jobs in the order they arrive."""

    def __init__(self, state: Optional[EngineState] = None, name: str = "voiceover-engine-worker") -> None:
        self.state = state
        self._cond = threading.Condition()
        self._pending: Deque[Job] = deque()
        self._running: Optional[Job] = None
        self._stopping = False
        self._thread = threading.Thread(target=self._worker, name=name, daemon=True)
        self._started = False

    # -- submitting ----------------------------------------------------------------------------------
    def submit_stream(
        self,
        make_chunks: Callable[[Job], Iterator[bytes]],
        *,
        label: str = "",
        voice_name: Optional[str] = None,
    ) -> Job:
        """Queues a job whose function returns an iterator of audio chunks."""
        job = Job("stream", label, voice_name)
        job.fn = make_chunks  # type: ignore[attr-defined]
        return self._enqueue(job)

    def submit_call(
        self,
        fn: Callable[[Job], Any],
        *,
        label: str = "",
        voice_name: Optional[str] = None,
    ) -> Job:
        """Queues a job that returns one result."""
        job = Job("call", label, voice_name)
        job.fn = fn  # type: ignore[attr-defined]
        return self._enqueue(job)

    def _enqueue(self, job: Job) -> Job:
        job._owner = self
        with self._cond:
            if self._stopping:
                job.error = JobCancelled()
                job._finish("cancelled")
                return job
            if not self._started:
                self._started = True
                self._thread.start()
            self._pending.append(job)
            self._cond.notify_all()
        return job

    # -- cancelling ----------------------------------------------------------------------------------
    def _job_cancelled(self, job: Job) -> None:
        """A job was cancelled: a waiting one is dropped at once, a running one stops at its next step."""
        removed = False
        with self._cond:
            try:
                self._pending.remove(job)
                removed = True
            except ValueError:
                pass
            self._cond.notify_all()
        if removed:
            job.error = JobCancelled()
            job._finish("cancelled")

    def cancel_all(self, except_job: Optional[Job] = None) -> int:
        """Cancels every queued and running job (except one). Returns how many were cancelled."""
        with self._cond:
            victims: List[Job] = [j for j in self._pending if j is not except_job]
            if self._running is not None and self._running is not except_job:
                victims.append(self._running)
        for j in victims:
            j.cancel()
        return len(victims)

    # -- status --------------------------------------------------------------------------------------
    @property
    def busy(self) -> bool:
        with self._cond:
            return self._running is not None

    @property
    def queue_depth(self) -> int:
        """Lines waiting behind the one being worked on (cancelled lines do not count)."""
        with self._cond:
            return sum(1 for j in self._pending if not j.cancelled)

    def snapshot(self) -> Dict[str, object]:
        with self._cond:
            running = self._running
            return {
                "busy": running is not None,
                "queue_depth": sum(1 for j in self._pending if not j.cancelled),
                "current_voice": running.voice_name if running is not None else None,
            }

    def shutdown(self) -> None:
        with self._cond:
            self._stopping = True
            victims = list(self._pending)
            if self._running is not None:
                victims.append(self._running)
            self._cond.notify_all()
        for j in victims:
            j.cancel()

    # -- worker --------------------------------------------------------------------------------------
    def _worker(self) -> None:
        while True:
            with self._cond:
                while not self._pending and not self._stopping:
                    self._cond.wait(0.5)
                if self._stopping and not self._pending:
                    return
                job = self._pending.popleft()
                self._running = job
            try:
                self._run(job)
            except BaseException:  # noqa: BLE001 - the worker must never die
                logger.exception("Voice job crashed")
            finally:
                with self._cond:
                    self._running = None
                    self._cond.notify_all()

    def _run(self, job: Job) -> None:
        if job.cancelled:
            job.error = JobCancelled()
            job._finish("cancelled")
            return
        job.state = "running"
        fn = job.fn  # type: ignore[attr-defined]
        try:
            if job.kind == "stream":
                chunks = fn(job)
                try:
                    for chunk in chunks:
                        if job.cancelled:
                            break  # newer line / dropped connection: stop right now
                        job._emit(chunk)
                finally:
                    closer = getattr(chunks, "close", None)
                    if closer is not None:
                        try:
                            closer()  # always lets go of the graphics card, even when cancelled mid-line
                        except Exception:  # noqa: BLE001
                            logger.exception("Could not close a voice stream cleanly")
            else:
                job.result = fn(job)
        except JobCancelled as exc:
            job.error = exc
            job._finish("cancelled")
            return
        except Exception as exc:  # noqa: BLE001
            logger.exception("Voice job failed")
            job.error = exc
            if self.state is not None:
                self.state.set_error(_friendly_error(exc))
            job._finish("failed")
            return
        if job.cancelled:
            job.error = JobCancelled()
            job._finish("cancelled")
        else:
            if self.state is not None and job.kind == "stream":
                self.state.clear_error()
            job._finish("done")


def _friendly_error(exc: BaseException) -> str:
    text = str(exc).strip() or exc.__class__.__name__
    return text[:300]
