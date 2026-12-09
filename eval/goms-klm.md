# GOMS Analysis: Keystroke-Level Model (KLM)

This analysis predicts how long it takes to send a sticker with each retrieval method: **Browse**, **Exact label**, and **StickerRecall**. It is based on GOMS and the Keystroke-Level Model from Lecture 8 (Card, Moran & Newell).

KLM is a calculation rather than a user study. In essence, I list every small action (operator) an individual performs, assign each one a standard time, and add them up. Hence, it predicts how long an **expert, error-free** user would take.

---

## 1. GOMS breakdown

| GOMS element | For StickerRecall |
|---|---|
| **Goal** | Send a sticker that expresses what you mean in a group chat |
| **Subgoals** | Find the right sticker → select it → send it |
| **Operators** | Think (M), tap a key (K), point (P), tap/press (B) |
| **Methods** | A. Browse the sticker grid · B. Type the exact label · C. Type naturally and tap a StickerRecall suggestion |
| **Selection rules** | Browse if you don't remember the label; Exact if you remember it word-for-word; StickerRecall whenever you're typing |

## 2. Operators and times

The times below are the KLM values used in Lectures 8–9.

| Operator | Meaning | Time |
|---|---|---|
| **M** | Mental preparation: decide, recall, visually search | 1.2 s |
| **K** | One keystroke (tap one letter) | 0.2 s |
| **P** | Point the finger to an on-screen target | 0.5 s |
| **B** | Tap / press | 0.1 s |

I left out **H** (moving the hand between the mouse and keyboard), since a phone only has one input surface. Additionally, a **scroll** is modeled as P + B (placing the finger and swiping).

## 3. Task

> Your friend texts that they haven't started studying for tomorrow's final. You want to send the 🍳 *you're cooked* sticker.

The prototype facts used below:
- The browse panel shows **12 stickers (3 rows of 4) per screen**, and the set has **24 stickers**.
- StickerRecall shows up to 3 suggestions above the text box once a sticker's similarity passes the 0.47 threshold.

---

## 4. Methods

### A. Browse (scroll the sticker grid)

**If the sticker is on the first screen (no scroll):**

| # | Action | Op | Time |
|---|---|---|---|
| 1 | Decide to send a sticker | M | 1.2 |
| 2 | Tap the sticker button | P + B | 0.6 |
| 3 | Visually search the grid | M | 1.2 |
| 4 | Tap the sticker | P + B | 0.6 |
| | **Total** | 2M + 2P + 2B | **3.6 s** |

**Each extra screen to scroll** adds a scroll (P + B, 0.6 s) and another search (M, 1.2 s), which is **+1.8 s**.

**Average over all sticker positions:** with 24 stickers on 2 screens, half of the stickers need 0 scrolls and half need 1, so the average is 0.5 scrolls:
3.6 + 0.5 × 1.8 = **4.5 s**

### B. Exact label (type the label word-for-word)

| # | Action | Op | Time |
|---|---|---|---|
| 1 | Recall the exact label | M | 1.2 |
| 2 | Type "you're cooked" (13 characters) | 13K | 2.6 |
| 3 | Check the suggestion | M | 1.2 |
| 4 | Tap it | P + B | 0.6 |
| | **Total** | 2M + 13K + P + B | **5.6 s** |

⚠️ However, this only works **if the individual remembers the exact label**. If they don't, they pay for a failed attempt and then have to browse anyway, which takes about 5.6 + 4.5 ≈ **10 s**.

### C. StickerRecall (type naturally, tap the suggestion)

| # | Action | Op | Time |
|---|---|---|---|
| 1 | Start typing a reply | M | 1.2 |
| 2 | Type "it's over" (9 characters) until the suggestion appears | 9K | 1.8 |
| 3 | Notice the suggestion | M | 1.2 |
| 4 | Tap it | P + B | 0.6 |
| | **Total** | 2M + 9K + P + B | **4.8 s** |

No exact recall is needed, since any phrasing with the same meaning works (91.7% top-3 accuracy in the offline test).

**If the individual is already typing a reply** (the sticker goes along with a message they would write anyway), the typing isn't extra work. Hence, the **added** cost of the sticker is only:
M + P + B = **1.8 s**

---

## 5. Comparison

### Standalone (the user only wants to send a sticker)

| Method | Predicted time | Needs exact recall? | Notes |
|---|---|---|---|
| Browse (24 stickers, average) | **4.5 s** | No | Gets slower as the collection grows |
| Exact label | 5.6 s (≈10 s if the label is forgotten) | **Yes** | Fails on paraphrases/slang (25% accuracy offline) |
| StickerRecall | 4.8 s | No | Constant, regardless of collection size |

### Sticker added to a message the user is already typing

| Method | Extra time for the sticker |
|---|---|
| Browse (24 stickers, average) | 4.5 s |
| Exact label | ~1.8 s only if the message happens to contain the exact label; otherwise ≈ 5.6 s+ |
| **StickerRecall** | **1.8 s** |

### How Browse scales with collection size

The average number of scrolls is (screens − 1) / 2, with 12 stickers per screen.

| Stickers in collection | Screens | Avg. scrolls | Browse time | StickerRecall time |
|---|---|---|---|---|
| 12 | 1 | 0 | 3.6 s | 4.8 s (1.8 s if typing anyway) |
| 24 (our prototype) | 2 | 0.5 | 4.5 s | 4.8 s (1.8 s) |
| 48 | 4 | 1.5 | 6.3 s | 4.8 s (1.8 s) |
| 96 | 8 | 3.5 | 9.9 s | 4.8 s (1.8 s) |
| 200 | 17 | 8 | 18.0 s | 4.8 s (1.8 s) |

**Break-even:** when used on its own, StickerRecall becomes faster than browsing once the collection passes about **28 stickers** (solving 3.6 + 1.8 × (n/12 − 1)/2 > 4.8 gives n > 28). Additionally, sticker collections in real apps are often much larger than that.

---

## 6. Findings

1. **For a small collection, browsing is competitive in raw time.** With 24 stickers, browsing (4.5 s) is about as fast as using StickerRecall on its own (4.8 s).
2. **However, browsing doesn't scale.** Every extra screen of stickers adds 1.8 s, whereas StickerRecall's time stays constant. Hence, at 96 stickers, browsing takes about twice as long.
3. **StickerRecall is cheapest when the individual is already typing.** Adding a sticker costs only 1.8 s, versus at least 4.5 s to browse.
4. **The exact label's time is misleading on its own.** KLM assumes the user remembers the exact label. However, in practice recall fails often (exact matching found the right sticker for only 25% of the test messages), which turns 5.6 s into about 10 s. In essence, StickerRecall replaces **recall** with **recognition**, in line with Nielsen's heuristic #6, "recognition rather than recall".

## 7. Limitations of this analysis

- **KLM assumes expert, error-free use** (a known GOMS limitation from Lecture 8). Hence, it ignores failed searches, wrong suggestions, and learning. The offline accuracy test covers that side instead.
- **The operator times come from desktop studies.** Phone touch times may differ. However, the same values are used for every method, so the comparison is still fair.
- **"9 characters until the suggestion appears" is an estimate for this example.** The real number depends on the message.
- **Visual search is a single M (1.2 s)** whether the screen shows 3 suggestions or 12 stickers. In reality, searching through 12 items takes longer than checking 3 (Hick's law could model this difference). Hence, if anything, these numbers **favor browsing**.
