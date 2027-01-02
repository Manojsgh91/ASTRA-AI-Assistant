# ASTRA 3D story production (early renderer)

## Run from Android
1. In ASTRA Video Creator, generate and review the numbered storyboard.
2. Tap **Save script to phone**.
3. Generate the voice-over and save the WAV.
4. Tap **Create animated 3D video (free Colab)**.
5. In Colab, run the cells in order; upload the saved storyboard text and voice-over audio when prompted.
6. Preview the MP4 and download it.

Notebook: [ASTRA 3D Story Video Renderer](https://colab.research.google.com/github/Manojsgh91/ASTRA-AI-Assistant/blob/main/production/ASTRA_3D_Story_Video_Renderer.ipynb)

## What it currently does
- Parses numbered ASTRA scene blocks and scene durations.
- Builds a consistent, simple stylised 3D hero from Blender primitives.
- Creates a basic 3D environment, lighting, camera movement, title/action captions and simple movement between scenes.
- Fits the scene timeline to the supplied narration length and muxes the audio into MP4.
- Uses free open-source Blender and FFmpeg; no paid API key is required.

## Important limitations (do not mistake this for a finished film studio)
This is an initial procedural 3D renderer, not a text-to-3D generative model. It currently uses one generic stylised hero rather than automatically modelling every named character from the character bible. It does not yet produce detailed skeletal acting, convincing facial expressions, phoneme-level lip-sync, generated scene-specific props/textures, cinematic-quality environments, or a fully mixed music/SFX soundtrack. The current ASTRA Android slideshow renderer remains separate; the Colab notebook is the first 3D production path.

MuseTalk lip-sync remains a separate experimental stage in `lip-sync/`. It needs a working GPU session and the source video; it is not automatically connected to this scene renderer. Do not upload media unless you have permission to process it in Colab.

## Rendering notes
- 720p landscape output, 24 fps.
- Longer stories may take a long time on free CPU runtime. Colab free GPU availability varies; Blender Eevee may or may not use the assigned GPU depending on the runtime.
- This is a preview-quality baseline. Inspect the MP4 before publishing.
