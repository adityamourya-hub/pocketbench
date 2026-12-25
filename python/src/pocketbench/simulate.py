"""Generates sessions from a model of the engine loop, for tests and for trying the tool without a phone.

The model follows the llama.cpp loop in RunAnywhere v0.20.27. The prompt is always evaluated in full, text
is withheld until more than 13 bytes are waiting, and the engine reports how often it released text as its
token count. Files made here name their chip "simulated", and reports built from them say so.
"""

from __future__ import annotations

import json
import math
import random
from pathlib import Path

HELD_BYTES = 13
S = 10**9


class _Phone:
    def __init__(self, rng, decode_tps, prefill_tps, noise, throttle_to):
        self.rng, self.decode_tps, self.prefill_tps = rng, decode_tps, prefill_tps
        self.noise, self.throttle_to = noise, throttle_to
        self.now = 5 * S
        self.busy_since: int | None = None
        self.records: list[dict] = []
        self.headroom = 0.38
        self.headroom_seen: float | None = None
        self.next_sample = self.next_headroom = 0

    def speed(self) -> float:
        """Share of full speed left. Drops towards ``throttle_to`` the longer the phone stays busy."""
        if self.busy_since is None or self.throttle_to >= 1:
            return 1.0
        minutes = (self.now - self.busy_since) / S / 60
        return self.throttle_to + (1 - self.throttle_to) * math.exp(-minutes / 2.5)

    def jitter(self) -> float:
        return max(0.5, self.rng.gauss(1, self.noise)) if self.noise else 1.0

    def advance(self, ns: float, target: float) -> None:
        """Moves time forward, sampling on the way as the app does: twice a second, headroom every 10 s."""
        stop = self.now + round(ns)
        while self.next_sample <= stop:
            at = max(self.next_sample, self.now)
            self.headroom += (target - self.headroom) * 0.5 / 75
            if at >= self.next_headroom:
                self.headroom_seen = round(self.headroom, 3)
                self.next_headroom = at + 10 * S
            private = 310_000 + self.rng.randint(0, 4_000)
            clock = round(2900 * (0.45 + 0.55 * self.speed()))
            self.records.append(
                {
                    "t": "sample", "at_ns": at, "rss_kb": 158_000 + private, "rss_file_kb": 158_000,
                    "rss_private_kb": private, "cpu_mhz": [1800] * 4 + [clock] * 4,
                    "headroom": self.headroom_seen, "thermal_status": 0 if self.headroom < 0.9 else 2,
                    "battery_c": round(29 + 12 * self.headroom, 1),
                }
            )  # fmt: skip
            self.next_sample = at + S // 2
        self.now = stop

    def generate(self, trial_id, pair, prompt_tokens, requested) -> None:
        start = self.now
        speed = self.speed() * self.jitter()
        tokens_in = prompt_tokens + 18
        prefill = tokens_in / (self.prefill_tps * speed) * S
        step = S / (self.decode_tps * speed)
        held, first, releases = 0, None, 0
        for index in range(requested):
            held += self.rng.randint(2, 6)
            if held > HELD_BYTES:
                first = first if first is not None else prefill + index * step
                held = HELD_BYTES
                releases += 1
        last = prefill + requested * step
        first = first if first is not None else last
        releases += 1  # whatever is still held goes out at the end
        window = last - first
        # The SDK divides releases by the time between them. Both start late, so the rate comes out right.
        sdk = (releases - 1) / window * S if window > 0 else releases / last * S
        self.advance(last, target=1.02)
        self.records.append(
            {
                "t": "trial", "id": trial_id, "pair": pair, "start_ns": start, "req_out": requested,
                "in": tokens_in, "cached": None, "out": requested, "out_reported": releases, "out_exact": True,
                "wall_ns": self.now - start,
                "first_text_ns": round(first), "first_answer_ns": round(first), "sdk_tps": round(sdk, 4),
                "sdk_ttft_ms": round(first / 1e6), "valid": True, "reason": None,
            }
        )  # fmt: skip

    def event(self, kind, waited=None, met=None, basis=None) -> None:
        self.records.append(
            {"t": "event", "at_ns": self.now, "kind": kind, "waited_ms": waited, "met": met, "basis": basis}
        )

    def cool_down(self, start: float) -> None:
        waited = 0
        while self.headroom > start + 0.05 and waited < 180_000:
            self.advance(10 * S, target=0.36)
            waited += 10_000
        self.event("cooldown", waited, self.headroom <= start + 0.05, "headroom")


def records(
    plan: str = "baseline",
    seed: int = 1,
    decode_tps: float = 12.0,
    prefill_tps: float = 95.0,
    noise: float = 0.015,
    throttle_to: float = 0.65,
    duration_s: int = 600,
) -> list[dict]:
    rng = random.Random(seed)
    phone = _Phone(rng, decode_tps, prefill_tps, noise, throttle_to if plan == "sustained" else 1.0)
    header = {
        "t": "header", "session_id": f"simulated-{plan}-{seed}", "created_at": "2026-01-01T00:00:00Z",
        "app_version": "simulated", "sdk_version": "simulated", "plan_id": plan, "plan_version": 1,
        "device": {
            "manufacturer": "PocketBench", "model": "Simulated phone", "soc": "simulated", "android_sdk": 36,
            "cores": 8, "ram_bytes": 8 * 1024**3, "threads_inferred": 6,
        },
        "conditions": [], "schema": 1,
    }  # fmt: skip
    phone.advance(1.4 * S, target=0.5)
    phone.records.append(
        {
            "t": "model", "at_ns": phone.now, "id": "simulated", "name": "Simulated model",
            "file": "simulated.gguf", "quantization": "Q4_K_M", "sha256": "ab" * 32,
            "size_bytes": 158_000_000, "context_length": 4096, "backend": "simulated",
            "tail_steps": 0, "load_ns": round(1.4 * S), "first_load": True,
        }
    )  # fmt: skip
    phone.event("warmup")
    if plan == "baseline":
        cool = phone.headroom
        for repeat in range(1, 6):
            for size in (64, 256, 1024):
                if (repeat, size) != (1, 64):
                    phone.cool_down(cool)
                phone.generate(f"p{size}-{repeat}-short", f"p{size}-{repeat}", size, 1)
                phone.generate(f"p{size}-{repeat}-long", f"p{size}-{repeat}", size, 128)
    elif plan == "sustained":
        phone.busy_since = phone.now
        phone.generate("probe-start", None, 256, 1)
        start, index = phone.now, 0
        while phone.now - start < duration_s * S:
            index += 1
            phone.generate(f"loop-{index}", None, 256, 256)
        phone.generate("probe-end", None, 256, 1)
    else:
        raise ValueError(f"unknown plan {plan!r}; use baseline or sustained")
    trials = sum(1 for r in phone.records if r["t"] == "trial")
    end = {
        "t": "end",
        "at_ns": phone.now,
        "status": "completed",
        "valid": trials,
        "invalid": 0,
        "detail": None,
    }
    return [header, *phone.records, end]


def write(path: str | Path, **options) -> None:
    lines = [json.dumps(record, separators=(",", ":")) for record in records(**options)]
    Path(path).write_text("\n".join(lines) + "\n", encoding="utf-8")
