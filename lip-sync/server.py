"""Private ASTRA lip-sync adapter for the two approved character videos.

The server never accepts a caller-supplied face video. The speaker value selects
one fixed source clip from this repository, preventing ASTRA/MANOJ identity swaps.
Run on a machine with MuseTalk 1.5, its model weights, CUDA and FFmpeg installed.
"""
from __future__ import annotations

import os
import re
import shutil
import subprocess
import tempfile
import threading
import uuid
from pathlib import Path
from typing import Annotated

import yaml
from fastapi import FastAPI, File, Header, HTTPException, UploadFile
from fastapi.responses import FileResponse

ROOT = Path(__file__).resolve().parents[1]
MUSE_DIR = Path(os.getenv("MUSETALK_DIR", ROOT / "third_party" / "MuseTalk")).resolve()
RESULT_ROOT = Path(os.getenv("ASTRA_LIPSYNC_RESULTS", ROOT / "lip-sync" / "results")).resolve()
TOKEN = os.getenv("ASTRA_LIPSYNC_TOKEN", "")
MAX_AUDIO_BYTES = int(os.getenv("ASTRA_LIPSYNC_MAX_AUDIO_BYTES", str(25 * 1024 * 1024)))
TIMEOUT_SECONDS = int(os.getenv("ASTRA_LIPSYNC_TIMEOUT_SECONDS", "900"))
GPU_ID = os.getenv("ASTRA_LIPSYNC_GPU_ID", "0")

CHARACTERS = {
    "ASTRA": ROOT / "app" / "src" / "main" / "assets" / "astra_talking.mp4",
    "MANOJ": ROOT / "app" / "src" / "main" / "assets" / "Manoj.mp4",
}

app = FastAPI(title="ASTRA Character Lip-Sync", version="1.0.0")
inference_lock = threading.Lock()


def _require_auth(authorization: str | None) -> None:
    if not TOKEN:
        raise HTTPException(503, "Lip-sync service is not configured with ASTRA_LIPSYNC_TOKEN.")
    if authorization != f"Bearer {TOKEN}":
        raise HTTPException(401, "Invalid lip-sync service token.")


def _model_paths() -> tuple[Path, Path, Path]:
    unet = Path(os.getenv("MUSETALK_UNET", MUSE_DIR / "models/musetalkV15/unet.pth"))
    unet_config = Path(os.getenv("MUSETALK_UNET_CONFIG", MUSE_DIR / "models/musetalkV15/musetalk.json"))
    whisper = Path(os.getenv("MUSETALK_WHISPER", MUSE_DIR / "models/whisper"))
    missing = [str(p) for p in (unet, unet_config, whisper) if not p.exists()]
    if missing:
        raise HTTPException(503, "MuseTalk model files are missing: " + ", ".join(missing))
    if not (MUSE_DIR / "scripts/inference.py").is_file():
        raise HTTPException(503, f"MuseTalk repository not found at {MUSE_DIR}")
    return unet, unet_config, whisper


@app.get("/health")
def health():
    return {
        "service": "ASTRA character lip-sync",
        "status": "ready" if TOKEN else "needs_configuration",
        "characters": ["ASTRA", "MANOJ"],
        "engine": "MuseTalk 1.5",
        "paid_api_required": False,
    }


@app.post("/v1/lipsync")
def create_lipsync(
    speaker: Annotated[str, Header(alias="X-ASTRA-Speaker")],
    audio: Annotated[UploadFile, File()],
    authorization: Annotated[str | None, Header()] = None,
):
    _require_auth(authorization)
    character = speaker.strip().upper()
    if character not in CHARACTERS:
        raise HTTPException(400, "X-ASTRA-Speaker must be ASTRA or MANOJ.")

    source_video = CHARACTERS[character]
    if not source_video.is_file():
        raise HTTPException(503, f"The original {character} source video is missing.")

    suffix = Path(audio.filename or "speech.wav").suffix.lower()
    if suffix not in {".wav", ".mp3", ".m4a", ".flac", ".ogg"}:
        raise HTTPException(415, "Upload a supported audio file (WAV, MP3, M4A, FLAC or OGG).")

    unet, unet_config, whisper = _model_paths()
    RESULT_ROOT.mkdir(parents=True, exist_ok=True)
    job_id = uuid.uuid4().hex
    job_dir = RESULT_ROOT / job_id
    job_dir.mkdir(parents=True, exist_ok=False)

    try:
        audio_path = job_dir / f"speech{suffix}"
        size = 0
        with audio_path.open("wb") as target:
            while chunk := audio.file.read(1024 * 1024):
                size += len(chunk)
                if size > MAX_AUDIO_BYTES:
                    raise HTTPException(413, "Audio file is too large.")
                target.write(chunk)
        if size == 0:
            raise HTTPException(400, "Audio file is empty.")

        # Copy the fixed, character-specific original clip under a unique name.
        video_path = job_dir / f"{character.lower()}_source.mp4"
        shutil.copyfile(source_video, video_path)
        output_name = f"{character.lower()}_{job_id}.mp4"
        config_path = job_dir / "inference.yaml"
        config_path.write_text(
            yaml.safe_dump({
                "task_0": {
                    "video_path": str(video_path),
                    "audio_path": str(audio_path),
                    "result_name": output_name,
                }
            }),
            encoding="utf-8",
        )

        output_dir = job_dir / "results"
        command = [
            os.getenv("PYTHON", "python"), "-m", "scripts.inference",
            "--inference_config", str(config_path),
            "--result_dir", str(output_dir),
            "--unet_model_path", str(unet),
            "--unet_config", str(unet_config),
            "--whisper_dir", str(whisper),
            "--version", "v15",
            "--gpu_id", GPU_ID,
            "--output_vid_name", output_name,
        ]
        if os.getenv("ASTRA_LIPSYNC_FLOAT16", "true").lower() == "true":
            command.append("--use_float16")

        with inference_lock:
            try:
                completed = subprocess.run(
                    command,
                    cwd=MUSE_DIR,
                    capture_output=True,
                    text=True,
                    timeout=TIMEOUT_SECONDS,
                    check=False,
                )
            except subprocess.TimeoutExpired as exc:
                raise HTTPException(504, "Lip-sync generation timed out.") from exc

        generated = output_dir / "v15" / output_name
        if completed.returncode != 0 or not generated.is_file():
            detail = (completed.stderr or completed.stdout or "MuseTalk failed")[-2500:]
            raise HTTPException(500, f"Lip-sync generation failed: {detail}")

        # Keep only the finished MP4 until the client has downloaded it.
        return FileResponse(
            generated,
            media_type="video/mp4",
            filename=f"{character.lower()}_lipsynced.mp4",
            headers={
                "X-ASTRA-Speaker": character,
                "X-ASTRA-Job-ID": job_id,
                "Cache-Control": "no-store",
            },
            background=None,
        )
    except Exception:
        # Do not leave partial uploads/results behind on failed requests.
        shutil.rmtree(job_dir, ignore_errors=True)
        raise
    finally:
        audio.file.close()
