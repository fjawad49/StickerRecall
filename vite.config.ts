import { defineConfig, type Plugin } from "vite";
import { loadEnv } from "./scripts/lib";

// POST /api/expand -> gets slang variants (and negative variants) for new labels from Claude.
// Runs on the dev server so the API key isn't exposed in the browser.
function expandApi(): Plugin {
  return {
    name: "stickerrecall-expand-api",
    configureServer(server) {
      loadEnv();
      server.middlewares.use("/api/expand", (req, res) => {
        if (req.method !== "POST") {
          res.statusCode = 405;
          return res.end();
        }
        let body = "";
        req.on("data", (chunk) => (body += chunk));
        req.on("end", async () => {
          res.setHeader("Content-Type", "application/json");
          try {
            const { labels, meaning } = JSON.parse(body) as { labels: string[]; meaning?: string };
            if (!Array.isArray(labels) || !labels.length) throw new Error("labels required");
            const { expandLabels, negativeVariants } = await import("./scripts/expand-core");
            const l = labels.slice(0, 10);
            const m = (meaning ?? "").slice(0, 300);
            // both Claude calls at once; negatives are optional, so a failure there doesn't block the variants
            const [expansions, negatives] = await Promise.all([expandLabels(l, m), negativeVariants(l, m).catch(() => [])]);
            res.end(JSON.stringify({ expansions, negatives }));
          } catch (err) {
            res.statusCode = 500;
            res.end(JSON.stringify({ error: (err as Error).message }));
          }
        });
      });
    },
  };
}

export default defineConfig({
  plugins: [expandApi()],
  // transformers.js ships its own ONNX runtime; don't let Vite pre-bundle it.
  optimizeDeps: { exclude: ["@huggingface/transformers"] },
  server: { port: 5173 },
});
