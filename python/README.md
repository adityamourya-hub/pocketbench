# pocketbench

The command-line companion to the [PocketBench](https://github.com/adityamourya-hub/pocketbench) Android
app. It runs benchmarks on a connected phone, checks session files, and turns them into reports.

```bash
pocketbench run --plan baseline --model lfm2.5-230m-q4_k_m
pocketbench report session.jsonl
pocketbench compare a.jsonl b.jsonl
pocketbench simulate -o demo.jsonl    # try it without a phone
```

No dependencies. Python 3.10 or later.
