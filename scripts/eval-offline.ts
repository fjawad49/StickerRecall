// Offline accuracy test: runs every message in eval/testset.json through each method
// and saves the results to eval/results/.
//   npm run eval              (LLM answers are cached, so reruns are free)
//   npm run eval -- --no-llm  (skip the Claude baseline)
import fs from "node:fs";
import path from "node:path";
import Anthropic from "@anthropic-ai/sdk";
import { betaZodOutputFormat } from "@anthropic-ai/sdk/helpers/beta/zod";
import { z } from "zod";
import { ExactLabelMatcher } from "../src/matching/exact";
import { Embedder } from "../src/matching/embedder";
import { SemanticMatcher } from "../src/matching/semantic";
import { normalize } from "../src/matching/text";
import type { Matcher, Sticker, Suggestion } from "../src/matching/types";
import { loadEnv, loadStickers, ROOT } from "./lib";

interface Query {
  text: string;
  target: string | null;
  type: "exact" | "paraphrase" | "slang" | "context" | "none";
}

const OUT = path.join(ROOT, "eval", "results");
const LLM_CACHE = path.join(OUT, "llm-cache.json");
// median latency of the real API calls, saved so cached reruns still report it
const LLM_LATENCY = path.join(OUT, "llm-latency.json");
const TYPES = ["exact", "paraphrase", "slang", "context"] as const;
const useLLM = !process.argv.includes("--no-llm");

loadEnv();
fs.mkdirSync(OUT, { recursive: true });
const stickers = loadStickers();
const queries: Query[] = JSON.parse(fs.readFileSync(path.join(ROOT, "eval", "testset.json"), "utf8"));

// ---------------------------------------------------------------- LLM baseline (labels only)
class LLMMatcher implements Matcher {
  readonly name = "llm (claude, labels only)";
  private client = new Anthropic();
  private model = process.env.STICKERRECALL_MODEL ?? "claude-opus-5-5";
  private cache: Record<string, string[]> = fs.existsSync(LLM_CACHE) ? JSON.parse(fs.readFileSync(LLM_CACHE, "utf8")) : {};
  private schema = z.object({ ranked: z.array(z.enum(stickers.map((s) => s.id) as [string, ...string[]])) });
  readonly latenciesMs: number[] = [];

  async rank(text: string, k = 3): Promise<Suggestion[]> {
    if (!this.cache[text]) {
      const list = stickers.map((s) => `- ${s.id}: ${s.labels.map((l) => `"${l}"`).join(", ")}`).join("\n");
      const t0 = performance.now();
      const res = await this.client.beta.messages.parse({
        model: this.model,
        max_tokens: 1000,
        betas: ["server-side-fallback-2026-07-01"],
        fallbacks: "default",
        output_config: { effort: "low", format: betaZodOutputFormat(this.schema) },
        system:
          "A texting app suggests the user's custom stickers while they type. Each sticker has the user's own label(s). " +
          "Given the message being typed, return up to 3 sticker ids that fit what the user is expressing, best first. " +
          "Return an empty list if no sticker fits.",
        messages: [{ role: "user", content: `Stickers:\n${list}\n\nMessage being typed: "${text}"` }],
      });
      this.latenciesMs.push(performance.now() - t0);
      if (res.stop_reason === "refusal") throw new Error(`refused: ${text}`);
      this.cache[text] = res.parsed_output?.ranked ?? [];
      fs.writeFileSync(LLM_CACHE, JSON.stringify(this.cache, null, 1));
    }
    return this.cache[text].slice(0, k).flatMap((id, i) => {
      const sticker = stickers.find((s) => s.id === id);
      return sticker ? [{ sticker, score: 1 - i * 0.1, matchedPhrase: "" }] : [];
    });
  }
}

// ---------------------------------------------------------------- methods
const embedder = new Embedder();
const sem = (useExpansions: boolean, useLexicon: boolean, useMeaning?: boolean, useNegatives?: boolean) =>
  new SemanticMatcher(stickers, embedder, { useExpansions, useLexicon, useMeaning, useNegatives, threshold: 0 });
const methods: Matcher[] = [
  new ExactLabelMatcher(stickers),
  sem(false, false),
  sem(false, true),
  sem(false, false, true), // labels + user-typed meaning, no Claude (the "no API key" fallback)
  sem(false, true, true),
  sem(true, false),
  sem(true, true),
  sem(true, true, undefined, true), // + Claude's negative variants
];
if (useLLM) methods.push(new LLMMatcher());

// A query is "contaminated" if it appears verbatim among the generated expansions.
const expansionSet = new Set(stickers.flatMap((s: Sticker) => s.expansions.map(normalize)));
const contaminated = (q: Query) => expansionSet.has(normalize(q.text));

// ---------------------------------------------------------------- run
interface Row { method: string; query: Query; ranked: string[]; scores: number[]; ms: number }
const rows: Row[] = [];
await embedder.load();
for (const m of methods) {
  if (m instanceof SemanticMatcher) await m.index();
  process.stdout.write(`${m.name.padEnd(28)} `);
  for (const q of queries) {
    const t0 = performance.now();
    let res: Suggestion[];
    try {
      res = await m.rank(q.text, 3);
    } catch (err) {
      if (err instanceof Anthropic.AuthenticationError) throw new Error("Invalid ANTHROPIC_API_KEY");
      console.error(`\n  ${m.name} failed on "${q.text}": ${(err as Error).message}`);
      res = [];
    }
    rows.push({ method: m.name, query: q, ranked: res.map((r) => r.sticker.id), scores: res.map((r) => r.score), ms: performance.now() - t0 });
    process.stdout.write(".");
  }
  process.stdout.write("\n");
}

// ---------------------------------------------------------------- metrics
const pct = (x: number) => `${(100 * x).toFixed(1)}%`;
const mean = (xs: number[]) => (xs.length ? xs.reduce((a, b) => a + b, 0) / xs.length : 0);
const median = (xs: number[]) => {
  const s = [...xs].sort((a, b) => a - b);
  return s.length ? s[Math.floor(s.length / 2)] : 0;
};

function score(rs: Row[]) {
  const pos = rs.filter((r) => r.query.target);
  const rank = (r: Row) => r.ranked.indexOf(r.query.target!); // -1 if absent from top 3
  return {
    n: pos.length,
    top1: mean(pos.map((r) => +(rank(r) === 0))),
    top3: mean(pos.map((r) => +(rank(r) >= 0))),
    mrr: mean(pos.map((r) => (rank(r) >= 0 ? 1 / (rank(r) + 1) : 0))),
  };
}

const APP_THRESHOLD = 0.47; // the threshold the web app and Android keyboard use

// try thresholds from 0.2 to 0.8 and keep the one with the best F1
function bestThreshold(rs: Row[]) {
  let best = { t: 0, f1: 0, precision: 0, recall: 0, falseRate: 0 };
  for (let t = 0.2; t <= 0.8; t += 0.01) {
    let tp = 0, shown = 0, falseShown = 0;
    const positives = rs.filter((r) => r.query.target).length;
    const negatives = rs.filter((r) => !r.query.target).length;
    for (const r of rs) {
      const top = r.scores[0] ?? -1;
      if (top < t) continue;
      shown++;
      if (r.query.target && r.ranked[0] === r.query.target) tp++;
      if (!r.query.target) falseShown++;
    }
    const precision = shown ? tp / shown : 0;
    const recall = tp / positives;
    const f1 = precision + recall ? (2 * precision * recall) / (precision + recall) : 0;
    if (f1 > best.f1) best = { t, f1, precision, recall, falseRate: falseShown / negatives };
  }
  return best;
}

// cached answers take ~0 ms, so use the latency from the last run that really called the API
function llmLatency(m: LLMMatcher): number {
  if (m.latenciesMs.length) {
    const ms = median(m.latenciesMs);
    fs.writeFileSync(LLM_LATENCY, JSON.stringify({ medianMs: Math.round(ms), calls: m.latenciesMs.length }, null, 1));
    return ms;
  }
  return fs.existsSync(LLM_LATENCY) ? JSON.parse(fs.readFileSync(LLM_LATENCY, "utf8")).medianMs : NaN;
}

const results = methods.map((m) => {
  const rs = rows.filter((r) => r.method === m.name);
  const negatives = rs.filter((r) => !r.query.target);
  return {
    method: m.name,
    overall: score(rs),
    clean: score(rs.filter((r) => !contaminated(r.query))),
    byType: Object.fromEntries(TYPES.map((t) => [t, score(rs.filter((r) => r.query.type === t))])),
    falseSuggestionRate: mean(negatives.map((r) => +(r.ranked.length > 0))),
    threshold: m instanceof SemanticMatcher ? bestThreshold(rs) : null,
    // at the app's fixed threshold (what users see): false suggestions on neutral msgs, and correct sticker shown first
    atAppThreshold: m instanceof SemanticMatcher
      ? {
          falseRate: mean(negatives.map((r) => +((r.scores[0] ?? -1) >= APP_THRESHOLD))),
          shownCorrectFirst: mean(rs.filter((r) => r.query.target).map((r) => +((r.scores[0] ?? -1) >= APP_THRESHOLD && r.ranked[0] === r.query.target))),
        }
      : null,
    medianLatencyMs: m instanceof LLMMatcher ? llmLatency(m) : median(rs.map((r) => r.ms)),
  };
});

// ---------------------------------------------------------------- report
const nContam = queries.filter(contaminated).length;

let md = `# Offline retrieval evaluation\n\n`;
md += `Test set: ${queries.filter((q) => q.target).length} sticker messages (${TYPES.map((t) => `${queries.filter((q) => q.type === t).length} ${t}`).join(", ")}) `;
md += `+ ${queries.filter((q) => !q.target).length} neutral messages. Stickers: ${stickers.length}.\n\n`;
md += `## Overall (top-k accuracy over the ${results[0].overall.n} sticker messages)\n\n`;
md += `| Method | Top-1 | Top-3 | MRR | Top-1 (clean*) | Median latency |\n|---|---|---|---|---|---|\n`;
for (const r of results) md += `| ${r.method} | ${pct(r.overall.top1)} | ${pct(r.overall.top3)} | ${r.overall.mrr.toFixed(3)} | ${pct(r.clean.top1)} | ${r.medianLatencyMs.toFixed(r.medianLatencyMs < 10 ? 1 : 0)} ms |\n`;
md += `\n\\* Clean = excluding ${nContam} test message(s) that appear verbatim among the Claude-generated expansions.\n`;
md += `On-device latency excludes the one-time model load; LLM latency is per API call. Note: message embeddings are cached after the first semantic method, so only the \`semantic\` row includes the time to embed the message, and the later rows only measure comparing it with the sticker phrases. For the full time per message (about 4-5 ms), use \`npm run bench\`.\n\n`;
md += `## Top-1 accuracy by query type\n\n| Method | ${TYPES.join(" | ")} |\n|---|${TYPES.map(() => "---").join("|")}|\n`;
for (const r of results) md += `| ${r.method} | ${TYPES.map((t) => pct(r.byType[t].top1)).join(" | ")} |\n`;
md += `\n## Top-3 accuracy by query type\n\n| Method | ${TYPES.join(" | ")} |\n|---|${TYPES.map(() => "---").join("|")}|\n`;
for (const r of results) md += `| ${r.method} | ${TYPES.map((t) => pct(r.byType[t].top3)).join(" | ")} |\n`;
md += `\n## Suggestion threshold (semantic methods)\n\nThe app only shows suggestions whose similarity clears a threshold. `;
md += `Best threshold by F1 (correct sticker shown first vs. anything shown), with the false-suggestion rate on the neutral messages:\n\n`;
md += `| Method | Threshold | Precision | Recall | F1 | False suggestions on neutral msgs |\n|---|---|---|---|---|---|\n`;
for (const r of results) if (r.threshold) md += `| ${r.method} | ${r.threshold.t.toFixed(2)} | ${pct(r.threshold.precision)} | ${pct(r.threshold.recall)} | ${r.threshold.f1.toFixed(3)} | ${pct(r.threshold.falseRate)} |\n`;
md += `\n## At the app's threshold (${APP_THRESHOLD})\n\n| Method | False suggestions on neutral msgs | Correct sticker shown first (sticker msgs) |\n|---|---|---|\n`;
for (const r of results) if (r.atAppThreshold) md += `| ${r.method} | ${pct(r.atAppThreshold.falseRate)} | ${pct(r.atAppThreshold.shownCorrectFirst)} |\n`;
md += `\nExact-label and LLM false-suggestion rates on neutral messages: `;
md += results.filter((r) => !r.threshold).map((r) => `${r.method} ${pct(r.falseSuggestionRate)}`).join(", ") + ".\n";


fs.writeFileSync(path.join(OUT, "results.md"), md);
fs.writeFileSync(path.join(OUT, "results.json"), JSON.stringify(results, null, 2));
const csvEsc = (s: string) => `"${s.replace(/"/g, '""')}"`;
fs.writeFileSync(
  path.join(OUT, "per-query.csv"),
  "method,type,text,target,top1,top2,top3,correct_top1,contaminated\n" +
    rows.map((r) => [csvEsc(r.method), r.query.type, csvEsc(r.query.text), r.query.target ?? "", ...[0, 1, 2].map((i) => r.ranked[i] ?? ""), +(r.ranked[0] === r.query.target), +contaminated(r.query)].join(",")).join("\n") + "\n",
);
console.log("\n" + md);
