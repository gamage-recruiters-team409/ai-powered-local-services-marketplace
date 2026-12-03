# AI-004 evidence figures

Figures from the latest run of [`toxic-comment-and-spam.ipynb`](../toxic-comment-and-spam.ipynb)
and the running inference service, referenced from
[`AI-004-MODERATION-MODEL.md`](../AI-004-MODERATION-MODEL.md).

| File | What it shows |
|------|---------------|
| `dataset_balance.png` | Class balance of the training dataset (risky vs. clean). |
| `confusion_matrix.png` | Confusion matrix on the held-out test set at `flag = 0.60`. |
| `pr_curve.png` | Precision–recall curve used to choose the thresholds. |
| `roc_curve.png` | ROC curve for the CNN classifier. |
| `score_distribution.png` | Distribution of predicted scores across the test set. |
| `sample_predictions.png` | Sample predictions from the hybrid CNN + regex scorer. |
| `service_running.png` | The FastAPI service running and serving `/score`. |
| `swagger_highrisk.png` | Swagger UI — a HIGH_RISK `/score` response. |
| `swagger_safe.png` | Swagger UI — a SAFE `/score` response. |
