import { pipeline, type FeatureExtractionPipeline } from "@huggingface/transformers";

// Small embedding model that runs on the device (in the browser, or in Node for the eval).
// all-MiniLM-L6-v2 is ~23 MB and was trained partly on Reddit, so it's ok with casual text.
export const DEFAULT_MODEL = "Xenova/all-MiniLM-L6-v2";

export class Embedder {
  private extractor: Promise<FeatureExtractionPipeline> | null = null;
  private cache = new Map<string, Float32Array>();

  constructor(readonly model: string = DEFAULT_MODEL) {}

  load(): Promise<FeatureExtractionPipeline> {
    // cast needed, otherwise TypeScript complains the type is too complex
    const create = pipeline as unknown as (task: string, model: string) => Promise<FeatureExtractionPipeline>;
    this.extractor ??= create("feature-extraction", this.model);
    return this.extractor;
  }

  // one normalized vector per text (cached so we don't embed the same text twice)
  async embed(texts: string[]): Promise<Float32Array[]> {
    const missing = [...new Set(texts.filter((t) => !this.cache.has(t)))];
    if (missing.length) {
      const extractor = await this.load();
      const output = await extractor(missing, { pooling: "mean", normalize: true });
      const dim = output.dims[output.dims.length - 1];
      const data = output.data as Float32Array;
      missing.forEach((t, i) => this.cache.set(t, data.slice(i * dim, (i + 1) * dim)));
    }
    return texts.map((t) => this.cache.get(t)!);
  }
}
