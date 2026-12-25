# How PocketBench measures

This page explains what each number means and why the obvious way of measuring it is wrong. If you
think something here is mistaken, please open an issue. The method matters more than the app.

## The problem with what the engine reports

The usual recipe is to stream a response, note when the first token arrives, and take the token count
from the engine. RunAnywhere's llama.cpp engine makes both steps unreliable, because it
[holds text back](https://github.com/RunanywhereAI/runanywhere-sdks/blob/v0.20.27/engines/llamacpp/llamacpp_backend.cpp#L1050).
It has to spot stop sequences such as `<|endoftext|>`, so it releases text only once more than 13
bytes are waiting. For ordinary English that is about three tokens.

- **The first token looks late.** It is reported about three decode steps after it was produced, or
  300 ms at 10 tokens/s. Users do wait for that text, so the delay is real for them. It is just not a
  property of the model.
- **The token count is low.** In version 0.20.27, "output tokens" is
  [the number of text releases](https://github.com/RunanywhereAI/runanywhere-sdks/blob/v0.20.27/engines/llamacpp/rac_llm_llamacpp.cpp#L487).
  The first few tokens share one, so 256 tokens are reported as 252 to 255.
- **Prefill time is never reported.** The field exists but stays 0 when streaming.

The engine's own decode rate is sound in this version. It divides the releases by the time between
them, and both start equally late. PocketBench uses that as an independent check, as described below.

## Two generations instead of one

Each baseline trial is a pair: one generation of a single token, then one of N tokens, with prompts of
the same length. A generation of n tokens costs

```
wall(n) = prefill + (n + tail) * step
```

where `step` is the time to decode one token and `tail` is any decoding that the engine does after the
last token. Subtracting the two removes everything that does not depend on length:

```
step         = (wall(N) - wall(1)) / (N - 1)
decode speed = 1 / step
prefill      = wall(1) - (1 + tail) * step
```

`N` has to be the number of tokens really decoded. When the reported count is within eight of the limit,
the model ran into the limit, so the limit is the true count. When it is further off, the model stopped
by itself and the exact number cannot be known, so the pair is left out. The file keeps both numbers.

`tail` never affects decode speed, only prefill. It is 0 in RunAnywhere 0.20.27. Later versions
[run one more step](https://github.com/RunanywhereAI/runanywhere-sdks/blob/v0.20.37/engines/llamacpp/llamacpp_backend.cpp#L1367)
to restore their prompt cache, which makes it 1. Each session file records the value that applied, as
`tail_steps`.

**What can still go wrong:** if prefill takes longer in one half of the pair than in the other, that
difference leaks into `step`, divided by N − 1. Repeats and cooldowns are there to expose it.

**The cross-check:** the paired result and the SDK's own rate are obtained in different ways, so they
should agree. Reports show both, and warn when they are more than 10% apart. This is how the counting
problem above was found.

## Prompts that cannot be cached

RunAnywhere 0.20.27 evaluates every prompt in full. Later versions keep the last prompt's state and
skip whatever the next one shares with it, so a repeated prompt would look nearly free from the second
trial on.

Every prompt therefore starts with four words that are unique within the session. The rest of the text
is the same for a given size, so both halves of a pair cost the same to evaluate. Where the engine
reports cached tokens, a trial with more than 64 of them is excluded. The chat template accounts for
the rest.

## Heat

Phones slow down as they warm up, and a benchmark warms them up.

- **Baseline** pairs are separated by a cooldown: the app waits until thermal headroom is within 0.05
  of where it started, for at most three minutes. If it does not get there, the report says so.
  Without headroom support the app uses battery temperature, and failing that a fixed pause.
- Prompt sizes are interleaved, so slow drift does not land on one of them.
- **Sustained** runs have no pauses at all. Their result is the speed over the last two minutes as a
  share of the first two.

Headroom comes from
[`PowerManager.getThermalHeadroom`](https://developer.android.com/games/optimize/adpf/thermal). It is
read at most every ten seconds, as Android asks. 1.0 means severe throttling.

A sustained run uses the SDK's own decode rate, because pairs would add a second generation to every
iteration. That rate does not depend on the token count, so iterations that end early still count.

## What is left out

A trial does not count when

| Reason | Meaning |
| --- | --- |
| `left_foreground` | The app was not in front the whole time. Android may move it to slower cores. |
| `short_output` | The model stopped before half the requested length. |
| `uncertain_count` | The model stopped before the limit, so the exact token count is unknown. Applies to pairs only. |
| `estimated_counts` | The engine guessed its token counts. Applies to pairs only. |
| `prompt_cached` | Part of the prompt came from the cache. |
| `hang`, or an engine error code | No event for 60 seconds, or the engine reported a failure. |

It stays in the file with its reason. Nothing is ever retried silently, since a retry would hide the
instability a profiler should expose. The tool also rejects a pair when its halves had different
prompt costs or when the longer half was not slower.

## Memory

Peak memory is the largest resident size seen in `/proc/self/status`, sampled twice a second. It is
split into file-backed and private memory. Model weights are mapped from the file, so they count as
file-backed. Android can drop those pages and read them again, unlike private memory.

## Medians and ranges

Reports show the median, minimum and maximum of the valid pairs. With five repeats, a standard
deviation or a 95th percentile would suggest precision that is not there. `pocketbench compare` calls
two results different only when their ranges do not overlap.

## Known limits

- The llama.cpp engine in the SDK runs on the CPU on Android. These are not GPU or NPU results.
- The SDK neither accepts nor reports a thread count. The app records what the engine's own rule gives:
  the number of cores minus two, between one and eight.
- Load time depends on whether the file is already in memory, which the app cannot control. Only the
  first load in a process is marked as such.
- Energy use is not measured. Battery current readings differ too much between phones to publish
  without checking them against a power meter.
- The SDK may contact its own servers. Turn on airplane mode after downloading a model to rule that out.

## Before upgrading the SDK

The method depends on engine behaviour, so an upgrade is not just a version bump. In
`engines/llamacpp/llamacpp_backend.cpp` of the new version, check:

1. what happens after the decode loop, and set `RunAnywhereEngine.tailSteps` to match;
2. whether `completion_tokens` is still a count of releases. Later versions report the real count, and
   then `ReleaseCount` must no longer be applied;
3. whether a prompt cache exists, and if so pass `cached_input_tokens` through as `cachedTokens`;
4. how the engine picks its thread count, and update `DeviceProbe.info`.

Then raise the version of every test plan in `TestPlan.kt` if results could have moved.
