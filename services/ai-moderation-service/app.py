import os
import threading
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field
import tensorflow as tf, json, re
from tensorflow.keras.preprocessing.text import tokenizer_from_json
from tensorflow.keras.preprocessing.sequence import pad_sequences

# Inference only: load the artifacts produced by the Kaggle training notebook.
# Training lives ONLY in the notebook (docs/ai-004); this service never trains.
#
# Artifacts are SAFE to load without executing untrusted code: the model is a Keras
# file and the tokenizer is JSON (tokenizer_from_json) — NOT a pickle, so loading it
# cannot run arbitrary code. Only deploy trusted, checksum-verified artifacts for the
# model_version recorded in thresholds.json (see README "Versioned artifact handover").
model = tf.keras.models.load_model('moderation_cnn.keras')
with open('tokenizer.json') as f:
    tok = tokenizer_from_json(f.read())
cfg = json.load(open('thresholds.json'))
MAXLEN = cfg['maxlen']

# Versioned id of the actual distributed artifact (from thresholds.json), plus the
# "+regex" suffix to flag that the deterministic contact-sharing layer is also applied.
MODEL_VERSION = cfg.get('model_version', 'ai-004-cnn-unversioned')
MODEL_ID = f'{MODEL_VERSION}+regex'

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

MAX_TEXT_LENGTH = 4000
MAX_CONCURRENT_INFERENCE = int(os.getenv('MAX_CONCURRENT_INFERENCE', '4'))
_inference_semaphore = threading.BoundedSemaphore(MAX_CONCURRENT_INFERENCE)


class In(BaseModel):
    text: str = Field(..., min_length=1, max_length=MAX_TEXT_LENGTH)
    contentType: str = Field(default='MESSAGE', max_length=64)


@app.post('/score')
def score(inp: In):
    if not _inference_semaphore.acquire(blocking=False):
        raise HTTPException(status_code=503, detail='Inference capacity exceeded; try again later.')
    try:
        seq = pad_sequences(tok.texts_to_sequences([clean(inp.text)]), maxlen=MAXLEN,
                            padding='post', truncating='post')
        model_p = float(model.predict(seq, verbose=0).ravel()[0])
    finally:
        _inference_semaphore.release()
    rscore, hits = regex_score(inp.text)
    final = max(model_p, rscore)
    level = 'HIGH_RISK' if final >= cfg['high_risk'] else ('FLAG' if final >= cfg['flag'] else 'SAFE')
    category = 'OFF_PLATFORM' if hits else ('FLAG' if final >= cfg['flag'] else 'SAFE')
    return {'score': round(final, 4), 'riskLevel': level, 'category': category,
            'signals': {'modelScore': round(model_p, 4), 'regexScore': rscore, 'regexHits': hits},
            'model': MODEL_ID}

@app.get('/health')
def health():
    return {'status': 'ok'}
