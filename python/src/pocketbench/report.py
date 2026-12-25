"""One session as a self-contained HTML page."""

from __future__ import annotations

from html import escape
from itertools import pairwise

from pocketbench import __version__, charts
from pocketbench.charts import number
from pocketbench.session import Session
from pocketbench.stats import Analysis, BaselineRow, Spread, analyse

# Two independent methods should agree within noise. More than this points to a wrong token count.
MAX_DISAGREEMENT = 0.10

REASONS = {
    "left_foreground": "The app left the foreground",
    "hang": "The engine stopped responding",
    "no_result": "The engine ended without a result",
    "estimated_counts": "The engine only estimated its token counts",
    "no_rate": "The engine did not report a speed",
    "short_output": "The model stopped before half the requested length",
    "prompt_cached": "Part of the prompt came from the cache",
}

CSS = """
:root{color-scheme:light dark;--page:#f6f6f4;--card:#fff;--ink:#191919;--quiet:#666;--rule:#e4e4e0;
--series:#257de0;--warn:#fbb315}
@media (prefers-color-scheme:dark){:root{--page:#111;--card:#191919;--ink:#efefef;--quiet:#9c9c9c;
--rule:#333;--series:#338ced}}
*{box-sizing:border-box}
body{margin:0;background:var(--page);color:var(--ink);font:16px/1.5 system-ui,sans-serif}
main{max-width:800px;margin:0 auto;padding:40px 20px 64px}
h1{font-size:28px;line-height:1.2;margin:0 0 4px;text-wrap:balance}
h2{font-size:18px;margin:0 0 2px}
p{margin:0 0 12px;max-width:68ch}
.sub,.note{color:var(--quiet)}.note{font-size:14px}
section{background:var(--card);border-radius:10px;padding:20px 22px;margin-top:16px}
.banner{border-left:4px solid var(--warn);background:var(--card);padding:12px 16px;margin:20px 0 0;border-radius:6px}
.banner p:last-child{margin:0}
dl{display:grid;grid-template-columns:repeat(auto-fit,minmax(150px,1fr));gap:20px;margin:0}
dt{color:var(--quiet);font-size:14px}dd{margin:0;font-size:26px;font-weight:600;line-height:1.25}
dd small{font-size:14px;font-weight:400;color:var(--quiet);display:block}
.scroll{overflow-x:auto}
table{border-collapse:collapse;width:100%;font-size:14px;font-variant-numeric:tabular-nums}
th,td{text-align:right;padding:7px 10px;border-bottom:1px solid var(--rule);white-space:nowrap}
th:first-child,td:first-child{text-align:left;padding-left:0}th{font-weight:500;color:var(--quiet)}
.facts td{text-align:left;white-space:normal;overflow-wrap:anywhere}.facts td:first-child{color:var(--quiet);width:38%}
svg{display:block;width:100%;min-width:560px;height:auto;margin-top:8px}
svg text{font:12px system-ui,sans-serif;fill:var(--quiet)}svg .k{fill:var(--ink);font-size:13px}
svg .v{fill:var(--ink);font-size:13px;font-weight:600}
.grid{stroke:var(--rule)}.range{stroke:var(--series);stroke-width:2;opacity:.35}
.dot{fill:var(--series);fill-opacity:.75;stroke:var(--card);stroke-width:1.5}.median{stroke:var(--ink);stroke-width:2}
.line{fill:none;stroke:var(--series);stroke-width:2;stroke-linejoin:round;stroke-linecap:round}
.limit{stroke:var(--quiet);stroke-width:1.5;stroke-dasharray:6 4}.cross{stroke:var(--quiet)}
#tip{position:fixed;pointer-events:none;background:var(--ink);color:var(--page);padding:4px 9px;border-radius:5px;
font-size:13px;opacity:0}
#tip b{display:block}
"""

JS = """
const tip=document.getElementById('tip');
document.querySelectorAll('svg[data-points]').forEach(svg=>{
 const pts=JSON.parse(svg.dataset.points),cross=svg.querySelector('.cross');let i=pts.length-1;
 const show=()=>{const p=pts[i],r=svg.getBoundingClientRect(),k=r.width/svg.viewBox.baseVal.width;
  cross.setAttribute('x1',p[0]);cross.setAttribute('x2',p[0]);cross.setAttribute('visibility','visible');
  tip.replaceChildren(Object.assign(document.createElement('b'),{textContent:p[1]}),p[2]);
  const x=r.left+p[0]*k;tip.style.left=Math.min(x+10,innerWidth-tip.offsetWidth-8)+'px';
  tip.style.top=r.top+8+'px';tip.style.opacity=1};
 const hide=()=>{cross.setAttribute('visibility','hidden');tip.style.opacity=0};
 svg.addEventListener('pointermove',e=>{const r=svg.getBoundingClientRect();
  const x=(e.clientX-r.left)*svg.viewBox.baseVal.width/r.width;
  i=pts.reduce((b,p,n)=>Math.abs(p[0]-x)<Math.abs(pts[b][0]-x)?n:b,0);show()});
 svg.addEventListener('keydown',e=>{const d={ArrowLeft:-1,ArrowRight:1}[e.key];
  if(d){i=Math.max(0,Math.min(pts.length-1,i+d));show();e.preventDefault()}});
 svg.addEventListener('focus',show);svg.addEventListener('blur',hide);svg.addEventListener('pointerleave',hide)});
"""


def render(session: Session) -> str:
    result = analyse(session)
    model = (session.model or {}).get("name", "No model loaded")
    device = session.header["device"]
    phone = f"{device.get('manufacturer', '')} {device.get('model', '')}".strip()
    body = [
        f"<h1>{escape(model)} on {escape(phone)}</h1>",
        f'<p class="sub">{escape(session.header["plan_id"])} plan, version {session.header["plan_version"]} · '
        f"{escape(session.header['created_at'][:10])}</p>",
        *_banners(session, result),
        _tiles(result),
    ]
    if result.baseline:
        body += _baseline(result.baseline)
    if len(result.sustained) > 1:
        body += _sustained(result)
    body += [_excluded(session, result), _facts(session)]
    return (
        '<!doctype html><html lang="en"><head><meta charset="utf-8">'
        '<meta name="viewport" content="width=device-width,initial-scale=1">'
        f"<title>{escape(model)} on {escape(phone)}</title><style>{CSS}</style></head>"
        f'<body><main>{"".join(body)}</main><div id="tip" role="status"></div><script>{JS}</script></body></html>'
    )


def _doubtful(row: BaselineRow) -> bool:
    """Judged on the shortest prompt only: with long ones, varying prefill time moves the cross-check."""
    return (
        row.paired is not None and row.disagreement > MAX_DISAGREEMENT and not row.decode.overlaps(row.paired)
    )


def _banner(title: str, text: str) -> str:
    return f'<div class="banner"><p><strong>{escape(title)}</strong><br>{escape(text)}</p></div>'


def _banners(session: Session, result: Analysis) -> list[str]:
    out = []
    if session.simulated:
        out.append(
            _banner(
                "Simulated data", "This session came from a model of the engine. It is not a measurement."
            )
        )
    if not (result.baseline or result.sustained):
        out.append(
            _banner("No valid results", "No valid trials were recorded. The reasons are listed below.")
        )
    if session.status != "completed":
        detail = (session.end or {}).get("detail") or "Results cover only the part that ran."
        out.append(_banner(f"This run did not complete: {session.status.replace('_', ' ')}", detail))
    failed = [c for c in session.header.get("conditions", []) if not c["ok"] and c["name"] != "airplane_mode"]
    if failed:
        listed = "; ".join(f"{c['name']}: {c['value']}" for c in failed)
        out.append(_banner("Run with checks overridden", f"{listed}. Results may not be comparable."))
    if result.baseline and _doubtful(result.baseline[0]):
        out.append(
            _banner(
                "The two timing methods disagree",
                "The engine's rate and paired timing give clearly different speeds for the shortest prompt, "
                "where they should match. Treat the results as doubtful.",
            )
        )
    if result.missed_cooldowns:
        out.append(
            _banner(
                "The phone did not always cool down",
                f"{result.missed_cooldowns} pauses ended before it was back near its starting temperature.",
            )
        )
    return out


def _tile(label: str, value: str, detail: str = "") -> str:
    small = f"<small>{escape(detail)}</small>" if detail else ""
    return f"<div><dt>{escape(label)}</dt><dd>{escape(value)}{small}</dd></div>"


def _span(values: Spread) -> str:
    return f"{number(values.low)} to {number(values.high)}"


def _tiles(result: Analysis) -> str:
    tiles = []
    if result.baseline:
        row = result.baseline[len(result.baseline) // 2]
        detail = f"tokens/s, {_span(row.decode)}, at {row.prompt_tokens} prompt tokens"
        tiles.append(_tile("Decode speed", number(row.decode.median), detail))
        if row.first_text_ms:
            tiles.append(
                _tile(
                    "Time to first text",
                    f"{number(row.first_text_ms.median / 1e3)} s",
                    "as a user would see it",
                )
            )
    if result.retention is not None:
        tiles.append(_tile("Speed retained", f"{result.retention:.0%}", "last 2 minutes against the first 2"))
    if result.peak_memory:
        memory = result.peak_memory
        split = ""
        if memory.file_kb is not None and memory.private_kb is not None:
            split = (
                f"{memory.file_kb / 1024:,.0f} from the model file, {memory.private_kb / 1024:,.0f} private"
            )
        tiles.append(_tile("Peak memory", f"{memory.resident_kb / 1024:,.0f} MiB", split))
    if result.load_ms is not None:
        tiles.append(_tile("Load time", f"{number(result.load_ms / 1e3)} s"))
    return f"<section><dl>{''.join(tiles)}</dl></section>" if tiles else ""


def _baseline(rows: list[BaselineRow]) -> list[str]:
    names = [f"{row.prompt_tokens:,} tokens" for row in rows]
    out = [
        "<section><h2>Decode speed by prompt length</h2>"
        '<p class="note">Each dot is one generation, the tick is the median. The axis does not start at zero.</p>'
        + charts.ranges(
            "Decode speed by prompt length",
            "tokens/s",
            list(zip(names, (r.decode for r in rows), strict=True)),
        )
        + "</section>"
    ]
    prefill = [(name, row.prefill) for name, row in zip(names, rows, strict=True) if row.prefill]
    if prefill:
        out.append(
            "<section><h2>Prefill speed by prompt length</h2>"
            '<p class="note">How fast the model reads the prompt, not counting cached tokens.</p>'
            + charts.ranges("Prefill speed by prompt length", "tokens/s", prefill)
            + "</section>"
        )
    cells = "".join(
        f"<tr><td>{escape(name)}</td><td>{row.pairs}</td><td>{number(row.decode.median)}</td>"
        f"<td>{_span(row.decode)}</td><td>{number(row.prefill.median) if row.prefill else 'n/a'}</td>"
        f"<td>{number(row.first_text_ms.median) if row.first_text_ms else 'n/a'}</td>"
        f"<td>{number(row.paired.median) if row.paired else 'n/a'}</td></tr>"
        for name, row in zip(names, rows, strict=True)
    )
    out.append(
        "<section><h2>All baseline figures</h2>"
        '<p class="note">Medians, speeds in tokens/s. The cross-check measures decode speed '
        "a second way. It should be close for short prompts and gets noisier with longer ones.</p>"
        '<div class="scroll"><table><thead><tr><th>Prompt</th><th>Runs</th><th>Decode</th>'
        "<th>Range</th><th>Prefill</th><th>First text, ms</th><th>Cross-check</th></tr></thead>"
        f"<tbody>{cells}</tbody></table></div></section>"
    )
    return out


def _sustained(result: Analysis) -> list[str]:
    end = max(p.seconds for p in (*result.sustained, *result.headroom))
    out = [
        "<section><h2>Decode speed under sustained load</h2>"
        '<p class="note">Back-to-back generations with no pauses, at the rate the SDK reports.</p>'
        + charts.line("Decode speed under sustained load", "tokens/s", result.sustained, end=end)
    ]
    if len(result.headroom) > 1:
        out.append(
            '<h2>Thermal headroom</h2><p class="note">Higher is hotter. Android reports 1.0 at severe throttling.</p>'
            + charts.line(
                "Thermal headroom", "", _thin(result.headroom), limit=(1.0, "Severe throttling, 1.0"), end=end
            )
        )
    out.append("</section>")
    rows = "".join(
        f"<tr><td>{i}</td><td>{p.seconds / 60:.1f}</td><td>{number(p.value)}</td></tr>"
        for i, p in enumerate(result.sustained, 1)
    )
    out.append(
        '<section><details><summary>Every iteration as a table</summary><div class="scroll"><table><thead><tr>'
        f"<th>Iteration</th><th>Start, min</th><th>Tokens/s</th></tr></thead><tbody>{rows}</tbody></table></div>"
        "</details></section>"
    )
    return ["".join(out)]


def _thin(points):
    """Headroom changes every ten seconds but is sampled twice a second."""
    kept = [points[0]]
    kept += [p for before, p in pairwise(points) if p.value != before.value]
    return [*kept, points[-1]] if kept[-1] != points[-1] else kept


def _excluded(session: Session, result: Analysis) -> str:
    if not result.excluded:
        return ""
    rows = "".join(
        f"<tr><td>{escape(REASONS.get(reason, reason))}</td><td>{count}</td></tr>"
        for reason, count in sorted(result.excluded.items(), key=lambda item: -item[1])
    )
    return (
        "<section><h2>Left out of the results</h2>"
        f'<p class="note">{len(session.trials)} trials ran. These stay in the session file but count towards nothing.</p>'
        f"<table><thead><tr><th>Reason</th><th>Count</th></tr></thead><tbody>{rows}</tbody></table></section>"
    )


def _facts(session: Session) -> str:
    device, model = session.header["device"], session.model or {}
    facts = [
        ("Chip", device.get("soc")),
        ("Android API level", device.get("android_sdk")),
        (
            "Cores, and threads the engine is expected to use",
            f"{device.get('cores')}, {device.get('threads_inferred')}",
        ),
        ("Model file", model.get("file")),
        ("SHA-256", model.get("sha256")),
        ("Quantization", model.get("quantization")),
        ("Context length", model.get("context_length")),
        ("Backend", model.get("backend")),
        ("App and SDK version", f"{session.header.get('app_version')}, {session.header.get('sdk_version')}"),
        ("Session", session.header["session_id"]),
        ("Report tool", f"pocketbench {__version__}"),
    ]
    rows = "".join(
        f"<tr><td>{escape(k)}</td><td>{escape(str(v))}</td></tr>" for k, v in facts if v is not None
    )
    return f'<section><h2>What was tested</h2><table class="facts"><tbody>{rows}</tbody></table></section>'
