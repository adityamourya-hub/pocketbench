# PocketBench

[![CI](https://github.com/adityamourya-hub/pocketbench/actions/workflows/ci.yml/badge.svg)](https://github.com/adityamourya-hub/pocketbench/actions/workflows/ci.yml)
[![License: Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)

PocketBench measures how fast a language model really runs on an Android phone, and how much of that
speed is left after ten minutes.

It is an Android app that runs GGUF models through the [RunAnywhere](https://github.com/RunanywhereAI/runanywhere-sdks)
SDK, plus a Python tool that turns the raw data into reports and comparisons.

![A PocketBench report for a sustained run, made from simulated data](docs/images/report-sustained.png)

*A report made from simulated data. No published phone results exist yet:
[yours could be the first](CONTRIBUTING.md#sharing-results).*

![The app: choosing a model and test, results of a sustained run, and the dark theme](docs/images/app.png)

*The app in an emulator. The speeds belong to the computer it ran on, not to a phone.*

## What it does differently

- **Speeds that are measured twice.** The engine reports its first token late, miscounts tokens and
  leaves out prefill. PocketBench works around all three and checks decode speed with a second,
  independent measurement. [How and why](docs/METHOD.md).
- **Sustained load.** Ten minutes without a pause, with temperature alongside speed.
- **Bad trials are shown, not hidden.** If the app lost the foreground or the model stopped early, the
  trial is kept, explained and left out of the results.
- **Raw data.** Each session is a plain text file with every trial and sample, in a
  [documented format](docs/SCHEMA.md).

## Try it on a phone

You need an arm64 phone with Android 11 or later and about 150 MB for the smallest model.

1. Get the APK from the [latest release](https://github.com/adityamourya-hub/pocketbench/releases), or
   build it as shown below.
2. Open the app, pick a model and download it.
3. Unplug the phone, turn on airplane mode and start **Quick check**. If that works, run **Baseline** or
   **Sustained**.

| Test | Time | What you learn |
| --- | --- | --- |
| Quick check | a minute or two | Whether everything works. Too short to compare anything |
| Baseline | depends on the model and on cooldowns | Decode and prefill speed at three prompt lengths |
| Sustained | just over 10 minutes | How far the phone slows down under load |

Besides the built-in models, you can paste a link to any `.gguf` file.

## Use it from a computer

The Python tool has no dependencies and needs Python 3.10 or later.

```bash
pip install "git+https://github.com/adityamourya-hub/pocketbench#subdirectory=python"

pocketbench simulate -o demo.jsonl     # no phone needed
pocketbench report demo.jsonl          # writes demo.html
```

With a phone connected over adb and a debug build installed:

```bash
pocketbench run --plan baseline --model lfm2.5-230m-q4_k_m -o a.jsonl
pocketbench compare a.jsonl b.jsonl
```

A USB cable also charges the phone, which the app refuses by default. Use wireless debugging, or add
`--allow charging`, and the report will note it.

## Build it

You need JDK 21 and the Android SDK with platform 37. Android Studio can install both.

```bash
./gradlew :app:installDebug      # build and install on a connected phone
./gradlew :core:test             # measurement logic, no phone needed
pip install -e "python[dev]" && python -m pytest python
```

| Directory | Contents |
| --- | --- |
| [`core/`](core) | Plans, timing, validity rules and the session file. Plain Kotlin, no Android |
| [`app/`](app) | Screens, sensors and the RunAnywhere adapter |
| [`python/`](python) | The `pocketbench` command |
| [`schema/`](schema) | File format, examples and test vectors shared by both languages |
| [`docs/`](docs) | [Method](docs/METHOD.md) and [file format](docs/SCHEMA.md) |

CI runs all tests, then downloads a real model in an Android emulator and runs the quick check through
the app's own screens and again over adb.

## Status

Early. The measurement logic is well tested and the app runs real models in an emulator, but it has not
been checked against `llama-bench` on a physical phone yet. Until then, treat results as provisional.
Known limits, such as CPU-only inference, are listed in [METHOD.md](docs/METHOD.md#known-limits).

## Contributing

Results from real phones are the most useful contribution right now. [CONTRIBUTING.md](CONTRIBUTING.md)
explains how to share them and how to work on the code.

## License

PocketBench is [Apache 2.0](LICENSE). The RunAnywhere SDK it links to has
[its own license](https://github.com/RunanywhereAI/runanywhere-sdks/blob/v0.20.27/LICENSE), which is free
for individuals, education, open source and small companies but not for everyone. Models have their
own licenses too. PocketBench is not affiliated with RunAnywhere.
