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
  "model_version": "ai-004-cnn-v1.0.0",
  "model_sha256": "7338a3656b99d8297ddeaf43a36a4733a60d2c59d84e6f7e205cbb94c9a3e861",
  "test_accuracy": 0.8945, "flag_precision": 0.9608,
  "flag_recall": 0.8122, "flag_f1": 0.8802 }
```

- `maxlen` — padding length used at train time (**100**); the service must use the same value.
- `flag` — `score ≥ flag` → `riskLevel = FLAG`.
- `high_risk` — `score ≥ high_risk` → `riskLevel = HIGH_RISK`.
- `model_version` — id of the distributed artifact (**`ai-004-cnn-v1.0.0`**); the service
  returns it (suffixed `+regex`) as the response `model` id.
- The `test_*` / `flag_*` fields are **reported CNN-only metrics**; only `maxlen`, `flag`,
  `high_risk` (and `model_version`, for the response id) are required by the service.

> These fields are **computed, not hand-written**: the notebook's authoritative evaluation
> cell (section 9) loads the exact deployed artifacts, computes the metrics, and writes them
> into `thresholds.json` and `metrics.json` (with the model `SHA256` and `model_version`).
> The backend has its own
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
6. Save the artifacts (`moderation_cnn.keras`, `tokenizer.json`, `thresholds.json`).
7. Run the **authoritative evaluation cell (section 9)**: it reloads those exact artifacts,
   computes the metrics, prints the model `SHA256` + `model_version`, and writes `metrics.json`
   (and mirrors the metric fields into `thresholds.json`). This is the single source of truth.

### Artifacts produced

| File                  | What it is                              | Distribution |
|-----------------------|-----------------------------------------|--------------|
| `moderation_cnn.keras`| trained CNN                             | **Not committed** (git-ignored, large) — ship via a versioned release + SHA256 |
| `tokenizer.json`      | fitted tokenizer (JSON, **not pickle**) | small & safe — ship beside the service (committable) |
| `thresholds.json`     | `maxlen`, `flag`, `high_risk`, `model_version`, metrics | small — ship beside the service |

> **No pickle.** The tokenizer is serialized with `tok.to_json()` and loaded with
> `tokenizer_from_json(...)`, so loading an artifact never executes arbitrary code. Only
> deploy trusted, checksum-verified artifacts for the stated `model_version`.

To deploy: run the notebook to completion, obtain all three artifacts from the versioned
distribution location (see the service
[README](../../services/ai-moderation-service/README.md#versioned-artifact-handover)),
**verify their SHA256 checksums**, and place them in `services/ai-moderation-service/`
next to `app.py`. No retraining is required to run the service.

## 5. Evaluation

Authoritative, checksummed numbers for model version **`ai-004-cnn-v1.0.0`** — **CNN-only**,
held-out test set (379 rows), at `flag = 0.60`. Computed by the notebook's authoritative
evaluation cell (section 9) from the exact deployed artifacts and written to `metrics.json`:

| Metric | Value |
|--------|-------|
| Test accuracy | **0.8945** |
| Flag precision | **0.9608** |
| Flag recall | **0.8122** |
| Flag F1 | **0.8802** |
| ROC AUC | **0.9566** |
| Confusion matrix @0.60 | **`[[192, 6], [34, 147]]`** (192 safe ok · 6 false flags · 34 missed · 147 flags ok) |

Model artifact `SHA256` (`moderation_cnn.keras`):
`7338a3656b99d8297ddeaf43a36a4733a60d2c59d84e6f7e205cbb94c9a3e861`.

> **CNN-only vs. hybrid.** The table above measures the **CNN classifier alone**. The regex
> contact-sharing layer is a separate deterministic guard; its effect is shown qualitatively
> in the sample-predictions figure (`final = max(CNN, regex)`), which is an **illustration,
> not an evaluation**, and is not comparable to these metrics.

Figures from the run, in [`images/`](./images). **Regenerate them by re-running the notebook**
so they reflect the `ai-004-cnn-v1.0.0` artifact (the `confusion_matrix.png` must show
`[[192, 6], [34, 147]]`):

| Figure | File |
|--------|------|
| Dataset class balance | [`dataset_balance.png`](./images/dataset_balance.png) |
| Confusion matrix (test, @0.60, CNN-only) | [`confusion_matrix.png`](./images/confusion_matrix.png) |
| Precision–recall curve (CNN-only) | [`pr_curve.png`](./images/pr_curve.png) |
| ROC curve (CNN-only) | [`roc_curve.png`](./images/roc_curve.png) |
| Score distribution (CNN-only) | [`score_distribution.png`](./images/score_distribution.png) |
| Sample predictions (hybrid CNN + regex demo) | [`sample_predictions.png`](./images/sample_predictions.png) |
| Service running | [`service_running.png`](./images/service_running.png) |
| Swagger — high-risk response | [`swagger_highrisk.png`](./images/swagger_highrisk.png) |
| Swagger — safe response | [`swagger_safe.png`](./images/swagger_safe.png) |

## 6. Marketplace-domain evaluation

The §5 numbers are the **CNN-only** metrics on the generic toxic/spam test split. To check the
model in the **language of this platform** (bookings, quotes, and especially contact-sharing /
off-platform attempts), a small domain probe runs the **full deployed path** — `PiiRedactor`
redaction → CNN → regex contact layer, `final = max(CNN, regex)` — over
[`marketplace_eval.csv`](./marketplace_eval.csv) (16 rows: 6 benign, 4 non-contact abuse/spam,
6 contact / off-platform). It is a **qualitative domain probe, not a powered benchmark** — §5
remains the authoritative metric set. The run is reproducible from the notebook's
**section 10** cell, which writes `marketplace_eval_results.json` (per-row scores + confusion)
against the deployed `ai-004-cnn-v1.0.0` artifact — numbers are computed there, never
hand-written (same rule as §3/§5).

**Deterministic contact layer (reproducible without the model).** Redaction + the token-aware
regex layer alone — the part that does not depend on the CNN weights — gives, on the probe set:

| Group (rows) | Expected | Caught by redaction+regex | Notes |
|--------------|----------|---------------------------|-------|
| Benign (6) | SAFE | 0 flagged → **0 false positives** | e.g. "i'll pay through the app once the job is done" stays SAFE (bare "app" is not a messaging-app token) |
| Contact / off-platform (6) | FLAG | **6 / 6 flagged** | phone→`[phone]`, email→`[email]`, whatsapp→`[app]`, and phrases (`outside the platform`, `pay cash`, `bank transfer`, `contact me directly`, `direct discount`) |
| Non-contact abuse/spam (4) | FLAG | 0 (no contact signal) | carried by the **CNN**, not the regex layer (see below) |

So the high-precision contact guard flags **all 6** contact-sharing rows with **no false
positives** on the benign rows, and — critically — in every one of those 6 rows the outbound
(scored) text carried only redaction tokens, never the original number/email
(`raw_contact_values_leaked_to_scorer = 0`). The **4 non-contact abuse/spam rows** have no
deterministic signal and are decided by the CNN under `final = max(CNN, regex)`; their hybrid
outcome is reported by the §10 cell against the deployed artifact.

**Representative false negatives / false positives:**

- **FN (missed) — non-contact, short abuse/spam:** rows like *"stop messaging me you idiot"* or
  *"earn money fast, limited offer, reply YES now"* have no phone/email/off-platform token, so
  they rest entirely on the CNN; short, slur-free abuse near the `flag=0.60` boundary is where
  misses concentrate (consistent with the §5 recall of 0.8122).
- **FN (missed) — obfuscated contact data:** digits spelled out or split with words
  (*"o seven seven ... call after six"*) evade the phone regex, and the English-trained CNN does
  not recover them.
- **FP (over-flag) — benign operational phrasing:** the off-platform phrase list is broad on
  purpose, so a benign *"call me when you reach the gate"* trips the `call me` phrase and is
  flagged `off_platform`. This is why the score is **advisory only**, with a human in the loop
  (BR-016) — a flag is a review prompt, not a removal.

**Sinhala / Tamil / mixed-language limitation.** The probe set is English. The service's
`clean()` keeps only `[a-z0-9!?']` and the keyword/phrase lists are English, so **Sinhala and
Tamil (and transliterated "Singlish"/"Tanglish") content is largely not understood**: native
script is stripped before the CNN, and local-language abuse or off-platform wording is not in
the phrase lists. Only **script-independent contact data** (digit runs, `@`-emails, messaging-app
names) still matches. Local-language toxicity/spam detection is therefore a known gap — out of
scope for the v1.0.0 CNN and flagged here for a future multilingual iteration.

## 7. Limitations & safety

- English-centric cleaning and keyword lists; non-English / obfuscated content may evade the CNN
  (the regex layer still catches explicit contact data).
- Regex phrases can over-trigger on benign uses — hence **advisory only**, with a human in the loop.
- The service receives already-redacted text; it never persists raw input, and the backend
  logs only a hash, latency, outcome, `fallbackUsed` and the model id (never text/PII).
- On any model failure the backend silently falls back to rule-based scoring, so moderation
  never blocks on this service.
