import numpy as np
import requests

from . import config


class OllamaError(RuntimeError):
    pass


def _post(path: str, payload: dict, timeout: float = 600) -> dict:
    url = config.OLLAMA_URL + path
    try:
        r = requests.post(url, json=payload, timeout=timeout)
    except requests.ConnectionError as e:
        raise OllamaError(f"Can't reach Ollama at {config.OLLAMA_URL}: is Ollama running? (ollama serve)") from e
    if r.status_code == 404 or (not r.ok and "not found" in r.text):
        raise OllamaError(f"Ollama model '{payload['model']}' is missing: run `ollama pull {payload['model']}`")
    if not r.ok:
        raise OllamaError(f"Ollama {path} failed ({r.status_code}): {r.text[:300]}")
    return r.json()


def _get(path: str) -> dict:
    try:
        r = requests.get(config.OLLAMA_URL + path, timeout=30)
    except requests.ConnectionError as e:
        raise OllamaError(f"Can't reach Ollama at {config.OLLAMA_URL}: is Ollama running? (ollama serve)") from e
    r.raise_for_status()
    return r.json()


def check_models(models: list[str]) -> None:
    names = {m["name"] for m in _get("/api/tags").get("models", [])}
    for m in models:
        if m not in names and (":" in m or f"{m}:latest" not in names):
            raise OllamaError(f"Ollama model '{m}' is missing: run `ollama pull {m}`")


def unload(model: str) -> None:
    _post("/api/generate", {"model": model, "keep_alive": 0})


def embed(texts: list[str], model: str = config.EMBED_MODEL, batch: int = 64) -> np.ndarray:
    chunks = []
    for i in range(0, len(texts), batch):
        payload = {"model": model, "input": texts[i:i + batch]}
        # Unload after the last batch only (so the LLM gets the GPU); unloading every batch reloads the model each time.
        if i + batch >= len(texts):
            payload["keep_alive"] = 0
        resp = _post("/api/embed", payload)
        chunks.append(np.asarray(resp["embeddings"], dtype=np.float32))
    return np.vstack(chunks)


def chat_json(model: str, system: str, user: str, schema: dict) -> str:
    payload = {
        "model": model,
        "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}],
        "format": schema,
        "stream": False,
        "options": {"temperature": 0},
    }
    if model.startswith("qwen3"):
        payload["think"] = False
    return _post("/api/chat", payload)["message"]["content"]
