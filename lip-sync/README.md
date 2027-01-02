# ASTRA audio-driven lip-sync

This module is for **ASTRA only**. The service accepts speech audio and always uses the fixed ASTRA source video:

`app/src/main/assets/astra_talking.mp4`

The caller cannot upload or select another face video.

## First test: Google Colab (free GPU when available)

Open the [ASTRA MuseTalk 1.5 Colab notebook](https://colab.research.google.com/github/Manojsgh91/ASTRA-AI-Assistant/blob/main/lip-sync/ASTRA_LipSync_MuseTalk_Test.ipynb).

1. In Colab, choose **Runtime → Change runtime type → T4 GPU** if a free GPU is offered.
2. Run the cells from top to bottom. Initial setup downloads the official MuseTalk code, dependencies and several GB of model weights.
3. When prompted, upload ASTRA's original talking video and a short speech recording (WAV is recommended).
4. The final cell previews and downloads the generated MP4.

Free GPU availability is not guaranteed. Colab sessions can disconnect and this notebook is for a temporary test, not a permanent always-on service. Do not upload private speech or face media unless you are comfortable processing it in that temporary cloud session.

## Engine and licensing

- Engine: official [MuseTalk 1.5](https://github.com/TMElyralab/MuseTalk).
- The upstream project recommends Python 3.10 and documents PyTorch/CUDA, MMLab packages and model weights.
- MuseTalk code is MIT-licensed. Review model-weight and third-party dependency notices before redistribution or monetised use; the upstream project flags an HDTF dataset permission question for commercial use.
- No paid lip-sync API is used or required for this test.

## Optional private API adapter

The FastAPI adapter in `server.py` is intended for a Linux machine with CUDA, FFmpeg, MuseTalk source and model weights already installed. It accepts only `X-ASTRA-Speaker: ASTRA` and a bearer token.

Install adapter dependencies:

```bash
python -m pip install -r lip-sync/requirements.txt
export ASTRA_LIPSYNC_TOKEN='use-a-long-random-secret'
export MUSETALK_DIR="$PWD/third_party/MuseTalk"
uvicorn server:app --app-dir lip-sync --host 0.0.0.0 --port 8765
```

Health check: `GET /health`

Generate a clip:

```bash
curl -X POST http://localhost:8765/v1/lipsync \
  -H "Authorization: Bearer $ASTRA_LIPSYNC_TOKEN" \
  -H "X-ASTRA-Speaker: ASTRA" \
  -F "audio=@speech.wav" \
  --output astra_lipsynced.mp4
```

## Android status

The Android app currently has a fallback video/TTS presentation. That is not true audio-driven lip-sync. The Colab notebook tests the model independently; connecting a temporary Colab session to the Android app through a secure API tunnel is a separate integration step. Do not treat lip-sync as active in the app until that end-to-end test succeeds.

## Privacy and security

Use only media and voices you own or have permission to animate. Keep API tokens secret, use HTTPS outside a private network, limit uploads and processing time, and delete temporary media when no longer needed.
