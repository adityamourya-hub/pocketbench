"""Reading session files: one JSON object per line, written by the app as things happen."""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from pathlib import Path

SCHEMA_VERSION = 1

REQUIRED = {
    "header": ("schema", "session_id", "created_at", "plan_id", "plan_version", "device"),
    "model": ("name", "file", "sha256", "context_length", "backend", "tail_steps", "load_ns", "first_load"),
    "trial": (
        "id",
        "pair",
        "start_ns",
        "req_out",
        "in",
        "cached",
        "out",
        "out_reported",
        "wall_ns",
        "valid",
        "reason",
    ),
    "sample": ("at_ns",),
    "event": ("at_ns", "kind"),
    "end": ("status",),
    "crash": ("reason",),
}


class SessionError(Exception):
    """The file is not a session this version can analyse."""


@dataclass
class Session:
    name: str
    header: dict
    model: dict | None = None
    trials: list[dict] = field(default_factory=list)
    samples: list[dict] = field(default_factory=list)
    events: list[dict] = field(default_factory=list)
    end: dict | None = None
    crash: dict | None = None
    problems: list[str] = field(default_factory=list)

    @property
    def status(self) -> str:
        if self.end:
            return self.end["status"]
        if self.crash:
            return f"crashed: {self.crash['reason']}"
        return "incomplete"

    @property
    def simulated(self) -> bool:
        return self.header["device"].get("soc") == "simulated"


def load(path: str | Path) -> Session:
    path = Path(path)
    try:
        text = path.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError) as error:
        raise SessionError(f"cannot read {path}: {error}") from error
    return parse(text, path.name)


def parse(text: str, name: str = "session") -> Session:
    lines = [(number, line) for number, line in enumerate(text.splitlines(), 1) if line.strip()]
    session: Session | None = None
    problems: list[str] = []
    for position, (number, line) in enumerate(lines):
        try:
            record = json.loads(line)
            if not isinstance(record, dict):
                raise ValueError("not an object")
        except ValueError as error:
            # A kill can cut off the last line. Damage anywhere else means the file was altered,
            # except right before a crash record, which the app appends after a cut-off line.
            followed_only_by_crash = all('"t":"crash"' in rest for _, rest in lines[position + 1 :])
            if session and followed_only_by_crash:
                problems.append(f"line {number} was cut off and ignored")
                continue
            if session is None:
                raise SessionError(f"{name}: line {number} is not a session header") from error
            raise SessionError(f"{name}: line {number} is not valid JSON") from error

        kind = record.get("t")
        if session is None:
            if kind != "header":
                raise SessionError(f"{name}: line {number}: expected a header first")
            if record.get("schema") != SCHEMA_VERSION:
                raise SessionError(
                    f"{name}: schema version {record.get('schema')} is not supported "
                    f"(this tool reads version {SCHEMA_VERSION}); update the tool or the app"
                )
        if kind not in REQUIRED:
            problems.append(f"line {number}: unknown record type {kind!r} ignored")
            continue
        missing = [key for key in REQUIRED[kind] if key not in record]
        if missing:
            raise SessionError(f"{name}: line {number}: {kind} record lacks {', '.join(missing)}")

        if session is None:
            session = Session(name=name, header=record, problems=problems)
        elif kind == "header":
            raise SessionError(f"{name}: line {number}: a second header; is this two files joined?")
        elif kind in ("model", "end", "crash"):
            setattr(session, kind, record)
        else:
            {"trial": session.trials, "sample": session.samples, "event": session.events}[kind].append(record)
    if session is None:
        raise SessionError(f"{name}: no header; the file is empty")
    return session
