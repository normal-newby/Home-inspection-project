import gc
import os
import site
from pathlib import Path

from . import config
from .extract import Segment, Word


def _add_nvidia_dll_dirs() -> None:
    # pip's nvidia-cublas/cudnn wheels put DLLs under site-packages/nvidia/*/bin, which Windows won't search on its own.
    for sp in site.getsitepackages():
        for bin_dir in Path(sp).glob("nvidia/*/bin"):
            os.add_dll_directory(str(bin_dir))
            os.environ["PATH"] = f"{bin_dir}{os.pathsep}{os.environ['PATH']}"


def transcribe_files(paths: list[Path], language: str | None) -> dict[str, list[Segment]]:
    if os.name == "nt":
        _add_nvidia_dll_dirs()
    from faster_whisper import WhisperModel

    model = WhisperModel(config.WHISPER_MODEL, device="cuda", compute_type=config.WHISPER_COMPUTE)
    out = {}
    try:
        for path in paths:
            seg_iter, info = model.transcribe(
                str(path),
                language=language,
                initial_prompt=config.INITIAL_PROMPT,
                word_timestamps=True,
                vad_filter=True,  # skip silence, where Whisper tends to hallucinate text
            )
            out[path.name] = [
                Segment(float(s.start), float(s.end), s.text, [Word(w.word, float(w.start), float(w.end)) for w in (s.words or [])])
                for s in seg_iter
            ]
            print(f"[transcribe] {path.name}: language {info.language} (p={info.language_probability:.2f})")
    finally:
        # Whisper must leave the GPU before Ollama loads its models (6 GB card).
        del model
        gc.collect()
    return out
