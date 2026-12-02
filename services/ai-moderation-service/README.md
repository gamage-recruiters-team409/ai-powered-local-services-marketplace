# AI-004 Moderation Scoring Service

FastAPI service that scores user content for the WP09 moderation queue. It combines a trained
Keras CNN (toxicity / spam) with a contact-sharing regex layer and returns an **advisory** score —
a human moderator always decides (BR-016). The Spring Boot backend calls it from
`ModelAiModerationAdapter`; if this service is unreachable or returns an invalid response, the
backend transparently falls back to the local rule-based scorer so scoring never blocks a case.

- **Service version (contract):** `cnn-v1+regex` (reported in `/health` and in every `/score`
  response `model` field; the backend records it in `ai_interaction_logs.modelVersion`).
- **Compatible backend:** `app.ai.moderation.model-service.version=fastapi-v1`, adapter DTO
  `ModelAiModerationAdapter.ScoreResponse`.

## 1. Prerequisites

- Python 3.11 (matches TensorFlow 2.18 wheels)
- The three model artifacts in the working directory (see §3). They are **not** committed —
  generate them from the notebook.

## 2. Install & run

```bash
cd services/ai-moderation-service
python -m venv .venv && source .venv/bin/activate     # Windows: .venv\Scripts\activate
pip install -r requirements.txt

# with the artifacts in this directory (or set MODEL_DIR to where they live):
python -m uvicorn app:app --host 0.0.0.0 --port 8000
```

Health check: `curl http://localhost:8000/score` via `GET /health` → `{"status":"ok","model":"cnn-v1+regex"}`.

## 3. Model artifacts (generate from the notebook — do NOT commit)

Run `docs/ai-004/toxic-comment-and-spam.ipynb` top to bottom. Its final cell writes:

| File | What it is | Loaded by |
|------|------------|-----------|
| `moderation_cnn.keras` | trained Keras CNN | `tf.keras.models.load_model` |
| `tokenizer.pkl` | pickled `keras` `Tokenizer` (fit on TRAIN only) | `pickle.load` |
| `thresholds.json` | `{"flag":0.60,"high_risk":0.85,"maxlen":100, ...}` | `json.load` |

Copy those three files into `services/ai-moderation-service/` (or point `MODEL_DIR` at them).
They are large binaries and stay out of version control (`.gitignore`).

## 4. Configuration (env)

| Env var | Default | Purpose |
|---------|---------|---------|
| `MODEL_DIR` | `.` | directory holding the three artifacts |
| `MODEL_VERSION` | `cnn-v1+regex` | version string reported to the backend |
| `FLAG_THRESHOLD` | from `thresholds.json` (`0.60`) | flag cut-off |
| `HIGH_RISK_THRESHOLD` | from `thresholds.json` (`0.85`) | high-risk cut-off |

### Marketplace (backend) config

The backend model-integration vars already live in `backend/src/main/resources/application.properties`
(with env overrides); set these to point the backend at this service:

```properties
app.ai.moderation.model.enabled=${AI_MODERATION_MODEL_ENABLED:false}      # set true to use this service
app.ai.moderation.model-service.url=${AI_MODERATION_MODEL_SERVICE_URL:http://localhost:8000}
app.ai.moderation.model-service.connect-timeout-ms=${AI_MODERATION_MODEL_CONNECT_TIMEOUT_MS:1000}
app.ai.moderation.model-service.read-timeout-ms=${AI_MODERATION_MODEL_READ_TIMEOUT_MS:1000}
app.ai.moderation.model-service.version=${AI_MODERATION_MODEL_VERSION:fastapi-v1}
```

To run model-backed locally: `AI_MODERATION_MODEL_ENABLED=true` with the service up on port 8000.
Leave it `false` (the default) and the backend uses the rule-based scorer only.

## 5. API contract (must match the Java adapter DTO)

### `POST /score`

Request:
```json
{ "text": "call me at 0771234567 outside the platform", "contentType": "MESSAGE" }
```

Response:
```json
{
  "score": 0.95,
  "riskLevel": "HIGH_RISK",
  "category": "off_platform",
  "signals": { "modelScore": 0.29, "regexScore": 0.95, "regexHits": ["phone", "off_platform"] },
  "model": "cnn-v1+regex"
}
```

- `score` — final risk in `[0.0, 1.0]` = `max(modelScore, regexScore)`. The backend rejects any
  response whose `score` is missing, non-finite, or out of range and falls back.
- `riskLevel` — `SAFE` | `FLAG` | `HIGH_RISK` (advisory display only).
- `category` — `off_platform` when a regex hit fires, else `TOXIC_OR_SPAM` / `CLEAN`.
- `signals.regexHits` — subset of `phone` / `email` / `off_platform`.
- `model` — the service version; recorded by the backend.

### `GET /health`
```json
{ "status": "ok", "model": "cnn-v1+regex" }
```

## 6. Reproducible end-to-end check

**Model-backed works** (service up):
```bash
./smoke_test.sh          # hits /health and /score, prints the scored contract
```

**Rule-based fallback works** (service down): stop the service and, with
`app.ai.moderation.model.enabled=true`, the backend scores every case through
`RuleBasedAiModerationAdapter` (`path=rule-based-fallback`, `fallbackUsed=true`) — case creation
is never blocked. This is asserted automatically on the Java side:

```bash
cd backend
mvn -o test -Dtest=ModelAiModerationAdapterTest
# scoreContent_callsFastApiService_andReturnsModelScore  -> model-backed path
# scoreContent_fallsBackToRuleBased_onConnectionRefused  -> service down -> fallback
```
