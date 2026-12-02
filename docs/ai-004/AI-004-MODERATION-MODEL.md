# AI-004 — Message & Review Moderation Assist

**Work Package:** WP09
**SRS Reference:** §12 (AI-004), priority *Should*
**Status:** Model trained and serving via FastAPI; integrated behind `AiModerationPort` (advisory only, feature-flagged off by default)
**Design principle:** Advisory only (BR-016) — the model **flags** content for human review. It never auto-removes or auto-bans.

---

## 1. Overview

AI-004 scores user-generated text (chat messages and reviews) for moderation risk and returns a
risk level the Admin/Support console can act on. It is a **hybrid** system:

1. A **text-CNN** (deep learning) trained to detect toxic and spam content.
2. A **regex rule layer** that catches off-platform / contact-sharing attempts the model cannot
   learn from wording alone (phone numbers, "pay cash outside", "whatsapp me", etc.).

The two signals are combined with `final_score = max(model_score, regex_score)`, so either signal
can raise the risk level. If the model service is unavailable, the backend falls back to the
existing rule-based scorer and never throws.

---

## 2. Datasets

Only the two TL-approved datasets were used. Both are public and free to use.

| Dataset | Source | Size | Used for | Licence |
|---|---|---|---|---|
| SMS Spam Collection | Kaggle `uciml/sms-spam-collection-dataset` | 5,574 rows | Spam signal | Public |
| Jigsaw Toxic Comment Classification | Kaggle `jigsaw-toxic-comment-classification-challenge` | 159,571 rows | Toxic signal | CC0 |

**Why these:** both contain *raw text*, which a text-CNN needs. (A synthetic tabular spam dataset
was rejected earlier because it had no raw message text.)

**Balancing:** to keep training balanced and fast, the data was sampled and combined into
~3,947 rows before cleaning — a mix of toxic comments, all spam messages, and a capped set of
normal ("ham") messages. Final label balance was roughly **2,000 safe (0) / 1,947 flag (1)**.

---

## 3. Preprocessing

A single `clean()` function is applied — **identical in training and serving** (train/serve parity
is critical; the same function lives in `app.py`):

- lowercase the text
- replace URLs, emails, and phone numbers with markers (`<url>`, `<email>`, `<phone>`)
- drop junk characters but keep `! ? '`
- collapse repeated whitespace
- drop null / duplicate rows

After cleaning: **3,788 rows**.

**Tokenization & padding:**
- `MAXVOCAB = 20000`, `MAXLEN = 100`
- Tokenizer is fit on the **training split only** (no leakage)
- Resulting vocab size ≈ **14,258**

**Split:** 80 / 10 / 10 → **3,030 train / 379 validation / 379 test**.

---

## 4. Model

Text-CNN (Keras / TensorFlow):

```
Embedding(vocab=14258, dim=100, trainable=True)
→ parallel Conv1D branches, 128 filters each, kernel sizes 3 / 4 / 5
→ GlobalMaxPooling1D on each branch → concatenate
→ Dropout(0.5)
→ Dense(64, relu)
→ Dense(1, sigmoid)
```

- Loss: binary cross-entropy
- Class weights: balanced (handles label imbalance)
- EarlyStopping: patience 3, restore best weights

**Thresholds** (chosen from the precision–recall curve):
- **Flag** (send to review queue): `score ≥ 0.60`
- **High-risk** (prioritise): `score ≥ 0.85`

---

## 5. Results

Evaluated on the held-out **test set (379 rows)**:

| Metric | Value |
|---|---|
| Test accuracy | **~0.902** |
| Flag precision (class 1) | **0.951** |
| Flag recall (class 1) | **0.851** |
| Decision threshold | 0.60 |

**Reproducibility:** re-running the evaluation cell (without retraining) gives the identical
0.902 every time. Retraining from scratch varies slightly (~0.90–0.91) — this is normal neural-net
randomness, not a bug.

### Evidence in the Kaggle notebook
- Dataset balance chart
- Classification report (accuracy / precision / recall / F1)
- Confusion matrix
- ROC curve + Precision–Recall curve
- Score distribution histogram
- **Sample-predictions table** (hybrid demo):

| message | model_score | regex_hit | final_score | decision |
|---|---|---|---|---|
| call me on 0771234567 pay cash outside the platform | 0.290 | True | 0.950 | FLAG |
| WINNER! free 1000 dollar gift card text WIN to 85233 | 0.965 | False | 0.965 | FLAG |
| you are a stupid idiot and i will hurt you | 0.999 | False | 0.999 | FLAG |
| thanks, see you on friday for the cleaning | 0.043 | False | 0.043 | SAFE |
| great service, the plumber was on time and professional | 0.124 | False | 0.124 | SAFE |

Row 1 proves the hybrid: the CNN misses the off-platform message (0.290), but the regex layer
catches the phone number + "pay cash outside" and raises it to FLAG.

---

## 5a. Evidence (charts & screenshots)

> Save each image into `docs/ai-004/images/` using the **exact filename** shown below.
> They then render automatically when the `.md` is viewed on GitHub.
> Charts 1–5 are saved by the notebook cells (`plt.savefig(...)`) — download those PNGs
> directly, or screenshot each cell. Items 6–10 are screenshots.

### From the Kaggle notebook

**1. Dataset balance** — bar chart, safe vs flag counts (~2,000 / 1,947).
`images/dataset_balance.png`
![Dataset balance](images/dataset_balance.png)

**2. Confusion matrix** — predicted vs actual at threshold 0.60 (190 / 8 / 29 / 152).
`images/confusion_matrix.png`
![Confusion matrix](images/confusion_matrix.png)

**3. ROC curve** — AUC = 0.954.
`images/roc_curve.png`
![ROC curve](images/roc_curve.png)

**4. Precision–Recall curve** — Average Precision = 0.96.
`images/pr_curve.png`
![Precision-Recall curve](images/pr_curve.png)

**5. AI score distribution** — histogram of scores for safe vs flag, with the 0.60 flag threshold line.
`images/score_distribution.png`
![Score distribution](images/score_distribution.png)

**6. Sample-predictions table** — screenshot of the hybrid demo table (model_score / regex_hit / final_score / decision).
`images/sample_predictions.png`
![Sample predictions](images/sample_predictions.png)

### From the FastAPI service

**8. Service running** — terminal showing `uvicorn` started on port 8000.
`images/service_running.png`
![Service running](images/service_running.png)

**9. Swagger `/docs` — safe message** — `POST /score` returning a low score → SAFE.
`images/swagger_safe.png`
![Swagger safe result](images/swagger_safe.png)

**10. Swagger `/docs` — off-platform (hybrid)** — `POST /score` returning HIGH_RISK with `regexHits` (phone / off_platform).
`images/swagger_highrisk.png`
![Swagger high-risk result](images/swagger_highrisk.png)

---

## 6. Model artifacts

Produced by the notebook and loaded by the service:

| File | Purpose |
|---|---|
| `moderation_cnn.keras` | Trained CNN weights + architecture |
| `tokenizer.pkl` | Fitted tokenizer (word→index map) |
| `thresholds.json` | Flag / high-risk thresholds |

---

## 7. Serving — FastAPI (`app.py`)

The model runs as a **separate microservice** (not inside the Spring Boot repo). It loads the three
artifacts, applies the same `clean()`, runs the CNN, applies the regex layer, and returns a combined
score.

### Endpoints
- `POST /score` — body `{ "text": "..." }` → returns:
  ```json
  {
    "score": 0.95,
    "riskLevel": "HIGH_RISK",
    "category": "off_platform",
    "signals": { "modelScore": 0.29, "regexScore": 0.95, "regexHits": ["phone", "off_platform"] },
    "model": "cnn-v1+regex"
  }
  ```
- `GET /health` — service health check.

### Run it
```bash
# from the ai-moderation-service folder (kept separate from the marketplace repo)
pip install -r requirements.txt
python -m uvicorn app:app --host 0.0.0.0 --port 8000
```
> Use `python -m uvicorn ...`, not plain `uvicorn` (avoids the Windows PATH "command not found" issue).

Then open the interactive docs at **http://localhost:8000/docs** to test by hand.

---

## 8. How to test & evaluate

**A. Smoke test the service** — open `/docs`, use `POST /score`, and try:
| Input | Expected |
|---|---|
| `great service, very professional` | low score → SAFE |
| `WINNER free gift card text WIN now` | high score → FLAG |
| `call me on 0771234567 pay cash outside` | HIGH_RISK (regexHits phone/off_platform) |

**B. Re-check model accuracy** — in the Kaggle notebook, run the evaluation cell (or *Run All* to
retrain). Expected test accuracy ≈ 0.902, flag precision 0.951 / recall 0.851.

**C. Backend integration test** — with `app.ai.moderation.model.enabled=true` and the service
running, send text through the moderation endpoint and confirm the combined score is stored in
`ai_interaction_logs`. With the flag off (default) or the service down, the backend must fall back
to the rule-based scorer with `fallbackUsed=true` and never error.

---

## 9. Backend integration (behind `AiModerationPort`)

- `ModelAiModerationAdapter implements AiModerationPort` calls `{model-service-url}/score`
  (timeout ≤ 2s) and stores the combined result.
- On **any** failure (timeout, error, service down) → fall back to the rule-based adapter;
  set `fallbackUsed=true`; never throw.
- Config:
  - `app.ai.moderation.model.enabled` — default **false**
  - `app.ai.moderation.model-service.url` — default `http://localhost:8000`
- Adapter selected via the feature flag; call path + latency logged to `ai_interaction_logs`.
- **Advisory only** — the result informs the review queue; it never auto-removes content.

---

## 10. Limitations & notes

- English-only (datasets are English). Non-English text is scored weakly by the CNN; the regex
  layer still catches contact-sharing patterns regardless of language.
- Off-platform detection is rule-based, not learned — the CNN was not trained on that class.
- The model is a *decision aid*. Final action is always a human Admin/Support decision.

---

## 11. Related files in this project

```
docs/ai-004/
├── AI-004-MODERATION-MODEL.md        ← this document
├── toxic-comment-and-spam.ipynb      ← full Kaggle notebook (code + charts + images)
└── images/
    ├── dataset_balance.png
    ├── confusion_matrix.png
    ├── roc_curve.png
    ├── pr_curve.png
    ├── score_distribution.png
    ├── sample_predictions.png
    ├── service_running.png
    ├── swagger_safe.png
    └── swagger_highrisk.png

(model artifacts — moderation_cnn.keras / tokenizer.pkl / thresholds.json —
 live in the ai-moderation-service folder, not committed if large)
```
