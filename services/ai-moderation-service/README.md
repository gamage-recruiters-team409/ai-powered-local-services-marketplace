# AI-004 Moderation Inference Service

A small FastAPI service that scores user-generated content for moderation risk. It
combines a **pre-trained CNN** (text classifier) with a **high-precision regex layer**
(contact sharing / off-platform intent) and returns a single advisory score.

> **Advisory only.** The score never hides or removes content — a human moderator always
> decides (BR-016). The Java backend calls this service behind `AiModerationPort` via
> `ModelAiModerationAdapter` and always falls back to its rule-based adapter on any failure.
>
> **Inference only.** This service *loads* artifacts; it contains **no training code**.
> All training lives in the Kaggle notebook (see [`docs/ai-004`](../../docs/ai-004)).

## Layout

```
services/ai-moderation-service/
├── app.py              # FastAPI app: loads artifacts, serves /score and /health
├── requirements.txt    # pinned inference dependencies
├── README.md           # this file
├── smoke_test.sh       # curl /health + /score against a running instance
└── (runtime artifacts — see "Versioned artifact handover" below)
    ├── moderation_cnn.keras   # trained CNN model (large, not committed)
    ├── tokenizer.json         # fitted Keras tokenizer, JSON (NOT pickle)
    └── thresholds.json        # { "maxlen", "flag", "high_risk", "model_version", metrics }
```

### Pickle-free, checksum-verified artifacts

The tokenizer is serialized as **JSON** (`tok.to_json()` / `tokenizer_from_json`), **not
pickle**, so loading an artifact never executes arbitrary code. Only `moderation_cnn.keras`
is a large binary and is **git-ignored** (see the repo `.gitignore`); `tokenizer.json` and
`thresholds.json` are small and safe to ship beside the service. The service will not start
until all three are present in its working directory. Always verify each artifact's SHA256
against the published value for its `model_version` before deploying it.

## Regenerating the artifacts (from the Kaggle notebook)

1. Open the notebook in [`docs/ai-004`](../../docs/ai-004) (`AI-004-MODERATION-MODEL.md`
   documents the dataset, architecture and training procedure).
2. Run it to completion on Kaggle (GPU recommended). It exports:
   - `moderation_cnn.keras` — the trained model,
   - `tokenizer.json` — the fitted tokenizer serialized as JSON (no pickle),
   - `thresholds.json` — `maxlen`, the `flag` / `high_risk` thresholds, `model_version`,
     and the CNN-only metrics written by the authoritative evaluation cell.
3. Download all three and place them in this directory (next to `app.py`).

> **No retraining is needed to run the service.** Retraining produces a *new* model version
> (new checksum, new metrics). To deploy an existing version, use the versioned handover below.

## Versioned artifact handover

Each release of the three artifacts is published together under a single **model version**
and distributed from a controlled, versioned location — **not** retrained per deployment.

| Field | Value |
|-------|-------|
| `model_version` | `ai-004-cnn-v1.0.0` |
| Distribution | GitHub Release [`ai-004-cnn-v1.0.0`](https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/releases/tag/ai-004-cnn-v1.0.0) (the 3 files + `SHA256SUMS.txt` are attached) |
| Artifacts | `moderation_cnn.keras`, `tokenizer.json`, `thresholds.json` |
| Checksums | `SHA256SUMS.txt` published next to the artifacts (one line per file) |

The model `SHA256` and `model_version` are printed by the notebook's authoritative
evaluation cell and recorded in `metrics.json` / `thresholds.json`. The published
`SHA256SUMS.txt` for `ai-004-cnn-v1.0.0` is:

```
# SHA256SUMS.txt — verify each downloaded artifact against these values
7338a3656b99d8297ddeaf43a36a4733a60d2c59d84e6f7e205cbb94c9a3e861  moderation_cnn.keras
dc3cf007653ee721986ebf65add43461fac7a288ed082448bd75da1f0e441adc  tokenizer.json
43f816cc7f8389d1275aa21d93d49bd087baa0c16a1b4420ac11d27c7b14088c  thresholds.json
```

### Clean-environment setup & startup verification (no retraining)

```bash
# 1. Fresh environment (Python 3.13)
python -m venv .venv && source .venv/bin/activate   # Windows: .venv\Scripts\activate
pip install -r requirements.txt

# 2. Download the three artifacts + SHA256SUMS.txt for ai-004-cnn-v1.0.0 from the
#    GitHub Release into this directory, then VERIFY checksums before starting:
#    https://github.com/gamage-recruiters-team409/ai-powered-local-services-marketplace/releases/tag/ai-004-cnn-v1.0.0
sha256sum -c SHA256SUMS.txt          # Windows: CertUtil -hashfile moderation_cnn.keras SHA256

# 3. Start the service (loads the artifacts; no training happens)
uvicorn app:app --host 127.0.0.1 --port 8000

# 4. Startup verification — /score echoes the versioned artifact id in "model":
curl -fsS -X POST http://localhost:8000/score \
  -H 'Content-Type: application/json' \
  --data '{"text":"call me on 077 123 4567","contentType":"MESSAGE"}'
# expect:  "model": "ai-004-cnn-v1.0.0+regex"  (the version matches thresholds.json)
```

## Environment / configuration

| Setting            | Where                | Notes                                             |
|--------------------|----------------------|---------------------------------------------------|
| Bind host / port   | `uvicorn` CLI        | Default `http://localhost:8000` (what the backend expects). |
| `maxlen`           | `thresholds.json`    | Padding length used at train time; must match the model. |
| `flag`             | `thresholds.json`    | Score ≥ `flag` → `riskLevel=FLAG`.                |
| `high_risk`        | `thresholds.json`    | Score ≥ `high_risk` → `riskLevel=HIGH_RISK`.      |

The Java side points at this service with `app.ai.moderation.model-service.url`
(default `http://localhost:8000`) and is enabled with `app.ai.moderation.model.enabled=true`.

## Network Boundary & Overload Resilience

- **Internal-only boundary:** This service is an internal scoring dependency, never a public API.
  - **Local dev:** Bind loopback only (`--host 127.0.0.1 --port 8000`).
  - **Integrated / deployed:** Run behind private service networking or host-level access restrictions so only the backend can reach `/score`.
- **Input bounds & concurrency cap:** `/score` rejects empty or oversized `text` (`min_length=1`, `max_length=4000`) with `422`, and caps concurrent inference via `MAX_CONCURRENT_INFERENCE` (default `4`), failing fast with `503` instead of queueing unbounded.
- **Moderation workflow isolation:** Inference-service overload or unavailability does **not** block or degrade the main moderation workflow — `ModelAiModerationAdapter` in the Java backend enforces short connect/read timeouts, a circuit breaker, and deterministic fallback to `RuleBasedAiModerationAdapter`.

## Run

```bash
# Python 3.13 (the version the pinned deps target)
python -m venv .venv && source .venv/bin/activate   # Windows: .venv\Scripts\activate
pip install -r requirements.txt

# with the three artifacts present in this directory:
uvicorn app:app --host 127.0.0.1 --port 8000
```

Then, in another terminal:

```bash
./smoke_test.sh            # or: ./smoke_test.sh http://localhost:8000
```

## `/score` contract

`POST /score`

**Request**
```json
{ "text": "call me on 077 123 4567", "contentType": "MESSAGE" }
```
- `text` (string, required) — the content to score. The caller (the Java backend) sends
  **already PII-redacted** text; this service also cleans/masks defensively before inference.
- `contentType` (string, optional, default `"MESSAGE"`) — advisory label, not used for scoring.

**Response** `200 OK`
```json
{
  "score": 0.95,
  "riskLevel": "HIGH_RISK",
  "category": "OFF_PLATFORM",
  "signals": {
    "modelScore": 0.29,
    "regexScore": 0.95,
    "regexHits": ["phone", "off_platform"]
  },
  "model": "ai-004-cnn-v1.0.0+regex"
}
```

| Field               | Type            | Meaning                                                             |
|---------------------|-----------------|---------------------------------------------------------------------|
| `score`             | float `[0,1]`   | Final risk = `max(modelScore, regexScore)`, rounded to 4 dp.        |
| `riskLevel`         | string          | `HIGH_RISK` (≥ `high_risk`), `FLAG` (≥ `flag`), else `SAFE`.        |
| `category`          | string          | `OFF_PLATFORM` when any regex hit, else `FLAG`/`SAFE` by threshold. |
| `signals.modelScore`| float `[0,1]`   | CNN probability, rounded to 4 dp.                                   |
| `signals.regexScore`| float           | `0.95` when any regex matched, else `0.0`.                          |
| `signals.regexHits` | string[]        | Any of `phone`, `email`, `off_platform`.                            |
| `model`             | string          | Versioned model id — `<model_version>+regex` (from `thresholds.json`), e.g. `ai-004-cnn-v1.0.0+regex`. |

`GET /health` → `{ "status": "ok" }`.

### Behaviour notes

- The score is `max(model, regex)`, so a strong regex signal (e.g. a phone number)
  dominates even when the CNN is unsure — this is what drives contact-sharing detection.
- A valid response always carries a numeric `score`; the backend treats a missing/null,
  non-finite or out-of-range `score`, or any transport failure, as a rule-based fallback
  (never recorded as a model assessment).
