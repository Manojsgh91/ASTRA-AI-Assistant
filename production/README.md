# ASTRA 3D story production

## Run from Android
1. In ASTRA Video Creator, generate and review the numbered storyboard.
2. Tap **Save script to phone**.
3. Generate the voice-over and save the WAV.
4. Tap **Create animated 3D video (free Colab)**.
5. In Colab, run the cells in order; upload the saved storyboard text and voice-over audio when prompted.
6. Preview the MP4 and download it.

Notebook: [ASTRA 3D Story Video Renderer](https://colab.research.google.com/github/Manojsgh91/ASTRA-AI-Assistant/blob/main/production/ASTRA_3D_Story_Video_Renderer.ipynb)

## Implemented in this production stage
- Reads ASTRA's numbered scene plan, durations, location, action, props, camera and animation notes.
- Extracts character names from the character bible / scene character lists and builds up to four separate, consistently named stylised 3D characters.
- Builds articulated torso/head/arm/leg assemblies with simple keyframed movement and stable costume colours.
- Selects basic procedural scenery presets from scene location keywords (forest, castle/city, desert, water and general fantasy landscapes).
- Adds simple story props based on storyboard descriptions (for example swords/staffs and treasure chests).
- Adds per-scene camera movement, scene titles, action captions and timeline markers.
- Creates a quiet original procedural ambience bed and basic action-triggered sound accents, then mixes these under the narration.
- Adds amplitude-reactive mouth opening during narration. This is only a rough audio-reactive mouth movement, not phoneme/viseme-accurate lip-sync.
- Automatically chooses portrait 9:16 or landscape 16:9 from the storyboard's visual-style instructions.
- Exports an MP4 using open-source Blender and FFmpeg; no paid API key is required.

## Important limitations
This is a procedural 3D preview renderer, not a text-to-3D generative model or a finished animation studio. Character bodies are stylised primitive-based models; it does not yet generate bespoke realistic meshes, detailed clothing/hair, high-quality textures, unique facial identity, complex skeleton rigs, natural acting, or accurate speech visemes. Environment presets and props are keyword-driven rather than AI-generated from every scene prompt. The ambience and sound accents are procedural placeholders, not a professionally composed soundtrack or a full library of scene-specific effects.

The existing MuseTalk experiment in `lip-sync/` is still separate. It is not yet automatically connected to the procedural 3D renderer, and stylised 3D faces may not be suitable input for its face-tracking model. Free Colab GPU availability is not guaranteed; Blender CPU rendering can be slow. Inspect every MP4 before publishing.

## Rendering defaults
- 1280×720 landscape or 720×1280 portrait, 24 fps.
- Up to 30 storyboard scenes and up to four named characters per render.
- Longer projects may take a long time on a free Colab runtime.
