# StickerRecall

Semantic, personalized sticker suggestions while typing.

CSE 518 (Foundations of HCI) individual project, Fall 2026, Stony Brook University. Fahim Jawad.

## Submission

| Item | Link |
|---|---|
| 3-minute demo video | [Google Drive](https://drive.google.com/file/d/1S4460VmrnCq_s5-kSb_uMOTLwi9EcS5h/view?usp=sharing) |
| Source code + code structure | this repo (see [Code structure](#code-structure)) |
| Revised presentation slides | [Google Slides](https://docs.google.com/presentation/d/1QH7vAYPxG531nrOMB8tT12MmZFvFBxS0OwrcqXAykWc/edit?usp=sharing) |
| Final report | Submitted separately (PDF) |

## Overview

Individuals increasingly make custom stickers from their own photos, memes, and inside jokes, and they often give these stickers connotations specific to their friend group. However, finding the right sticker in the middle of a conversation is tedious: you either scroll through a conventional sticker grid, or you search with the exact word you saved it under, which is easy to forget. By the time you find it, the moment has usually passed.

Hence, StickerRecall aims to proactively suggest your own stickers **while you type**, based on what your message *means* rather than the exact words. You label each sticker in your own words (e.g., "you're cooked"), and if you later type something similar like "it's over for you" or "bro is cooked fr", the sticker shows up above the keyboard and you can tap to send it.

I built two versions:

- **Web prototype**: looks like a phone group chat. The chat itself is fake (nobody receives the messages), but the suggestions are real. It has 3 modes (Browse, Exact label, StickerRecall), which are the conditions I compare.
- **Android keyboard**: a real system keyboard (works in Google Messages and other apps, not just my app) with the same suggestion strip on top.

## How it works

1. **Labeling**: each sticker gets the user's own label, plus an optional short meaning.
2. **LLM expansion (once, at labeling time)**: when a sticker is labeled, the Claude API generates ~15 other ways to say the same thing, a mix of paraphrases and slang ("you're done for", "it's over for you", ...). It also writes up to 8 **negative variants**: normal messages that use the label's words in a different sense ("is the chicken cooked yet"). This only happens when a sticker is labeled, never while typing.
3. **Slang lexicon**: a small dictionary (89 terms) adds the common meaning next to slang words before matching, e.g. "bro is cooked fr" becomes "bro is cooked fr (doomed, in trouble) (for real, seriously)".
4. **Semantic matching while typing**: a small embedding model (all-MiniLM-L6-v2, ~23 MB) runs on the device and compares the message against every sticker's label and variants using cosine similarity. The top 3 stickers above a threshold (0.47) are suggested. If the message is closer to one of a sticker's negative variants than to its real phrases, that sticker is hidden (so "i cooked dinner" doesn't suggest "you're cooked").
5. **Feedback loop**: tapping a suggestion gives that sticker a small boost and remembers what you typed as a new phrase for it. Dismissing the suggestions gives them a small penalty.

In essence, the expensive LLM is used once per sticker, and the matching on every message is done by a small, fast model on the phone.

## Results

I tested each method on 96 messages that should match a sticker (24 each of exact wording, paraphrase, slang, and context-only) plus 20 normal messages where no sticker should show up. The normal messages purposely reuse sticker words in their everyday sense (e.g., "i cooked dinner for my family tonight", "my phone is dead, i will text you when it charges").

| Method | Correct sticker first | Correct sticker in top 3 | Time per message | Suggests something on normal messages |
|---|---|---|---|---|
| Exact label | 25% | 25% | ~0 ms | 30% |
| StickerRecall without negatives | 80% | 95% | ~4 ms | 60% |
| **StickerRecall** | 81% | 92% | ~5 ms | 20% |
| Asking Claude on every message | 94% | 98% | ~1.2 s | 40% |

StickerRecall gets close to a full LLM, but it runs on the device, is free, works offline, is about 250x faster, and is half as likely to suggest stickers when it shouldn't. The negative variants are what bring false suggestions down from 60% to 20%, at the cost of a few points of top-3 accuracy. Time per message includes embedding the message and comparing it with every sticker phrase on my laptop (`npm run bench`); on the Android emulator, finding the stickers takes about 31–43 ms.

Additionally, a Keystroke-Level Model (KLM) analysis predicts that adding a sticker to a message you're already typing takes about 1.8 s with StickerRecall vs. about 4.5 s with conventional browsing (24 stickers), and browsing only gets slower as the collection grows.

Full numbers are in [eval/results/results.md](eval/results/results.md) and [eval/goms-klm.md](eval/goms-klm.md), and the report goes over everything in detail.

## Code structure

The matching logic lives in `src/matching/` and is shared by the web app and the evaluation scripts. The Android app is a Kotlin port of the same logic, so both versions give the same suggestions.

```
StickerRecall/
├── index.html, vite.config.ts   web app page + dev server
├── src/                         web app
│   └── matching/                matching logic (shared with the eval scripts)
├── scripts/                     Claude expansion, evaluation, Android export
├── eval/                        test set, KLM analysis, results
├── public/stickers/             sticker images
└── android/                     Android keyboard (Kotlin)
```

### Web app (`src/`)

| File | What it does |
|---|---|
| `index.html` | The page (chat UI + mode buttons) |
| `vite.config.ts` | Dev server setup, plus the `/api/expand` endpoint (Claude variants for new stickers) |
| `src/main.ts` | App logic: chat, suggestion strip, sticker grid, label editor |
| `src/style.css` | Styling |
| `src/stickerStore.ts` | Saves/loads stickers in the browser |
| `src/data/stickers.json` | The 24 sample stickers with labels, meanings, LLM variants and negative variants |

### Matching logic (`src/matching/`)

| File | What it does |
|---|---|
| `semantic.ts` | StickerRecall's matcher: builds phrase vectors, ranks stickers for a message |
| `embedder.ts` | Loads all-MiniLM-L6-v2 and turns text into vectors |
| `lexicon.ts` | Slang dictionary (adds common meanings to slang words) |
| `text.ts` | Text helpers (normalizing, splitting off the last clause, cosine similarity) |
| `feedback.ts` | Learning from taps and dismisses |
| `exact.ts` | Exact label matching (the baseline) |
| `types.ts` | Shared types |

### Scripts (`scripts/`)

| File | What it does |
|---|---|
| `expand-core.ts` | The Claude calls that generate variants and negative variants (shared with the app) |
| `expand-labels.ts` | Generates variants for stickers that don't have them yet |
| `generate-negatives.ts` | Generates negative variants for stickers that don't have them yet |
| `eval-offline.ts` | Accuracy evaluation of all methods, including asking Claude directly |
| `bench-latency.ts` | Real time per message (embedding + matching) |
| `try.ts` | Quick test from the terminal |
| `export-android.ts` | Copies the model, phrase vectors, slang dictionary and images into the Android app |
| `start-emulator.ts` | Starts the Android emulator, selects the StickerRecall keyboard, opens the app |
| `lib.ts` | Helpers for the scripts |

### Evaluation (`eval/`)

| File | What it does |
|---|---|
| `testset.json` | The 116 test messages |
| `goms-klm.md` | KLM time predictions |
| `results/` | Evaluation output: summary tables, per-message results, cached Claude answers |

### Android keyboard (`android/app/src/main/java/io/github/fjawad49/stickerrecall/`)

| File | What it does |
|---|---|
| `StickerKeyboardService.kt` | The keyboard: QWERTY keys, suggestion strip, sticker list (sticker icon) with ＋ to add and a Recent row, sending stickers, Undo |
| `Matcher.kt` | StickerRecall's matcher (same logic as `semantic.ts`) |
| `Embedder.kt` | Runs all-MiniLM-L6-v2 on the phone with ONNX Runtime |
| `BertTokenizer.kt` | Splits text into the model's tokens (same as transformers.js) |
| `Text.kt` | Text helpers + slang dictionary (same as `text.ts` / `lexicon.ts`) |
| `Feedback.kt` | Learning from taps and dismisses (same as `feedback.ts`) |
| `Engine.kt` | Loads everything once, in the background |
| `MainActivity.kt` | Setup screen, settings, self-test |
| `StickersActivity.kt` | "My stickers" screen: add your own sticker (image + your words), regenerate variants, delete |
| `CustomStickers.kt` | Saves stickers added on the phone and asks the laptop's dev server for Claude variants |
| `ChatActivity.kt` | Demo chat (Besties) that accepts stickers (the emulator can't send picture messages), plus the too-late demo |

**How a suggestion happens (web):** `main.ts` waits for typing to pause (120 ms), then calls `SemanticMatcher.rank()` in `semantic.ts`. That normalizes the message and adds slang meanings (`text.ts`, `lexicon.ts`), embeds the whole message and its last clause (`embedder.ts`), compares them with every sticker phrase, hides stickers whose negative variants are closer, adds the feedback boost (`feedback.ts`), and returns the top 3 above the threshold. The Android keyboard does the same steps in `StickerKeyboardService.kt` → `Matcher.kt`.

## Running it

First, get the code (all commands below are run from this folder):

```bash
git clone https://github.com/fjawad49/StickerRecall.git
cd StickerRecall
```

### Web prototype

You need Node.js 20 or newer and an internet connection the first time (to download the model).

```bash
npm install
npm run dev
```

Then open http://localhost:5173. The first time it loads it downloads the model (~23 MB), so wait until it says "On-device model ready". To open it on your phone (same Wi-Fi), use `npm run dev:phone` and open the Network link it prints.

**Trying the web demo:** the page shows a mock group chat called **Besties** (Maya, Jordan, Sam), already started with a few messages about a CSE exam being moved. Nobody actually receives your messages; the chat is there so the suggestions can be tried in a realistic setting.

1. Wait for "On-device model ready" at the top.
2. Pick a mode at the top. These are the 3 conditions I compare:
   - **Browse**: no suggestions, open the sticker grid with the sticker icon next to the message box (the conventional way)
   - **Exact label**: suggestions only if you type a label word-for-word
   - **StickerRecall**: semantic suggestions while typing
3. In **StickerRecall** mode, type something in the message box, e.g. "it's over for you lmao", "bro is cooked fr" or "i can't stop laughing". Up to 3 stickers show up above the box; tap one to send it ("Sticker sent · Undo" lets you take it back), or ✕ to hide suggestions for this message (tap **Show** to bring them back).
4. Try the same message in **Exact label** mode to see the difference.

Other things to try:

- The **"Match details"** checkbox shows why each sticker was suggested (similarity score + the phrase that matched).
- In **Edit my stickers** (top right) you can change any sticker's words, or tap **+ Add sticker** to add your own image with your own words (the **+** tile in the sticker grid does the same). After you change a sticker's words, it automatically gets new "other ways to say it" from Claude.

The sample stickers already have their variants, so the app works without an API key. To generate variants for new stickers, put a Claude API key in a `.env` file (in this folder or the folder above it):

```
ANTHROPIC_API_KEY=sk-ant-...
```

(You can get a key from https://console.anthropic.com. Restart `npm run dev` after adding it.)

Other commands:

- `npm run try -- "some message"`: see what each method suggests for a message
- `npm run eval`: rerun the accuracy test (add `-- --no-llm` to skip the Claude part)
- `npm run bench`: measure time per message
- `npm run expand`: generate variants for stickers that don't have them yet
- `npm run negatives`: generate negative variants for stickers that don't have them yet
- `npm run emulator`: start the Android emulator, select the StickerRecall keyboard and open the app (add `-- --cold` if it gets stuck on a black screen)

### Android keyboard

Needs Android Studio (or the Android SDK) and Java 17+ (the one bundled with Android Studio works). `npm run emulator` uses an existing emulator, so first create one in Android Studio (**Device Manager → Create device**, any phone with API 34 or 35).

```bash
npm install
npm run export-android        # required: creates the model + data files the app needs (not in the repo)
cd android
./gradlew assembleDebug       # builds the app (on Windows cmd/PowerShell: gradlew.bat assembleDebug)
cd ..
npm run emulator              # starts the emulator, installs the app if needed, selects the keyboard, opens the app
npm run dev:phone             # optional (separate terminal): the laptop server for Claude variants of new stickers
```

If Gradle says it can't find Java, point `JAVA_HOME` to Android Studio's bundled one (e.g., `C:\Program Files\Android\Android Studio\jbr` on Windows, `/Applications/Android Studio.app/Contents/jbr/Contents/Home` on macOS).

**Using Android Studio instead of the command line:**

1. Run `npm install` and `npm run export-android` in this folder first (Android Studio doesn't do this step, and the app won't have its model or stickers without it).
2. In Android Studio, choose **File → Open** and select the `android/` folder (not the repo root). Wait for the Gradle sync to finish.
3. Pick your emulator (or a plugged-in phone) in the device dropdown at the top, and press **Run ▶**.
4. When the app opens, tap **1. Enable the StickerRecall keyboard** and **2. Switch to StickerRecall**, then **3. Open the demo chat**.

On a real phone, install the APK with `adb install -r android/app/build/outputs/apk/debug/app-debug.apk`, open the **StickerRecall** app, and tap **1. Enable the StickerRecall keyboard** and **2. Switch to StickerRecall** (`npm run emulator` does these two steps for you on the emulator).

**Trying the Android demo (Besties chat):** tap **3. Open the demo chat**. It opens a mock group chat called **Besties**, starting with Maya saying "guys I just failed my driving test 😭". Type a reply with the StickerRecall keyboard, e.g. "bro is cooked" or "it's over for you lmao", and tap a suggested sticker above the keys. The sticker shows up in the chat, and Maya, Jordan and Sam reply. Each sticker you send plays the next part of the conversation, so you can keep trying stickers (e.g. "I'm so sad rn" or "pizza tonight?" fit the later messages).

The demo chat exists because the Android emulator can't send picture messages (no SIM, so no MMS). **On a real phone, the keyboard also works in real apps**: in Google Messages, tapping a suggestion inserts the sticker as an image, and in apps that don't accept images from keyboards it's copied so you can paste it.

**My sticker list in the keyboard:** while typing, tap the **sticker icon** on the suggestion row to open all your stickers inside the keyboard (tap one to send it, **ABC** to go back to typing).

**Adding your own sticker from the keyboard:** in that list, tap the **＋** tile. It opens your gallery right away, with what you've typed already filled in as the sticker's label. Choose your sticker image (for now you provide the cut-out image yourself; a transparent PNG looks best), adjust your words for it if you want, and tap **Add sticker**. You're sent back to your chat with the new sticker ready. (The same screen is also on the setup screen as **4. My stickers**.) The app sends the label to the laptop's dev server (the same `/api/expand` endpoint the web app uses), which asks Claude for ~15 variants and up to 8 negative variants. The API key stays on the laptop and is never put in the app. The new sticker shows up in the keyboard right away.

- Run `npm run dev:phone` on the laptop first. The emulator reaches it at `http://10.0.2.2:5173` (the default); on a real phone, enter the Network link it prints under "Laptop server".
- If the server isn't running, the sticker is still added with just your own words, and you can tap **Get more ways to say it** later.
- Stickers added on the phone are saved on the phone, separately from the web app's stickers.
- **My stickers** also lists all your stickers (the ones you added, then the 24 samples). Tap one to see your words for it, its meaning, its other ways to say it (from Claude), the messages it should not match ("Not for messages like these"), and the phrases it learned from your taps. Stickers you added can be edited (**Edit words**) or deleted (it asks first).

Other things in the app:

- **Too-late demo** (a second app icon): the same Besties chat, but the keyboard has a sticker grid instead of suggestions, and the friends keep texting while you scroll for the "you're cooked" sticker. It shows the problem StickerRecall solves (I used it for the presentation).
- The setup screen marks finished setup steps with ✓, and has **Show why each sticker was suggested** (score + matched phrase under each suggestion), **Reset learning**, and **Run self-test** (checks that the phone gives the same vectors and suggestions as the web code).

## Notes

- **Sticker images**: the meme images in `public/stickers/` (and the extra memes for the Android demo grid) are included only for this non-commercial class research project. All rights belong to their original owners. You can swap in your own PNGs named after the sticker id (e.g., `youre-cooked.png`); any sticker without an image falls back to its emoji.
- **The Android model files are not in the repo** (the model alone is 90 MB). `npm run export-android` creates them.
- **Known limitation:** negative variants only cover each sticker's own label words. For example, "I cooked dinner for my family" no longer suggests "you're cooked", but it can still suggest "so done" through that sticker's variant "i'm cooked". The report discusses this.
