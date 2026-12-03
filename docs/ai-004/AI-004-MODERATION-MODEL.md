# AI-004 — Content Moderation Model

Model card and runbook for the moderation risk scorer served by
[`services/ai-moderation-service`](../../services/ai-moderation-service). It pairs a
**CNN text classifier** with a **high-precision regex layer** to flag risky
user-generated content (abuse, spam, fraud, and especially **contact-sharing /
off-platform** intent).

> **Advisory only (BR-016).** The score never auto-removes or hides content. It assists a
> human moderator, who makes every decision. The Java backend consumes it behind
> `AiModerationPort` and always falls back to its deterministic rule-based adapter when the
> service is disabled, slow, or unreachable.

## 1. Purpose & scope

- **Feature:** AI-004 (SRS 12.5/12.6) — risk scoring for the moderation queue.
- **Input:** a single piece of text content (message, review, listing text, …), already
  PII-redacted by the backend before it leaves the platform (SEC-024).
- **Output:** an advisory risk score in `[0, 1]`, a risk band, a category, and the
  contributing signals. See the `/score` contract in the service
  [README](../../services/ai-moderation-service/README.md).

## 2. Architecture

```
text ──► clean() ──► tokenizer ──► pad_sequences(maxlen) ──► CNN ──► modelScore
     └─► regex layer (phone / email / off-platform) ──────────────► regexScore, hits

final = max(modelScore, regexScore)
```

**CNN (`moderation_cnn.keras`)**
- `Embedding(100)` → three parallel `Conv1D` branches (kernel sizes 3, 4, 5), each
  `GlobalMaxPooling1D` → `concatenate` → `Dropout(0.5)` → `Dense(64, relu)` → `Dense(1, sigmoid)`.
- Binary classifier (probability that the content is risky), trained with `adam` /
  `binary_crossentropy`, `AUC` metric, class weights (balanced) and early stopping.
- Trained on the labelled dataset described in the notebook (see §4).

**Regex layer** (identical patterns in the service and the backend's `PiiRedactor`):
- `phone` — `\b\d[\d\s.\-]{6,}\d\b`
- `email` — `\S+@\S+`
- `off_platform` — `whatsapp | outside the platform | off platform | pay cash | cash outside | bank transfer | call me | my number | contact me directly | direct discount` (case-insensitive)
- Any hit contributes `regexScore = 0.95` and is reported in `regexHits`.

**Why `max()`:** a concrete contact-data signal (e.g. a phone number) is high-precision and
should dominate even when the CNN is uncertain — this is the core contact-sharing defence.

## 3. Decision thresholds (`thresholds.json`)

```json
{ "flag": 0.60, "high_risk": 0.85, "maxlen": 100,
  "test_accuracy": 0.908, "flag_precision": 0.951, "flag_recall": 0.851 }
```

- `maxlen` — padding length used at train time (**100**); the service must use the same value.
- `flag` — `score ≥ flag` → `riskLevel = FLAG`.
- `high_risk` — `score ≥ high_risk` → `riskLevel = HIGH_RISK`.
- The `test_*` / `flag_*` fields are reported metrics; only `maxlen`, `flag`, `high_risk`
  are required by the service.

> The notebook writes these during training (cell "Results"). The backend has its own
> independent thresholds (`app.ai.moderation.flag-threshold` / `high-risk-threshold`,
> overridable per platform setting) for how it treats the returned score — the service's
> bands are advisory labels.

## 4. Training (Kaggle notebook)

All training lives in [`toxic-comment-and-spam.ipynb`](./toxic-comment-and-spam.ipynb).
**No training code ships in the service** — it only loads the artifacts.

Pipeline:
1. Load and label the dataset (risky vs. clean content).
2. `clean()` normalisation — lowercase; mask URLs/emails/phones to ` url `/` email `/` phone `;
   strip punctuation except `! ? '`; collapse whitespace. (Identical to the service's `clean()`.)
3. Fit a Keras `Tokenizer` **on the training split only**; 80/10/10 train/val/test; pad to `maxlen=100`.
4. Train the multi-kernel CNN with early stopping on the validation split.
5. Pick `flag` / `high_risk` from the precision/recall trade-off on the validation set.
6. Export the artifacts (cell "Results"); a later cell also writes `metrics.json`
   (held-out test metrics) — kept separate so it never clobbers `thresholds.json`.

### Artifacts produced

| File                  | What it is                         | Committed? |
|-----------------------|------------------------------------|------------|
| `moderation_cnn.keras`| trained CNN                        | **No** (git-ignored, large) |
| `tokenizer.pkl`       | fitted tokenizer (`pickle`)        | **No** (git-ignored, large) |
| `thresholds.json`     | `maxlen`, `flag`, `high_risk`      | small — keep beside the service |

To deploy: run the notebook to completion, download all three, and place them in
`services/ai-moderation-service/` next to `app.py`.

## 5. Evaluation

Held-out test set (379 rows), CNN-only at `flag = 0.60`: **accuracy ≈ 0.908**,
**precision ≈ 0.951**, **recall ≈ 0.851** (see `metrics.json` from the latest run for the
exact numbers and confusion matrix). Figures from the run, in [`images/`](./images):

| Figure | File |
|--------|------|
| Dataset class balance | [`dataset_balance.png`](./images/dataset_balance.png) |
| Confusion matrix (test, @0.60) | [`confusion_matrix.png`](./images/confusion_matrix.png) |
| Precision–recall curve | [`pr_curve.png`](./images/pr_curve.png) |
| ROC curve | [`roc_curve.png`](./images/roc_curve.png) |
| Score distribution | [`score_distribution.png`](./images/score_distribution.png) |
| Sample predictions (CNN + regex) | [`sample_predictions.png`](./images/sample_predictions.png) |
| Service running | [`service_running.png`](./images/service_running.png) |
| Swagger — high-risk response | [`swagger_highrisk.png`](./images/swagger_highrisk.png) |
| Swagger — safe response | [`swagger_safe.png`](./images/swagger_safe.png) |

## 6. Limitations & safety

- English-centric cleaning and keyword lists; non-English / obfuscated content may evade the CNN
  (the regex layer still catches explicit contact data).
- Regex phrases can over-trigger on benign uses — hence **advisory only**, with a human in the loop.
- The service receives already-redacted text; it never persists raw input, and the backend
  logs only a hash, latency, outcome, `fallbackUsed` and the model id (never text/PII).
- On any model failure the backend silently falls back to rule-based scoring, so moderation
  never blocks on this service.
