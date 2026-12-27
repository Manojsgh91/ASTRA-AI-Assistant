# ASTRA character-aware audio lip-sync

This module adds an audio-driven lip-sync service for ASTRA and MANOJ. It uses
the original videos already stored in the Android app and selects the source
video from a strict speaker allow-list:

| Speaker header | Fixed source video |
| --- | --- |
| `ASTRA` | `app/src/main/assets/astra_talking.mp4` |
| `MANOJ` | `app/src/main/assets/Manoj.mp4` |

The caller uploads only speech audio. It cannot upload or substitute a face
video, so a MANOJ speech request cannot accidentally animate ASTRA's source
clip (or the reverse). MuseTalk generates a new MP4 with the uploaded speech
audio muxed into the result.

## Engine and cost

- Engine: official [MuseTalk 1.5](https://github.com/TMElyralab/MuseTalk).
- MuseTalk's code is MIT-licensed. Review its model-weight and third-party
  dependency notices before redistribution or monetised use; the official
  repository flags an HDTF dataset permission question for commercial use.
- No paid lip-sync API is used or required by this adapter.
- GitHub stores the code; it does **not** provide a free always-on GPU. MuseTalk
  needs FFmpeg, Python dependencies, model weights and a CUDA-capable NVIDIA
  GPU for practical performance. The upstream project reports 30+ FPS on a
  Tesla V100; even its demo reports several minutes for a short clip on an
  RTX 3050 Ti laptop GPU. Free notebook GPU access is not guaranteed.
- This is an optional inference service, not a claim that lip-sync already runs
  on the Android phone or on GitHub Actions.

## 1. Prepare the inference machine

Use a Linux machine with an NVIDIA CUDA GPU. Follow the official MuseTalk
installation guide for its exact PyTorch/CUDA, MMLab and FFmpeg dependencies:

https://github.com/TMElyralab/MuseTalk#installation

Clone the official repository:
```bash
mkdir -p third_party
git clone https://github.com/TMElyralab/MuseTalk.git third_party/MuseTalk
```

Install the official MuseTalk requirements and download its model weights using
the official instructions. Do not commit model weights, API tokens, generated
videos or personal media to GitHub.

Install this adapter's small API dependencies:
```bash
python -m pip install -r lip-sync/requirements.txt
```

Set a private service token and the MuseTalk path:
```bash
export ASTRA_LIPSYNC_TOKEN='use-a-long-random-secret'
export MUSETALK_DIR="$PWD/third_party/MuseTalk"
uvicorn lip-sync.server:app --host 0.0.0.0 --port 8765
```

Python module names cannot contain a hyphen, so start it from the repository
root using:
```bash
uvicorn server:app --app-dir lip-sync --host 0.0.0.0 --port 8765
```

## 2. Generate a character-matched clip

Health check:
```bash
curl http://localhost:8765/health
```

Generate ASTRA:
```bash
curl -X POST http://localhost:8765/v1/lipsync \
  -H "Authorization: Bearer $ASTRA_LIPSYNC_TOKEN" \
  -H "X-ASTRA-Speaker: ASTRA" \
  -F "audio=@speech.wav" \
  --output astra_lipsynced.mp4
```

Generate MANOJ by changing only the speaker header:
```bash
curl -X POST http://localhost:8765/v1/lipsync \
  -H "Authorization: Bearer $ASTRA_LIPSYNC_TOKEN" \
  -H "X-ASTRA-Speaker: MANOJ" \
  -F "audio=@speech.wav" \
  --output manoj_lipsynced.mp4
```

The API returns MP4 video with the supplied audio. The source face video is
selected server-side from the speaker identity; the request never chooses a
video path.

## 3. Android integration status

The Android app currently plays the original muted character clips while
Android TTS speaks. That is playback synchronisation, **not** true audio-driven
lip-sync. This service is the first backend component for true lip-sync. The
next integration step is to have Android synthesise the exact reply to an
audio file, send that file with the selected speaker, download the returned
MP4, and play the generated MP4 (including its embedded audio) instead of
playing TTS separately. Until that client step and a GPU service are configured,
the app continues using its existing fallback videos.

## Security and privacy

- Keep `ASTRA_LIPSYNC_TOKEN` secret and use HTTPS when the service is accessed
  outside a private network.
- Do not expose this development server directly to the public internet without
  TLS, rate limits, authentication, upload limits and request logging controls.
- Uploaded speech audio and generated videos are temporary job files. Review
  retention and deletion requirements before production deployment.
- Only use face videos and voices you own or have permission to animate.
