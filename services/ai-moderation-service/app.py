from fastapi import FastAPI
from pydantic import BaseModel
import tensorflow as tf, pickle, json, re
from tensorflow.keras.preprocessing.sequence import pad_sequences

# Inference only: load the artifacts produced by the Kaggle training notebook.
# Training lives ONLY in the notebook (docs/ai-004); this service never trains.
model = tf.keras.models.load_model('moderation_cnn.keras')
tok = pickle.load(open('tokenizer.pkl', 'rb'))
cfg = json.load(open('thresholds.json'))
MAXLEN = cfg['maxlen']

def clean(t):
    t = str(t).lower()
    t = re.sub(r'http\S+|www\.\S+', ' url ', t)
    t = re.sub(r'\S+@\S+', ' email ', t)
    t = re.sub(r'\b\d[\d\s.\-]{6,}\d\b', ' phone ', t)
    t = re.sub(r"[^a-z0-9!?' ]", ' ', t)
    t = re.sub(r'\s+', ' ', t).strip()
    return t

PHONE = re.compile(r'\b\d[\d\s.\-]{6,}\d\b')
EMAIL = re.compile(r'\S+@\S+')
OFFPLATFORM = re.compile(
    r'(whatsapp|outside the platform|off platform|pay cash|cash outside|'
    r'bank transfer|call me|my number|contact me directly|direct discount)', re.I)

def regex_score(text):
    # The caller (Java PiiRedactor, SEC-024) masks contact data to tokens BEFORE sending, so the
    # original phone/email/app values never arrive. Match both the raw patterns (defence in depth,
    # e.g. when redaction is off) AND the redaction tokens [phone]/[email]/[app] so a redacted
    # contact message still keeps its deterministic contact signal. Off-platform phrases are flagged
    # but not masked upstream, so they still match as text.
    hits = []
    if PHONE.search(text) or '[phone]' in text: hits.append('phone')
    if EMAIL.search(text) or '[email]' in text: hits.append('email')
    if OFFPLATFORM.search(text) or '[app]' in text: hits.append('off_platform')
    if hits:
        return 0.95, hits
    return 0.0, hits

app = FastAPI()

class In(BaseModel):
    text: str
    contentType: str = 'MESSAGE'

@app.post('/score')
def score(inp: In):
    seq = pad_sequences(tok.texts_to_sequences([clean(inp.text)]), maxlen=MAXLEN,
                        padding='post', truncating='post')
    model_p = float(model.predict(seq, verbose=0).ravel()[0])
    rscore, hits = regex_score(inp.text)
    final = max(model_p, rscore)
    level = 'HIGH_RISK' if final >= cfg['high_risk'] else ('FLAG' if final >= cfg['flag'] else 'SAFE')
    category = 'OFF_PLATFORM' if hits else ('FLAG' if final >= cfg['flag'] else 'SAFE')
    return {'score': round(final, 4), 'riskLevel': level, 'category': category,
            'signals': {'modelScore': round(model_p, 4), 'regexScore': rscore, 'regexHits': hits},
            'model': 'cnn-v1+regex'}

@app.get('/health')
def health():
    return {'status': 'ok'}
