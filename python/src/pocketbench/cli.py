"""The ``pocketbench`` command."""

from __future__ import annotations

import argparse
import sys
import time
from pathlib import Path

from pocketbench import __version__, adb, compare, report, session, simulate
from pocketbench.charts import number


def _run(args) -> int:
    session_id = args.session or time.strftime(f"%Y%m%d-%H%M%S-{args.plan}")
    device = adb.Device.find(args.serial)
    print(f"Starting {args.plan} on {device.serial}. Keep the app in front and the screen on.")

    def progress(data: bytes) -> None:
        trials = data.count(b'{"t":"trial"')
        print(f"\rTrials recorded: {trials}", end="", flush=True)

    data = device.run_plan(
        args.plan, args.model, session_id, args.allow, args.timeout * 60, progress=progress
    )
    print()
    path = Path(args.output or f"{session_id}.jsonl")
    path.write_bytes(data)
    loaded = session.load(path)
    detail = (loaded.end or {}).get("detail")
    print(f"Saved {path} ({loaded.status}{': ' + detail if detail else ''})")
    return 0 if loaded.status == "completed" else 1


def _pull(args) -> int:
    device = adb.Device.find(args.serial)
    if not args.session:
        names = device.list_sessions()
        print("\n".join(names) if names else "No sessions on this phone yet.")
        return 0
    data = device.pull(args.session)
    if not data:
        raise adb.AdbError(f"No session named {args.session}; run pull without a name to list them")
    path = Path(args.output or f"{args.session}.jsonl")
    path.write_bytes(data)
    print(f"Saved {path}")
    return 0


def _validate(args) -> int:
    for name in args.files:
        loaded = session.load(name)
        invalid = sum(not t["valid"] for t in loaded.trials)
        print(f"{name}: {loaded.status}, {len(loaded.trials)} trials, {invalid} excluded")
        for problem in loaded.problems:
            print(f"  {problem}")
    return 0


def _report(args) -> int:
    loaded = session.load(args.file)
    path = Path(args.output or Path(args.file).with_suffix(".html"))
    path.write_text(report.render(loaded), encoding="utf-8")
    print(f"Wrote {path}")
    return 0


def _compare(args) -> int:
    result = compare.compare(session.load(args.a), session.load(args.b))
    if not result.rows:
        print("The sessions share no valid results.")
        return 1
    width = max(len(row.metric) for row in result.rows)
    print(f"{'':{width}}  {'A':>9}  {'B':>9}  {'B/A':>6}")
    for row in result.rows:
        print(
            f"{row.metric:{width}}  {number(row.a):>9}  {number(row.b):>9}  {row.ratio:>6.2f}  "
            f"{row.unit:8}  {row.verdict}"
        )
    for note in result.notes:
        print(f"Note: {note}")
    return 0


def _simulate(args) -> int:
    simulate.write(args.output, plan=args.plan, seed=args.seed, decode_tps=args.decode_tps)
    print(f"Wrote {args.output} (simulated, not a measurement)")
    return 0


def _parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="pocketbench", description="On-device LLM benchmarks for Android.")
    parser.add_argument("--version", action="version", version=f"pocketbench {__version__}")
    commands = parser.add_subparsers(dest="command", required=True)

    p = commands.add_parser("run", help="run a plan on a connected phone and save the session")
    p.add_argument("--plan", default="baseline", choices=["baseline", "sustained", "smoke"])
    p.add_argument("--model", required=True, help="model id as shown in the app")
    p.add_argument("--session", help="name for the session (default: time and plan)")
    p.add_argument(
        "--allow", action="append", metavar="CHECK", help="run even if this check fails, e.g. charging"
    )
    p.add_argument("--timeout", type=float, default=120, help="minutes to wait (default 120)")
    p.add_argument("--serial", help="which phone, if several are connected")
    p.add_argument("-o", "--output")
    p.set_defaults(run=_run)

    p = commands.add_parser("pull", help="copy a session from the phone, or list them")
    p.add_argument("session", nargs="?")
    p.add_argument("--serial")
    p.add_argument("-o", "--output")
    p.set_defaults(run=_pull)

    p = commands.add_parser("validate", help="check session files and show what they contain")
    p.add_argument("files", nargs="+")
    p.set_defaults(run=_validate)

    p = commands.add_parser("report", help="turn a session into an HTML page")
    p.add_argument("file")
    p.add_argument("-o", "--output")
    p.set_defaults(run=_report)

    p = commands.add_parser("compare", help="compare two sessions of the same plan")
    p.add_argument("a")
    p.add_argument("b")
    p.set_defaults(run=_compare)

    p = commands.add_parser("simulate", help="write a made-up session, to try the tool without a phone")
    p.add_argument("--plan", default="baseline", choices=["baseline", "sustained"])
    p.add_argument("--seed", type=int, default=1)
    p.add_argument("--decode-tps", type=float, default=12.0)
    p.add_argument("-o", "--output", default="simulated.jsonl")
    p.set_defaults(run=_simulate)
    return parser


def main(argv: list[str] | None = None) -> int:
    args = _parser().parse_args(argv)
    try:
        return args.run(args)
    except (session.SessionError, compare.NotComparable, adb.AdbError, OSError) as error:
        print(f"pocketbench: {error}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("\npocketbench: stopped; the run continues on the phone", file=sys.stderr)
        return 130
