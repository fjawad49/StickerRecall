# Offline retrieval evaluation

Test set: 96 sticker messages (24 exact, 24 paraphrase, 24 slang, 24 context) + 20 neutral messages. Stickers: 24.

## Overall (top-k accuracy over the 96 sticker messages)

| Method | Top-1 | Top-3 | MRR | Top-1 (clean*) | Median latency |
|---|---|---|---|---|---|
| exact-label | 25.0% | 25.0% | 0.250 | 24.7% | 0.0 ms |
| semantic | 39.6% | 50.0% | 0.446 | 39.8% | 3.0 ms |
| semantic+lexicon | 57.3% | 69.8% | 0.630 | 58.1% | 0.1 ms |
| semantic+meaning | 65.6% | 76.0% | 0.707 | 66.7% | 0.1 ms |
| semantic+meaning+lexicon | 69.8% | 81.3% | 0.752 | 71.0% | 0.1 ms |
| semantic+expansions | 80.2% | 94.8% | 0.872 | 80.6% | 0.6 ms |
| semantic+expansions+lexicon | 80.2% | 94.8% | 0.872 | 80.6% | 0.6 ms |
| semantic+expansions+lexicon+negatives | 81.3% | 91.7% | 0.865 | 81.7% | 0.9 ms |
| llm (claude, labels only) | 93.8% | 97.9% | 0.957 | 93.5% | 1212 ms |

\* Clean = excluding 3 test message(s) that appear verbatim among the Claude-generated expansions.
On-device latency excludes the one-time model load; LLM latency is per API call. Note: message embeddings are cached after the first semantic method, so only the `semantic` row includes the time to embed the message, and the later rows only measure comparing it with the sticker phrases. For the full time per message (about 4-5 ms), use `npm run bench`.

## Top-1 accuracy by query type

| Method | exact | paraphrase | slang | context |
|---|---|---|---|---|
| exact-label | 100.0% | 0.0% | 0.0% | 0.0% |
| semantic | 100.0% | 20.8% | 29.2% | 8.3% |
| semantic+lexicon | 100.0% | 66.7% | 41.7% | 20.8% |
| semantic+meaning | 100.0% | 91.7% | 45.8% | 25.0% |
| semantic+meaning+lexicon | 100.0% | 91.7% | 58.3% | 29.2% |
| semantic+expansions | 83.3% | 87.5% | 91.7% | 58.3% |
| semantic+expansions+lexicon | 87.5% | 87.5% | 87.5% | 58.3% |
| semantic+expansions+lexicon+negatives | 87.5% | 87.5% | 87.5% | 62.5% |
| llm (claude, labels only) | 100.0% | 100.0% | 91.7% | 83.3% |

## Top-3 accuracy by query type

| Method | exact | paraphrase | slang | context |
|---|---|---|---|---|
| exact-label | 100.0% | 0.0% | 0.0% | 0.0% |
| semantic | 100.0% | 33.3% | 33.3% | 33.3% |
| semantic+lexicon | 100.0% | 79.2% | 58.3% | 41.7% |
| semantic+meaning | 100.0% | 91.7% | 58.3% | 54.2% |
| semantic+meaning+lexicon | 100.0% | 91.7% | 70.8% | 62.5% |
| semantic+expansions | 100.0% | 100.0% | 100.0% | 79.2% |
| semantic+expansions+lexicon | 100.0% | 100.0% | 95.8% | 83.3% |
| semantic+expansions+lexicon+negatives | 100.0% | 95.8% | 95.8% | 75.0% |
| llm (claude, labels only) | 100.0% | 100.0% | 95.8% | 95.8% |

## Suggestion threshold (semantic methods)

The app only shows suggestions whose similarity clears a threshold. Best threshold by F1 (correct sticker shown first vs. anything shown), with the false-suggestion rate on the neutral messages:

| Method | Threshold | Precision | Recall | F1 | False suggestions on neutral msgs |
|---|---|---|---|---|---|
| semantic | 0.39 | 63.5% | 34.4% | 0.446 | 50.0% |
| semantic+lexicon | 0.36 | 63.9% | 47.9% | 0.548 | 75.0% |
| semantic+meaning | 0.38 | 74.0% | 59.4% | 0.659 | 60.0% |
| semantic+meaning+lexicon | 0.29 | 66.7% | 68.8% | 0.677 | 75.0% |
| semantic+expansions | 0.45 | 78.7% | 72.9% | 0.757 | 40.0% |
| semantic+expansions+lexicon | 0.38 | 72.1% | 78.1% | 0.750 | 75.0% |
| semantic+expansions+lexicon+negatives | 0.47 | 83.3% | 72.9% | 0.778 | 20.0% |

## At the app's threshold (0.47)

| Method | False suggestions on neutral msgs | Correct sticker shown first (sticker msgs) |
|---|---|---|
| semantic | 40.0% | 28.1% |
| semantic+lexicon | 60.0% | 35.4% |
| semantic+meaning | 40.0% | 46.9% |
| semantic+meaning+lexicon | 60.0% | 52.1% |
| semantic+expansions | 40.0% | 71.9% |
| semantic+expansions+lexicon | 60.0% | 72.9% |
| semantic+expansions+lexicon+negatives | 20.0% | 72.9% |

Exact-label and LLM false-suggestion rates on neutral messages: exact-label 30.0%, llm (claude, labels only) 40.0%.
