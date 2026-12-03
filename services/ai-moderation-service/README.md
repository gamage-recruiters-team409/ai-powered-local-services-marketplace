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
└── (runtime artifacts, NOT committed — see below)
    ├── moderation_cnn.keras   # trained CNN model
    ├── tokenizer.pkl          # fitted Keras tokenizer
    └── thresholds.json        # { "maxlen": <int>, "flag": <float>, "high_risk": <float> }
```

### Artifacts are not committed

`moderation_cnn.keras` and `tokenizer.pkl` are large binaries and are **git-ignored**
(see the repo `.gitignore`). `thresholds.json` is small; regenerate it alongside the
model. The service will not start until all three are present in its working directory.

## Regenerating the artifacts (from the Kaggle notebook)

1. Open the notebook in [`docs/ai-004`](../../docs/ai-004) (`AI-004-MODERATION-MODEL.md`
   documents the dataset, architecture and training procedure).
2. Run it to completion on Kaggle (GPU recommended). It exports:
   - `moderation_cnn.keras` — the trained model,
   - `tokenizer.pkl` — the fitted tokenizer (`pickle`),
   - `thresholds.json` — `maxlen` and the `flag` / `high_risk` decision thresholds.
3. Download all three and place them in this directory (next to `app.py`).

## Environment / configuration

| Setting            | Where                | Notes                                             |
|--------------------|----------------------|---------------------------------------------------|
| Bind host / port   | `uvicorn` CLI        | Default `http://localhost:8000` (what the backend expects). |
| `maxlen`           | `thresholds.json`    | Padding length used at train time; must match the model. |
| `flag`             | `thresholds.json`    | Score ≥ `flag` → `riskLevel=FLAG`.                |
| `high_risk`        | `thresholds.json`    | Score ≥ `high_risk` → `riskLevel=HIGH_RISK`.      |

The Java side points at this service with `app.ai.moderation.model-service.url`
(default `http://localhost:8000`) and is enabled with `app.ai.moderation.model.enabled=true`.

## Run

```bash
# Python 3.13 (the version the pinned deps target)
python -m venv .venv && source .venv/bin/activate   # Windows: .venv\Scripts\activate
pip install -r requirements.txt

# with the three artifacts present in this directory:
uvicorn app:app --host 0.0.0.0 --port 8000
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
  "model": "cnn-v1+regex"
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
| `model`             | string          | Model id — `cnn-v1+regex`.                                          |

`GET /health` → `{ "status": "ok" }`.

### Behaviour notes

- The score is `max(model, regex)`, so a strong regex signal (e.g. a phone number)
  dominates even when the CNN is unsure — this is what drives contact-sharing detection.
- A valid response always carries a numeric `score`; the backend treats a missing/null,
  non-finite or out-of-range `score`, or any transport failure, as a rule-based fallback
  (never recorded as a model assessment).
