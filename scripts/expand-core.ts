// Asks Claude for slang/paraphrase variants of a sticker label.
// Used by expand-labels.ts and by the /api/expand endpoint in vite.config.ts.
import Anthropic from "@anthropic-ai/sdk";
import { betaZodOutputFormat } from "@anthropic-ai/sdk/helpers/beta/zod";
import { z } from "zod";

export const EXPANSION_MODEL = process.env.STICKERRECALL_MODEL ?? "claude-opus-5-5";

const ExpansionSchema = z.object({
  phrases: z.array(z.string()).describe("12-15 short phrases, each under 8 words"),
});

const SYSTEM = `You help a texting app understand a user's personal custom stickers.
Given a sticker's label (the user's own words for it) and optionally its meaning, list short phrases
a person might type in a casual text message at the moment they would want to send this sticker.

Include a mix of:
- plain-language paraphrases of the meaning
- casual or slang ways of saying the same thing (current internet/Gen-Z slang where it fits)
- short reactions that would naturally precede this sticker

Rules: each phrase under 8 words, lowercase, no emoji, no duplicates, do not repeat the label itself.`;

let client: Anthropic | null = null;

export async function expandLabels(labels: string[], meaning = ""): Promise<string[]> {
  client ??= new Anthropic();
  const prompt = `Sticker label(s): ${labels.map((l) => `"${l}"`).join(", ")}\n` + (meaning ? `Meaning: ${meaning}\n` : "");

  const response = await client.beta.messages.parse({
    model: EXPANSION_MODEL,
    max_tokens: 2000,
    betas: ["server-side-fallback-2026-07-01"],
    fallbacks: "default",
    output_config: { effort: "low", format: betaZodOutputFormat(ExpansionSchema) },
    system: SYSTEM,
    messages: [{ role: "user", content: prompt }],
  });

  if (response.stop_reason === "refusal") throw new Error(`refused: ${response.stop_details?.category ?? "unknown"}`);
  const own = new Set(labels.map((l) => l.toLowerCase()));
  const phrases = response.parsed_output?.phrases ?? [];
  return [...new Set(phrases.map((p) => p.trim().toLowerCase()))].filter((p) => p && !own.has(p));
}

// ---------------------------------------------------------------- negative variants
// Everyday messages that reuse the label's words in a different sense (e.g. "i cooked dinner" for
// "you're cooked"). The matcher hides a sticker when a message is closer to one of these than to the
// sticker's real phrases. Generated once per sticker, like the variants.
const NegativeSchema = z.object({
  phrases: z.array(z.string()).describe("0-8 short messages, each under 10 words"),
});

const NEGATIVE_SYSTEM = `You help a texting app avoid suggesting a user's custom sticker at the wrong time.
Given a sticker's label (the user's own words for it) and optionally its meaning, list short everyday
messages that reuse the label's key words (or close forms of them, e.g. "cook" for "cooked") in a
different, ordinary sense, where sending this sticker would NOT make sense.

Rules: up to 8 phrases, each under 10 words, lowercase, no emoji, no duplicates. Only include
messages where the shared word clearly has the other meaning. If the label's words have no common
other sense, return fewer phrases or an empty list.`;

export async function negativeVariants(labels: string[], meaning = ""): Promise<string[]> {
  client ??= new Anthropic();
  const prompt = `Sticker label(s): ${labels.map((l) => `"${l}"`).join(", ")}\n` + (meaning ? `Meaning: ${meaning}\n` : "");

  const response = await client.beta.messages.parse({
    model: EXPANSION_MODEL,
    max_tokens: 2000,
    betas: ["server-side-fallback-2026-07-01"],
    fallbacks: "default",
    output_config: { effort: "low", format: betaZodOutputFormat(NegativeSchema) },
    system: NEGATIVE_SYSTEM,
    messages: [{ role: "user", content: prompt }],
  });

  if (response.stop_reason === "refusal") throw new Error(`refused: ${response.stop_details?.category ?? "unknown"}`);
  const phrases = response.parsed_output?.phrases ?? [];
  return [...new Set(phrases.map((p) => p.trim().toLowerCase()))].filter(Boolean);
}
