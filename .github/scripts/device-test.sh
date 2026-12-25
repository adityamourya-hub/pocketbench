#!/usr/bin/env bash
# Runs on an emulator in CI: the UI test with real inference, then the same thing through adb.
# Speeds measured here describe the CI machine and are never published as results.
set -uo pipefail
PKG=io.github.adityamouryahub.pocketbench
MODEL=lfm2.5-230m-q4_k_m
OUT=device-test
mkdir -p "$OUT"
failed=0

# One annotation with line breaks: GitHub shows only the first ten of a step.
note() { local text; text=$(head -c 6000 | sed 's/%/%25/g' | awk 'NF { printf "%s%%0A", $0 }'); [ -n "$text" ] && echo "::$1::$text"; }

adb install -r "$(find apk -path '*apk/debug*' -name '*.apk' | head -1)"
adb install -r "$(find apk -path '*androidTest*' -name '*.apk' | head -1)"
adb logcat -c

adb shell am instrument -w "$PKG.test/androidx.test.runner.AndroidJUnitRunner" | tee "$OUT/ui-test.txt"
adb exec-out screencap -p > "$OUT/after-ui-test.png"
if ! grep -q "^OK (" "$OUT/ui-test.txt"; then
  failed=1
  grep -vE "^\s+at (androidx|java|android|kotlin|org.junit)" "$OUT/ui-test.txt" | head -30 | note error
fi

if pocketbench run --plan smoke --model "$MODEL" --session ci-smoke -o "$OUT/ci-smoke.jsonl" --timeout 20 \
  --allow charging --allow temperature --allow memory --allow battery; then
  pocketbench report "$OUT/ci-smoke.jsonl" -o "$OUT/ci-smoke.html"
  pocketbench validate "$OUT/ci-smoke.jsonl" | note notice
  grep -E '"t":"(model|trial|end)"' "$OUT/ci-smoke.jsonl" | cut -c1-420 | head -8 | note notice
  # Two ways of measuring the same speed. A shared CI machine is too noisy for a tight limit, so this
  # only catches gross errors, such as a wrong token count or unit.
  python - "$OUT/ci-smoke.jsonl" <<'PY' | note notice || { failed=1; echo "timing methods disagree" | note error; }
import sys
from pocketbench import session, stats
row = stats.analyse(session.load(sys.argv[1])).baseline[0]
print(f"decode {row.decode.values}, cross-check {row.paired.values}, apart {row.disagreement:.1%}")
sys.exit(row.disagreement > 0.5)
PY
  grep '"t":"sample"' "$OUT/ci-smoke.jsonl" | tail -1 | note notice
else
  failed=1
  echo "pocketbench run failed" | note error
fi
adb exec-out screencap -p > "$OUT/result.png"

expect() { # name, text that `pocketbench validate` must print
  local got; got=$(pocketbench validate "$OUT/$1.jsonl" 2>&1)
  if [[ "$got" == *"$2"* ]]; then echo "$got" | note notice; else
    failed=1; printf 'Expected "%s" but got:\n%s\n' "$2" "$got" | note error
  fi
}

# An emulator always charges, so without an override the app must refuse, and say so in the file.
pocketbench run --plan smoke --model "$MODEL" --session ci-refused -o "$OUT/ci-refused.jsonl" --timeout 3
expect ci-refused refused

# Kill the app in the middle of a run. The next launch has to close the file with a reason.
pocketbench run --plan baseline --model "$MODEL" --session ci-killed -o "$OUT/ci-killed.jsonl" --timeout 5 \
  --allow charging --allow temperature --allow memory --allow battery &
runner=$!
for _ in $(seq 60); do
  adb exec-out run-as "$PKG" cat files/sessions/ci-killed.jsonl 2>/dev/null | grep -q '"t":"trial"' && break
  sleep 1
done
adb shell am force-stop "$PKG"
sleep 2
adb shell am start -n "$PKG/$PKG.MainActivity" >/dev/null
wait "$runner"
expect ci-killed crashed

adb logcat -d > "$OUT/logcat.txt"
if [ "$failed" = 1 ]; then
  grep -E "AndroidRuntime|FATAL|LLM.LlamaCpp|RunAnywhere.*(rror|ail)" "$OUT/logcat.txt" | tail -25 | cut -c1-300 | note error
fi
exit "$failed"
