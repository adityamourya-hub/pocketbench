# Session file format, version 1

A session is a text file with one JSON object per line, in the order things happened. The field `t`
names the record type. [`schema/session.schema.json`](../schema/session.schema.json) is the formal
version, and [`schema/examples/engine_double.jsonl`](../schema/examples/engine_double.jsonl) is an
example written by the app's own code.

The file stores what was observed, not results. Every published number is computed from it afterwards,
so a corrected formula can be applied to old sessions.

Fields ending in `_ns` are nanoseconds. `at_ns` and `start_ns` come from one monotonic clock with an
arbitrary zero. All others are durations.

| Record | When | Fields |
| --- | --- | --- |
| `header` | First line, once | `schema`, `session_id`, `created_at`, `app_version`, `sdk_version`, `plan_id`, `plan_version`, `device`, `conditions` |
| `model` | After loading | `id`, `name`, `file`, `quantization`, `sha256`, `size_bytes`, `context_length`, `backend`, `tail_steps`, `load_ns`, `first_load` |
| `trial` | After each generation | see below |
| `sample` | Twice a second | `rss_kb`, `rss_file_kb`, `rss_private_kb`, `cpu_mhz` per core, `headroom`, `thermal_status`, `battery_c` |
| `event` | Between trials | `kind` is `warmup`, `cooldown` or `reload`. Cooldowns add `waited_ms`, `met` and `basis` |
| `end` | Last line | `status`, `valid`, `invalid`, `detail` |
| `crash` | At the next launch, if there is no `end` | `reason`, `description` |

## Trials

| Field | Meaning |
| --- | --- |
| `id` | `p256-3-long` is the long half of the third pair at 256 tokens. Sustained runs use `loop-1`, `loop-2` and so on |
| `pair` | Trials evaluated together. Null in sustained runs |
| `req_out`, `out` | Tokens requested and tokens decoded |
| `out_exact` | Whether `out` is certain. False when the model stopped before the limit |
| `out_reported` | The engine's own count, which can be lower. See [METHOD.md](METHOD.md#the-problem-with-what-the-engine-reports) |
| `in`, `cached` | Prompt tokens, and how many came from the cache. Null when the engine does not say |
| `wall_ns` | Request to final event |
| `first_text_ns` | Request to first text of any kind |
| `first_answer_ns` | Request to first text that is not reasoning |
| `sdk_tps` | Decode rate measured inside the engine. The source of decode speed |
| `sdk_ttft_ms` | The SDK's time to first token, for comparison with `first_text_ns` |
| `valid`, `reason` | Whether the trial counts, and if not, why. See [METHOD.md](METHOD.md#what-is-left-out) |

## Statuses

`completed`, `cancelled`, `refused` (a check failed and was not overridden), `load_failed`,
`engine_hung`, `stopped_hot` and `failed`. A file with neither `end` nor `crash` is still being written,
or belongs to an app that has not been opened since it was killed.

## Changes

`schema` goes up whenever the meaning of a field changes. The tool refuses versions it does not know.
