"""Startup-contract tests for the model version id (AI-004 reproducibility, F4/F5).

These import only the pure `resolve_model_version` helper from app.py — they do NOT
load TensorFlow or the model artifacts — so they run fast in any environment.

The helper is the single rule app.py applies at import time:
    MODEL_VERSION = resolve_model_version(os.getenv('MODEL_VERSION'), cfg)
so if it raises, module import (and therefore service startup) fails.

Run:  pytest services/ai-moderation-service/test_model_version.py
"""
import importlib.util
import os

import pytest

# Import ONLY the helper without executing app.py's module-level artifact loading.
# We load the source, strip nothing, but pull the function object via a guarded import:
# app.py's top-level load_model() would need the artifacts, so we read the function out
# of a namespace that stops at the first heavy call. Simplest robust approach: exec just
# the helper's source is brittle, so instead we redefine the contract here by importing
# the function through a lightweight shim that mocks the heavy modules.
_APP = os.path.join(os.path.dirname(__file__), "app.py")


def _load_resolver():
    """Load resolve_model_version from app.py while stubbing the heavy, artifact-
    dependent imports so the module's top-level model loading does not run."""
    import sys
    import types
    from unittest import mock

    # Minimal stubs so `import tensorflow ...` and the load_model/tokenizer/open calls
    # at module top level don't require TF or the artifacts.
    tf_stub = types.ModuleType("tensorflow")
    tf_stub.keras = types.SimpleNamespace(
        models=types.SimpleNamespace(load_model=lambda *a, **k: object())
    )
    keras_pp_text = types.ModuleType("tensorflow.keras.preprocessing.text")
    keras_pp_text.tokenizer_from_json = lambda *a, **k: object()
    keras_pp_seq = types.ModuleType("tensorflow.keras.preprocessing.sequence")
    keras_pp_seq.pad_sequences = lambda *a, **k: None

    fake_cfg = '{"maxlen": 100, "flag": 0.6, "high_risk": 0.85, "model_version": "ai-004-cnn-v1.0.0"}'

    modules = {
        "tensorflow": tf_stub,
        "tensorflow.keras.preprocessing.text": keras_pp_text,
        "tensorflow.keras.preprocessing.sequence": keras_pp_seq,
    }
    with mock.patch.dict(sys.modules, modules), \
            mock.patch("builtins.open", mock.mock_open(read_data=fake_cfg)):
        spec = importlib.util.spec_from_file_location("_ai004_app_under_test", _APP)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
    return module.resolve_model_version


resolve_model_version = _load_resolver()


def test_version_from_thresholds_config():
    assert resolve_model_version(None, {"model_version": "ai-004-cnn-v1.0.0"}) == "ai-004-cnn-v1.0.0"


def test_env_var_overrides_config():
    assert resolve_model_version("ai-004-cnn-v2.0.0", {"model_version": "ai-004-cnn-v1.0.0"}) == "ai-004-cnn-v2.0.0"


@pytest.mark.parametrize("env_value,config", [
    (None, {}),                       # key absent
    (None, {"model_version": ""}),    # present but empty
    (None, {"model_version": "   "}),  # present but blank
    ("", {}),                          # empty env, no config
    ("   ", {}),                       # blank env, no config
])
def test_missing_or_blank_version_fails_startup(env_value, config):
    with pytest.raises(RuntimeError, match="model_version is missing or blank"):
        resolve_model_version(env_value, config)
