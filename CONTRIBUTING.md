# Contributing

Thank you for helping. Small fixes can go straight to a pull request. For anything that changes how
something is measured, please open an issue first.

## Sharing results

Results from real phones are what the project needs most.

1. Unplug the phone, let it cool down, close other apps and turn on airplane mode.
2. Run **Baseline** or **Sustained** and tap **Share session file**.
3. Open a [results issue](https://github.com/adityamourya-hub/pocketbench/issues/new?template=results.yml)
   and attach the file. GitHub does not accept `.jsonl`, so zip it or rename it to `.txt`.

The file contains the phone's model, chip, Android version, memory and temperatures. It has no
account, location, prompts of yours or generated text.

A comparison with `llama-bench` on the same phone and model file is especially welcome.

## Working on the code

```bash
./gradlew :core:test :app:testDebugUnitTest :app:lintDebug
pip install -e "python[dev]"
ruff check python && ruff format python
python -m pytest python
```

- **Measurement logic belongs in `core/`**, where it can be tested without a phone. `FakeEngine` has
  known costs, so a test can say exactly what the answer should be.
- **Write the failing test first**, at least for anything that affects a number.
- **The timing formula exists twice**, in Kotlin for the phone and in Python for reports. Both must pass
  `schema/vectors/two_point.json`. Add a case there when you change either.
- **The file format is a contract.** If the app should write something new, update
  `schema/session.schema.json` and `docs/SCHEMA.md`, then refresh the example:
  `UPDATE_EXAMPLES=1 ./gradlew :core:test --rerun`.
- **Changing a test plan means raising its version.** Otherwise old and new results would be compared as
  if they were alike.
- **Upgrading RunAnywhere** needs a look at its source. See the checklist in
  [docs/METHOD.md](docs/METHOD.md#before-upgrading-the-sdk).

To run the device test, which downloads a model of about 150 MB:

```bash
./gradlew :app:connectedDebugAndroidTest
```

## Conduct

Be kind and assume good faith. The [code of conduct](CODE_OF_CONDUCT.md) applies everywhere in the
project.
