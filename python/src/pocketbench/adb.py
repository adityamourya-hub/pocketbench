"""Driving the app over adb. Needs a debug build, because only those let adb read their files."""

from __future__ import annotations

import re
import subprocess
import time
from collections.abc import Callable
from dataclasses import dataclass

PACKAGE = "io.github.adityamouryahub.pocketbench"
POLL_S = 5
_ID = re.compile(r"[A-Za-z0-9][A-Za-z0-9._-]*")


class AdbError(Exception):
    pass


def _adb(args: list[str]) -> bytes:
    try:
        done = subprocess.run(["adb", *args], capture_output=True, timeout=60, check=False)
    except FileNotFoundError as error:
        raise AdbError("adb is not installed or not on PATH; install Android platform-tools") from error
    except subprocess.TimeoutExpired as error:
        raise AdbError("adb did not answer within a minute; is the phone still connected?") from error
    if done.returncode and not done.stdout:
        raise AdbError(done.stderr.decode(errors="replace").strip() or f"adb failed: {args[0]}")
    return done.stdout + (done.stderr if done.returncode else b"")


def _checked(kind: str, value: str) -> str:
    """adb joins its arguments into one string for the phone's shell, so nothing odd may pass."""
    if not _ID.fullmatch(value):
        raise AdbError(f"{value!r} is not a valid {kind}")
    return value


@dataclass
class Device:
    serial: str
    run: Callable[[list[str]], bytes]

    @classmethod
    def find(cls, serial: str | None = None, run: Callable[[list[str]], bytes] = _adb) -> Device:
        rows = [line.split() for line in run(["devices"]).decode().splitlines()[1:] if line.strip()]
        if serial:
            rows = [row for row in rows if row[0] == serial]
        if not rows:
            raise AdbError("No phone found; connect one and enable USB debugging")
        ready = [row[0] for row in rows if row[1] == "device"]
        if not ready:
            raise AdbError(f"{rows[0][0]} is {rows[0][1]}; unlock the phone and allow USB debugging")
        if len(ready) > 1:
            raise AdbError(f"Several phones are connected; choose one with --serial: {', '.join(ready)}")
        return cls(ready[0], run)

    def _call(self, *args: str) -> bytes:
        return self.run(["-s", self.serial, *args])

    def list_sessions(self) -> list[str]:
        out = self._call("exec-out", "run-as", PACKAGE, "ls", "files/sessions").decode(errors="replace")
        self._require_debug_build(out)
        return sorted(line.removesuffix(".jsonl") for line in out.split() if line.endswith(".jsonl"))

    def pull(self, session_id: str) -> bytes:
        """The session file as it is now, or nothing when it does not exist yet."""
        path = f"files/sessions/{_checked('session id', session_id)}.jsonl"
        data = self._call("exec-out", "run-as", PACKAGE, "cat", path)
        self._require_debug_build(data[:400].decode(errors="replace"))
        return data if data.startswith(b"{") else b""

    @staticmethod
    def _require_debug_build(output: str) -> None:
        if output.startswith("run-as:"):
            raise AdbError(f"Cannot read the app's files; install a debug build ({output.strip()})")

    def run_plan(
        self,
        plan: str,
        model: str,
        session_id: str,
        allow: list[str] | None = None,
        timeout_s: float = 7200,
        sleep: Callable[[float], None] = time.sleep,
        progress: Callable[[bytes], None] = lambda _: None,
    ) -> bytes:
        """Starts a plan, waits for its end record and returns the file."""
        extras = ["--es", "plan", _checked("plan", plan), "--es", "model", _checked("model id", model)]
        extras += ["--es", "session", _checked("session id", session_id)]
        if allow:
            extras += ["--es", "allow", ",".join(_checked("condition", name) for name in allow)]
        activity = f"{PACKAGE}/{PACKAGE}.MainActivity"
        out = self._call("shell", "am", "start", "-n", activity, "-a", f"{PACKAGE}.RUN", *extras)
        if b"Error" in out:
            raise AdbError(f"The app did not start; is a debug build installed? {out.decode().strip()}")
        data, waited = b"", 0.0
        while waited < timeout_s:
            sleep(POLL_S)
            waited += POLL_S
            data = self.pull(session_id)
            progress(data)
            if any(line.startswith((b'{"t":"end"', b'{"t":"crash"')) for line in data.splitlines()[-2:]):
                return data
        if not data:
            raise AdbError("The run never started; look at the phone's screen for the reason")
        raise AdbError(f"The run did not finish within {timeout_s / 60:.0f} minutes; pull {session_id} later")
