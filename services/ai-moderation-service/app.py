from fastapi import FastAPI
from pydantic import BaseModel
import tensorflow as tf, pickle, json, re
from tensorflow.keras.preprocessing.sequence import pad_sequences

model = tf.keras.models.load_model("moderation_cnn.keras")
tok   = pickle.load(open("tokenizer.pkl", "rb"))
cfg   = json.load(open("thresholds.json"))
MAXLEN = cfg["maxlen"]

def clean(t):                                   # for the model (same as training)
    t = str(t).lower()
    t = re.sub(r"http\S+|www\.\S+", " url ", t)
    t = re.sub(r"\S+@\S+", " email ", t)
    t = re.sub(r"\b\d[\d\s.\-]{6,}\d\b", " phone ", t)
    t = re.sub(r"[^a-z0-9!?' ]", " ", t)
    t = re.sub(r"\s+", " ", t).strip()
    return t

# regex layer runs on the RAW text (high precision, language-agnostic)
PHONE = re.compile(r"\b\d[\d\s.\-]{6,}\d\b")
EMAIL = re.compile(r"\S+@\S+")
OFFPLATFORM = re.compile(r"(whatsapp|outside the platform|off platform|pay cash|cash outside|bank transfer|call me|my number|contact me directly|direct discount)", re.I)

def regex_score(text):
    hits = []
    if PHONE.search(text): hits.append("phone")
    if EMAIL.search(text): hits.append("email")
    if OFFPLATFORM.search(text): hits.append("off_platform")
    return (0.95 if hits else 0.0), hits

app = FastAPI()
class In(BaseModel):
    text: str
    contentType: str = "MESSAGE"

@app.post("/score")
def score(inp: In):
    seq = pad_sequences(tok.texts_to_sequences([clean(inp.text)]),
                        maxlen=MAXLEN, padding="post", truncating="post")
    model_p = float(model.predict(seq, verbose=0).ravel()[0])
    rscore, hits = regex_score(inp.text)
    final = max(model_p, rscore)                # hybrid: model OR regex
    level = "HIGH_RISK" if final >= cfg["high_risk"] else ("FLAG" if final >= cfg["flag"] else "SAFE")
    category = "OFF_PLATFORM" if hits else ("FLAG" if final >= cfg["flag"] else "SAFE")
    return {"score": round(final,4), "riskLevel": level, "category": category,
            "signals": {"modelScore": round(model_p,4), "regexScore": rscore, "regexHits": hits},
            "model": "cnn-v1+regex"}

@app.get("/health")
def health():
    return {"status": "ok"}
