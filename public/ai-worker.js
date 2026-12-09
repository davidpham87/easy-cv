/**
 * Easy CV Browser AI Web Worker (ES Module).
 *
 * Hosts two in-browser AI runtimes off the main thread:
 * 1. Gemma 4 LLM via @huggingface/transformers@4.3.2 (WebGPU q4f16/q4 with WASM q4 fallback)
 * 2. Relevance Decision Model:
 *    - Primary: MediaPipe DecisionMaker + EmbeddingGemma 2 (.litertlm, GPU delegate)
 *    - Fallback: EmbeddingGemma 2 ONNX via @huggingface/transformers@4.3.2 (Matryoshka 256d cosine)
 */

const TRANSFORMERS_CDN =
  "https://cdn.jsdelivr.net/npm/@huggingface/transformers@4.3.2/dist/transformers.min.js";
const MEDIAPIPE_DECISION_CDN =
  "https://cdn.jsdelivr.net/npm/@mediapipe/tasks-decision@1.3.0";
const MEDIAPIPE_WASM_ROOT =
  "https://cdn.jsdelivr.net/npm/@mediapipe/tasks-decision@1.3.0/wasm";
const MEDIAPIPE_MODEL_URL =
  "https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm/resolve/main/embeddinggemma-2-text-270m.litertlm";
const ONNX_EMBEDDING_MODEL_ID = "onnx-community/embeddinggemma-2-ONNX";
const ONNX_EMBEDDING_WASM_MODEL_ID = "sjenit/embeddinggemma-2-ONNX-wasm";
const ONNX_EMBEDDING_FALLBACK_MODEL_ID = "Xenova/all-MiniLM-L6-v2";
const DEFAULT_LLM_MODEL_ID = "onnx-community/gemma-4-E2B-it-ONNX";
const MOBILE_SAFE_LLM_MODEL_ID = "HuggingFaceTB/SmolLM2-360M-Instruct";
const DECISION_QUESTION =
  "Is this candidate background fact relevant to the job offer?";
const MATRYOSHKA_DIM = 256;

let transformersMod = null;
let llmState = null; // { processor, model, modelId, device, dtype }
let decisionState = null; // { engine: "mediapipe"|"onnx", modelId, decisionMaker?, extractor? }

let abortRequested = false;
let activeReqId = null;
let activeStoppingCriteria = null;

function formatError(err) {
  if (!err) return "Unknown error";
  if (typeof err === "string") return err;
  return err.message || String(err);
}

function isMobileIOS() {
  const ua = self.navigator?.userAgent || "";
  const platform = self.navigator?.platform || "";
  const maxTouchPoints = self.navigator?.maxTouchPoints || 0;
  return (
    /iPhone|iPad|iPod/i.test(ua) ||
    (platform === "MacIntel" && maxTouchPoints > 1)
  );
}

function isMobileDevice() {
  const ua = self.navigator?.userAgent || "";
  return (
    isMobileIOS() ||
    /Android|webOS|BlackBerry|IEMobile|Opera Mini|Mobile/i.test(ua)
  );
}

function isGemma4Model(modelId) {
  return /gemma-4/i.test(String(modelId || ""));
}

function isLargeGemma4Model(modelId) {
  return /gemma-4.*(E2B|E4B|2B|4B)/i.test(String(modelId || ""));
}

function wasmSessionOptions(device) {
  if (device === "wasm" || isMobileDevice()) {
    return {
      enableCpuMemArena: false,
      enableMemPattern: false,
    };
  }
  return undefined;
}

async function hasWebGPU() {
  if (typeof navigator === "undefined" || !navigator.gpu) {
    return { available: false, supportsF16: false };
  }
  try {
    const adapter = await navigator.gpu.requestAdapter();
    return {
      available: Boolean(adapter),
      supportsF16: Boolean(adapter?.features?.has("shader-f16")),
    };
  } catch {
    return { available: false, supportsF16: false };
  }
}

async function getTransformers() {
  if (!transformersMod) {
    try {
      transformersMod = await import(TRANSFORMERS_CDN);
    } catch (err) {
      throw new Error(
        `Failed to load Transformers.js runtime: ${formatError(err)}`,
        { cause: err }
      );
    }
    const env = transformersMod.env;
    if (env) {
      env.allowRemoteModels = true;
      env.allowLocalModels = false;
      env.useBrowserCache = Boolean(typeof self !== "undefined" && self.caches);
      if (env.backends?.onnx?.wasm) {
        const cores = self.navigator?.hardwareConcurrency || 2;
        env.backends.onnx.wasm.numThreads = isMobileDevice()
          ? 1
          : Math.min(2, Math.max(1, cores));
      }
    }
  }
  return transformersMod;
}

function isWeightFile(file) {
  const name = String(file || "").toLowerCase();
  return (
    name.endsWith(".onnx") ||
    name.includes(".onnx_data") ||
    name.endsWith(".litertlm") ||
    name.endsWith(".safetensors")
  );
}

function makeProgressPoster(type) {
  return (info) => {
    const rawStatus = info?.status ?? "loading";
    const file = info?.file ?? "";
    const progress = typeof info?.progress === "number" ? info.progress : null;
    const loaded = typeof info?.loaded === "number" ? info.loaded : null;
    const total = typeof info?.total === "number" ? info.total : null;

    if (rawStatus === "done" && isWeightFile(file)) {
      self.postMessage({
        type,
        phase: "initializing",
        status: "initializing",
        file: "Cached in browser. Initializing runtime...",
        progress: 100,
        loaded,
        total,
      });
      return;
    }

    const phase =
      rawStatus === "initializing"
        ? "initializing"
        : rawStatus === "fallback"
          ? "fallback"
          : rawStatus === "ready" || rawStatus === "done"
            ? "ready"
            : "downloading";

    self.postMessage({
      type,
      phase,
      status: rawStatus === "progress" ? "downloading" : rawStatus,
      file,
      progress,
      loaded,
      total,
    });
  };
}

function resolveLlmModelClass(transformers) {
  const { Gemma4ForConditionalGeneration, AutoModelForCausalLM } = transformers;
  return Gemma4ForConditionalGeneration || AutoModelForCausalLM;
}

async function loadGemma4Model(
  transformers,
  modelId,
  webgpuAvailable,
  supportsF16,
  progressCallback
) {
  const { AutoProcessor } = transformers;
  const ModelClass = resolveLlmModelClass(transformers);
  if (!AutoProcessor || !ModelClass) {
    throw new Error(
      "Transformers.js v4 did not export AutoProcessor / Gemma4ForConditionalGeneration."
    );
  }

  const preferredDevice = webgpuAvailable ? "webgpu" : "wasm";
  const preferredDtype = webgpuAvailable ? (supportsF16 ? "q4f16" : "q4") : "q4";

  const processor = await AutoProcessor.from_pretrained(modelId, {
    progress_callback: progressCallback,
  });

  let device = preferredDevice;
  let dtype = preferredDtype;
  let model = null;

  try {
    const opts = {
      dtype: preferredDtype,
      device: preferredDevice,
      progress_callback: progressCallback,
    };
    const sessionOpts = wasmSessionOptions(preferredDevice);
    if (sessionOpts) opts.session_options = sessionOpts;
    model = await ModelClass.from_pretrained(modelId, opts);
  } catch (primaryErr) {
    if (preferredDevice === "webgpu") {
      device = "wasm";
      dtype = "q4";
      progressCallback({
        status: "fallback",
        file: `${modelId} (falling back to wasm/q4)`,
        progress: 0,
      });
      try {
        model = await ModelClass.from_pretrained(modelId, {
          dtype: "q4",
          device: "wasm",
          session_options: wasmSessionOptions("wasm"),
          progress_callback: progressCallback,
        });
      } catch (fallbackErr) {
        throw new Error(
          `Failed to load LLM on both webgpu and wasm: ${formatError(fallbackErr)}`,
          { cause: fallbackErr }
        );
      }
    } else {
      throw new Error(
        `Failed to load LLM on ${preferredDevice}: ${formatError(primaryErr)}`,
        { cause: primaryErr }
      );
    }
  }

  return { processor, model, device, dtype };
}

async function loadStandardCausalLm(
  transformers,
  modelId,
  webgpuAvailable,
  supportsF16,
  progressCallback
) {
  const { AutoTokenizer, AutoModelForCausalLM } = transformers;
  if (!AutoTokenizer || !AutoModelForCausalLM) {
    throw new Error(
      "Transformers.js v4 did not export AutoTokenizer / AutoModelForCausalLM."
    );
  }

  const tokenizer = await AutoTokenizer.from_pretrained(modelId, {
    progress_callback: progressCallback,
  });

  const candidates = webgpuAvailable
    ? [
        ...(supportsF16 ? [{ device: "webgpu", dtype: "q4f16" }] : []),
        { device: "webgpu", dtype: "q4" },
        { device: "wasm", dtype: "q8" },
        { device: "wasm", dtype: "q4" },
      ]
    : [
        { device: "wasm", dtype: "q8" },
        { device: "wasm", dtype: "q4" },
      ];

  let lastErr = null;
  for (let i = 0; i < candidates.length; i++) {
    const { device, dtype } = candidates[i];
    if (i > 0) {
      progressCallback({
        status: "fallback",
        file: `${modelId} (retrying ${device}/${dtype})`,
        progress: 0,
      });
    }
    try {
      const opts = {
        dtype,
        device,
        progress_callback: progressCallback,
      };
      const sessionOpts = wasmSessionOptions(device);
      if (sessionOpts) opts.session_options = sessionOpts;
      const model = await AutoModelForCausalLM.from_pretrained(modelId, opts);
      return { processor: tokenizer, model, device, dtype };
    } catch (err) {
      lastErr = err;
    }
  }

  throw new Error(`Failed to load ${modelId}: ${formatError(lastErr)}`, {
    cause: lastErr,
  });
}

async function loadLlm(msg) {
  const modelId = msg.modelId || DEFAULT_LLM_MODEL_ID;
  const progressCallback = makeProgressPoster("llm-progress");

  try {
    if (isMobileIOS() && isLargeGemma4Model(modelId) && !msg.forceMobile) {
      throw new Error(
        `Blocked ${modelId} on iOS Safari to prevent a tab crash: iOS limits browser tabs to ~1.5-2 GB RAM, while 2B/4B Gemma 4 models require 3-5 GB. Select a mobile-safe model (${MOBILE_SAFE_LLM_MODEL_ID} or HuggingFaceTB/SmolLM2-135M-Instruct) instead.`
      );
    }

    progressCallback({ status: "initiate", file: modelId, progress: 0 });
    const transformers = await getTransformers();
    const { available: webgpuAvailable, supportsF16 } = await hasWebGPU();

    const loaded = isGemma4Model(modelId)
      ? await loadGemma4Model(
          transformers,
          modelId,
          webgpuAvailable,
          supportsF16,
          progressCallback
        )
      : await loadStandardCausalLm(
          transformers,
          modelId,
          webgpuAvailable,
          supportsF16,
          progressCallback
        );

    llmState = {
      processor: loaded.processor,
      model: loaded.model,
      modelId,
      device: loaded.device,
      dtype: loaded.dtype,
    };
    self.postMessage({
      type: "llm-ready",
      modelId,
      device: loaded.device,
    });
  } catch (err) {
    self.postMessage({
      type: "llm-error",
      modelId,
      error: formatError(err),
    });
  }
}

async function runModelGeneration(
  { processor, model },
  transformers,
  reqId,
  messages,
  maxNewTokens
) {
  const { TextStreamer, InterruptableStoppingCriteria } = transformers;
  const tokenizer = processor.tokenizer || processor;

  const prompt =
    typeof processor.apply_chat_template === "function"
      ? processor.apply_chat_template(messages, {
          tokenize: false,
          add_generation_prompt: true,
        })
      : tokenizer.apply_chat_template(messages, {
          tokenize: false,
          add_generation_prompt: true,
        });

  const inputs =
    typeof processor === "function"
      ? await processor(prompt)
      : tokenizer(prompt, { return_tensors: "pt" });

  let generatedText = "";

  const streamer = TextStreamer
    ? new TextStreamer(tokenizer, {
        skip_prompt: true,
        skip_special_tokens: true,
        callback_function: (tokenText) => {
          if (!tokenText || abortRequested) return;
          generatedText += tokenText;
          self.postMessage({
            type: "token",
            reqId,
            text: tokenText,
          });
        },
      })
    : undefined;

  activeStoppingCriteria = InterruptableStoppingCriteria
    ? new InterruptableStoppingCriteria()
    : null;

  const generateOpts = {
    ...inputs,
    max_new_tokens: maxNewTokens,
    do_sample: false,
  };
  if (streamer) {
    generateOpts.streamer = streamer;
  }
  if (activeStoppingCriteria) {
    generateOpts.stopping_criteria = [activeStoppingCriteria];
  }

  const outputs = await model.generate(generateOpts);

  if (
    !generatedText &&
    outputs &&
    typeof tokenizer.batch_decode === "function"
  ) {
    const inputLen = inputs?.input_ids?.dims?.[1] ?? 0;
    const sliced =
      inputLen > 0 && typeof outputs.slice === "function"
        ? outputs.slice(null, [inputLen, null])
        : outputs;
    const decoded = tokenizer.batch_decode(sliced, {
      skip_special_tokens: true,
    });
    generatedText = Array.isArray(decoded)
      ? decoded[0] || ""
      : String(decoded || "");
  }

  return generatedText;
}

async function generateText(msg) {
  const reqId = msg.reqId || `gen-${Date.now()}`;
  const messages = Array.isArray(msg.messages) ? msg.messages : [];
  const maxNewTokens =
    typeof msg.maxNewTokens === "number" && msg.maxNewTokens > 0
      ? msg.maxNewTokens
      : 1024;

  if (!llmState || !llmState.model || !llmState.processor) {
    self.postMessage({
      type: "generation-error",
      reqId,
      error: "LLM model is not loaded yet.",
    });
    return;
  }

  abortRequested = false;
  activeReqId = reqId;
  activeStoppingCriteria = null;

  try {
    const transformers = await getTransformers();
    let generatedText;

    try {
      generatedText = await runModelGeneration(
        llmState,
        transformers,
        reqId,
        messages,
        maxNewTokens
      );
    } catch (inferenceErr) {
      if (abortRequested || llmState.device !== "webgpu") {
        throw new Error(
          `LLM generation failed: ${formatError(inferenceErr)}`,
          { cause: inferenceErr }
        );
      }

      // Runtime fallback from WebGPU to WASM q4 if WebGPU inference throws.
      const progressCallback = makeProgressPoster("llm-progress");
      progressCallback({
        status: "fallback",
        file: `${llmState.modelId} (WebGPU inference failed; falling back to wasm/q4)`,
        progress: 0,
      });

      const ModelClass = resolveLlmModelClass(transformers);
      if (!ModelClass) {
        throw new Error(
          "Transformers.js v4 did not export a model class for WASM fallback.",
          { cause: inferenceErr }
        );
      }

      try {
        const wasmModel = await ModelClass.from_pretrained(llmState.modelId, {
          dtype: "q4",
          device: "wasm",
          progress_callback: progressCallback,
        });
        llmState = {
          ...llmState,
          model: wasmModel,
          device: "wasm",
          dtype: "q4",
        };
        self.postMessage({
          type: "llm-ready",
          modelId: llmState.modelId,
          device: "wasm",
        });
        generatedText = await runModelGeneration(
          llmState,
          transformers,
          reqId,
          messages,
          maxNewTokens
        );
      } catch (fallbackErr) {
        throw new Error(
          `WebGPU inference failed and wasm/q4 fallback failed: ${formatError(fallbackErr)}`,
          { cause: fallbackErr }
        );
      }
    }

    self.postMessage({
      type: "generation-done",
      reqId,
      text: generatedText,
      aborted: abortRequested,
    });
  } catch (err) {
    if (abortRequested) {
      self.postMessage({
        type: "generation-done",
        reqId,
        text: "",
        aborted: true,
      });
    } else {
      self.postMessage({
        type: "generation-error",
        reqId,
        error: formatError(err),
      });
    }
  } finally {
    if (activeReqId === reqId) {
      activeReqId = null;
      activeStoppingCriteria = null;
    }
  }
}

function handleAbort(msg) {
  abortRequested = true;
  if (activeStoppingCriteria && typeof activeStoppingCriteria.interrupt === "function") {
    activeStoppingCriteria.interrupt();
  }
  self.postMessage({
    type: "aborted",
    reqId: msg?.reqId || activeReqId,
  });
}

async function loadMediaPipeDecisionMaker(modelUrl, progressCallback) {
  progressCallback({
    status: "initiate",
    file: modelUrl,
    progress: 0,
  });

  const mp = await import(MEDIAPIPE_DECISION_CDN);
  const FilesetResolver = mp.FilesetResolver || mp.default?.FilesetResolver;
  const DecisionMaker = mp.DecisionMaker || mp.default?.DecisionMaker;

  if (!FilesetResolver || !DecisionMaker) {
    throw new Error(
      "MediaPipe tasks-decision did not export FilesetResolver / DecisionMaker."
    );
  }

  const fileset = await FilesetResolver.forDecisionTasks(MEDIAPIPE_WASM_ROOT);
  const decisionMaker = await DecisionMaker.createFromOptions(fileset, {
    baseOptions: {
      modelAssetPath: modelUrl,
      delegate: "GPU",
    },
  });

  progressCallback({
    status: "done",
    file: modelUrl,
    progress: 100,
  });

  return decisionMaker;
}

async function loadOnnxEmbeddingGemma(modelId, progressCallback) {
  const transformers = await getTransformers();
  const { pipeline } = transformers;
  if (typeof pipeline !== "function") {
    throw new Error("Transformers.js v4 did not export pipeline().");
  }

  const { available: webgpuAvailable } = await hasWebGPU();
  const candidates = [];

  if (modelId === ONNX_EMBEDDING_FALLBACK_MODEL_ID) {
    candidates.push({
      modelId: ONNX_EMBEDDING_FALLBACK_MODEL_ID,
      device: "wasm",
      dtype: "q8",
    });
  } else if (modelId === ONNX_EMBEDDING_WASM_MODEL_ID) {
    candidates.push(
      { modelId: ONNX_EMBEDDING_WASM_MODEL_ID, device: "wasm", dtype: "q4" },
      { modelId: ONNX_EMBEDDING_FALLBACK_MODEL_ID, device: "wasm", dtype: "q8" }
    );
  } else {
    if (webgpuAvailable) {
      candidates.push({
        modelId: modelId || ONNX_EMBEDDING_MODEL_ID,
        device: "webgpu",
        dtype: "q4",
      });
    }
    candidates.push(
      { modelId: ONNX_EMBEDDING_WASM_MODEL_ID, device: "wasm", dtype: "q4" },
      { modelId: ONNX_EMBEDDING_FALLBACK_MODEL_ID, device: "wasm", dtype: "q8" }
    );
  }

  let lastErr = null;
  for (let i = 0; i < candidates.length; i++) {
    const candidate = candidates[i];
    if (i > 0) {
      progressCallback({
        status: "fallback",
        file: `Falling back to ${candidate.modelId} (${candidate.device}/${candidate.dtype})`,
        progress: 0,
      });
    }
    try {
      const opts = {
        device: candidate.device,
        dtype: candidate.dtype,
        progress_callback: progressCallback,
      };
      const sessionOpts = wasmSessionOptions(candidate.device);
      if (sessionOpts) opts.session_options = sessionOpts;
      const extractor = await pipeline("feature-extraction", candidate.modelId, opts);
      return {
        extractor,
        modelId: candidate.modelId,
        device: candidate.device,
      };
    } catch (err) {
      lastErr = err;
    }
  }

  throw lastErr || new Error("Failed to load any ONNX embedding model.");
}

async function loadDecisionModel(msg) {
  const requestedBackend = msg?.backend || "mediapipe";
  const progressCallback = makeProgressPoster("decision-progress");
  const ios = isMobileIOS();

  try {
    if (requestedBackend !== "onnx" && !ios) {
      const mpModelUrl = msg?.modelId || MEDIAPIPE_MODEL_URL;
      const { available: webgpuAvailable } = await hasWebGPU();
      if (webgpuAvailable) {
        try {
          const decisionMaker = await loadMediaPipeDecisionMaker(
            mpModelUrl,
            progressCallback
          );
          decisionState = {
            engine: "mediapipe",
            modelId: mpModelUrl,
            decisionMaker,
          };
          self.postMessage({
            type: "decision-ready",
            engine: "mediapipe",
            modelId: mpModelUrl,
          });
          return;
        } catch (mpErr) {
          progressCallback({
            status: "fallback",
            file: `MediaPipe failed (${formatError(mpErr)}); falling back to ONNX EmbeddingGemma 2`,
            progress: 0,
          });
        }
      } else {
        progressCallback({
          status: "fallback",
          file: "WebGPU unavailable; falling back to WASM-safe ONNX embeddings",
          progress: 0,
        });
      }
    } else if (ios && requestedBackend !== "onnx") {
      progressCallback({
        status: "fallback",
        file: "Skipping MediaPipe on iOS/WebKit; loading WASM-safe ONNX embeddings",
        progress: 0,
      });
    }

    const onnxModelId =
      requestedBackend === "onnx" && msg?.modelId
        ? msg.modelId
        : ONNX_EMBEDDING_MODEL_ID;
    const loaded = await loadOnnxEmbeddingGemma(onnxModelId, progressCallback);
    decisionState = {
      engine: "onnx",
      modelId: loaded.modelId,
      device: loaded.device,
      extractor: loaded.extractor,
    };
    self.postMessage({
      type: "decision-ready",
      engine: "onnx",
      modelId: loaded.modelId,
      device: loaded.device,
    });
  } catch (err) {
    self.postMessage({
      type: "decision-error",
      error: formatError(err),
    });
  }
}

function clamp01(val) {
  if (typeof val !== "number" || Number.isNaN(val)) return 0;
  return Math.max(0, Math.min(1, val));
}

function extractEmbeddingVector(tensor) {
  if (!tensor) return new Float32Array(0);
  if (tensor.data && tensor.dims) {
    // Handle [1, seq, dim] or [1, dim] or [dim] by mean-pooling over tokens if 3D.
    const dims = tensor.dims;
    const data = tensor.data;
    if (dims.length === 3) {
      const seqLen = dims[1];
      const hidden = dims[2];
      const pooled = new Float32Array(hidden);
      for (let t = 0; t < seqLen; t++) {
        const offset = t * hidden;
        for (let d = 0; d < hidden; d++) {
          pooled[d] += data[offset + d];
        }
      }
      if (seqLen > 0) {
        for (let d = 0; d < hidden; d++) {
          pooled[d] /= seqLen;
        }
      }
      return pooled;
    }
    return Float32Array.from(data);
  }
  if (Array.isArray(tensor)) {
    const flat = tensor.flat(Infinity);
    return Float32Array.from(flat);
  }
  return new Float32Array(0);
}

function matryoshkaNormalize(vec, dim = MATRYOSHKA_DIM) {
  const n = Math.min(dim, vec.length);
  const out = new Float32Array(n);
  let normSq = 0;
  for (let i = 0; i < n; i++) {
    const v = vec[i];
    out[i] = v;
    normSq += v * v;
  }
  const norm = Math.sqrt(normSq);
  if (norm > 0) {
    for (let i = 0; i < n; i++) {
      out[i] /= norm;
    }
  }
  return out;
}

function dotProduct(a, b) {
  const n = Math.min(a.length, b.length);
  let sum = 0;
  for (let i = 0; i < n; i++) {
    sum += a[i] * b[i];
  }
  return sum;
}

function parseMediaPipeDecisionResult(res) {
  if (typeof res === "number") {
    const p = clamp01(res);
    return { score: p, confidence: clamp01(Math.abs(p - 0.5) * 2) };
  }
  if (!res || typeof res !== "object") {
    return { score: 0, confidence: 0 };
  }
  const rawProb =
    res.probability ??
    res.score ??
    res.decisions?.[0]?.probability ??
    res.decisions?.[0]?.score ??
    res.classifications?.[0]?.categories?.[0]?.score ??
    0;
  const score = clamp01(Number(rawProb));
  const rawConf =
    res.confidence ??
    res.decisions?.[0]?.confidence ??
    Math.abs(score - 0.5) * 2;
  return {
    score,
    confidence: clamp01(Number(rawConf)),
  };
}

async function evaluateWithMediaPipe(decisionMaker, jobOffer, items) {
  const scores = [];
  for (const item of items) {
    const context = `Job Offer:\n${jobOffer}\n\nCandidate Fact:\n${item.text || ""}`;
    let res;
    if (typeof decisionMaker.decide === "function") {
      res = await decisionMaker.decide({
        context,
        question: DECISION_QUESTION,
        type: "boolean",
      });
    } else if (typeof decisionMaker.makeDecision === "function") {
      res = await decisionMaker.makeDecision(context, DECISION_QUESTION);
    } else if (typeof decisionMaker.evaluate === "function") {
      res = await decisionMaker.evaluate(context, DECISION_QUESTION);
    } else {
      throw new Error("Unsupported MediaPipe DecisionMaker evaluation method.");
    }
    const { score, confidence } = parseMediaPipeDecisionResult(res);
    scores.push({
      uuid: item.uuid,
      score,
      confidence,
    });
  }
  return scores;
}

async function evaluateWithOnnx(extractor, jobOffer, items) {
  const queryText = `task: search result | query: ${jobOffer}`;
  const queryRaw = await extractor(queryText, {
    pooling: "mean",
    normalize: false,
  });
  const queryVec = matryoshkaNormalize(extractEmbeddingVector(queryRaw));

  const scores = [];
  for (const item of items) {
    const docText = `title: fact | text: ${item.text || ""}`;
    const docRaw = await extractor(docText, {
      pooling: "mean",
      normalize: false,
    });
    const docVec = matryoshkaNormalize(extractEmbeddingVector(docRaw));
    const cosine = dotProduct(queryVec, docVec);
    const score = clamp01(cosine);
    const confidence = clamp01(Math.abs(cosine));
    scores.push({
      uuid: item.uuid,
      score,
      confidence,
    });
  }
  return scores;
}

async function evaluateDecisions(msg) {
  const reqId = msg.reqId || `dec-${Date.now()}`;
  const jobOffer = msg.jobOffer || "";
  const items = Array.isArray(msg.items) ? msg.items : [];

  if (!decisionState) {
    self.postMessage({
      type: "decision-error",
      reqId,
      error: "Decision model is not loaded yet.",
    });
    return;
  }

  try {
    let scores;
    if (decisionState.engine === "mediapipe") {
      scores = await evaluateWithMediaPipe(
        decisionState.decisionMaker,
        jobOffer,
        items
      );
    } else {
      scores = await evaluateWithOnnx(
        decisionState.extractor,
        jobOffer,
        items
      );
    }

    self.postMessage({
      type: "decision-results",
      reqId,
      engine: decisionState.engine,
      scores,
    });
  } catch (err) {
    self.postMessage({
      type: "decision-error",
      reqId,
      error: formatError(err),
    });
  }
}

let commandQueue = Promise.resolve();

function enqueueCommand(fn) {
  const next = commandQueue.then(fn, fn);
  commandQueue = next.catch(() => {});
  return next;
}

self.onmessage = (event) => {
  const msg = event?.data;
  if (!msg || typeof msg !== "object") return;

  switch (msg.type) {
    case "load-llm":
      void enqueueCommand(() => loadLlm(msg));
      break;
    case "generate":
      void enqueueCommand(() => generateText(msg));
      break;
    case "abort":
      // Abort must execute immediately to interrupt an in-flight generation.
      handleAbort(msg);
      break;
    case "load-decision-model":
      void enqueueCommand(() => loadDecisionModel(msg));
      break;
    case "evaluate-decisions":
      void enqueueCommand(() => evaluateDecisions(msg));
      break;
    default:
      self.postMessage({
        type: "worker-error",
        error: `Unknown AI worker message type: ${String(msg.type)}`,
      });
  }
};

self.addEventListener("error", (event) => {
  self.postMessage({
    type: "worker-error",
    error: formatError(event?.error || event?.message || "Unhandled AI worker error"),
  });
});

self.addEventListener("unhandledrejection", (event) => {
  self.postMessage({
    type: "worker-error",
    error: formatError(event?.reason || "Unhandled AI worker promise rejection"),
  });
});
