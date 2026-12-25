# V!dBuild (Minecraft Ai build guide mod)

**VidBuild 1.7.0** turns a local Minecraft build tutorial into a translucent, block-by-block guide. Scrub to a moment in the tutorial, isolate a layer, or inspect the video evidence behind a ghost block.

## Install

1. Prepare a Minecraft Java **26.4.1** client profile with Java 25, Fabric Loader 0.20.1 or newer and Fabric API 0.170.0 or newer for this Minecraft version.
2. [Download VidBuild 1.7.0](https://github.com/XCV-XCaV/VidBuild-Minecraft-AI-Build-Guide-Mod/releases/download/v1.7.0/VidBuild-1.7.0%2B26.4.1.jar) and place the JAR in the profile's `mods` folder. Move older VidBuild JARs out of that folder first.
3. Launch Minecraft and select **Set up AI**. On Windows x64, VidBuild finds existing tools and downloads anything missing. Wait until the screen says **Local AI is ready**, or leave setup running in the background.
4. Join a world and run `/vidbuild import`. Use `/vidbuild demo` to try the renderer without importing a video.

## First launch

**Skip for now** leaves the demo and saved guides available offline. Run `/vidbuild setup` in a world to reopen the prompt, check progress or retry. Keep Minecraft open during installation. The profile remembers the choice in `config/vidbuild/ai-choice-v1.txt`.

Allow about **6 GB of downloads and 8 GB of free space** for a fresh setup. Existing tools and models reduce that amount. Your video stays on your computer. The installer contacts GitHub for missing programs and asks the local Ollama server to pull the model from its registry.

| Component | How VidBuild sets it up |
|---|---|
| FFmpeg and FFprobe | Finds both on PATH or downloads the [Gyan Windows essentials build](https://github.com/GyanD/codexffmpeg/releases/tag/9.1). |
| Ollama | Reuses a running local server or starts a local process. If needed, downloads [Ollama 0.40.26 for Windows x64](https://github.com/ollama/ollama/releases/tag/v0.40.26). |
| Gemma 3 4B | Checks for [the vision model](https://ollama.com/library/gemma3:4b), pulls it when missing, then verifies vision support. |

Portable downloads are checked against pinned SHA-256 values before extraction to `%USERPROFILE%\.vidbuild\tools`. VidBuild leaves system PATH unchanged. Ollama manages its own model cache. On other platforms, install Ollama, FFmpeg and FFprobe on PATH first. Automatic tool downloads are available on Windows x64 only.

If setup fails, check disk space and network access, then choose **Retry**. If an existing server lacks vision support, update Ollama and run `/vidbuild setup` again. For technical details see the [setup tests](setup-1.7.md) and the [tracking report](report.md).

## In game

Use `/vidbuild review` after loading a tracked timeline from version 1.6 or later. To add frame history to an older guide, import the original video again with the current version.

Use /vidbuild import or put the video at config/vidbuild/input.mp4 and use /vidbuild inbox. Back up last.json before importing another build. The included detail.json can be copied to config/vidbuild/last.json to replay the measured example. Stand on level ground and face the site, then use /vidbuild load. The guide is placed five blocks ahead. Use /vidbuild here to re-anchor, /vidbuild rotate or /vidbuild move X Y Z to adjust it.

- /vidbuild tracked shows the full measured timeline. /vidbuild at 107 seeks to a second.
- /vidbuild layer 6 isolates the first row above the deck. /vidbuild all restores the full height.
- /vidbuild blocks and /vidbuild opacity 55 show translucent models. /vidbuild inspect checks the ghost under the cursor.
- /vidbuild uncertain separates weak candidates. /vidbuild estimate switches to a separate generated layout, which can differ from the measurements.

The model helps classify materials. Geometry is measured using visual cues and block-grid assumptions. The upper pass needs a detected raised deck, a lower connecting section, visible lamps, and sufficiently clear front or oblique views. The roof test assumes a stepped gable. Upper material and orientation proposals depend on the geometry and palette. Fast cuts, hidden faces, shadows and different designs may yield gaps or incorrect blocks. See report.md for the tested scope.

## Reproduce on this Windows setup

The scripts look for ModrinthApp under APPDATA and the Fabulously Optimized profile. The first compile retrieves ECJ 3.44 from Maven Central and checks the digest. Use Python 3 with assertions enabled. Run in the extracted folder.

```
python compile.py
python compile.py regression
python compile.py verify detail.json verify.csv
python score.py detail.json
python score_floor.py detail.json
python score_upper.py detail.json
python launch.py
```

The launch harness creates a temporary Creative world with a test-only helper. It copies profile mods except Dynamic FPS and installed VidBuild versions. It uses the newly compiled JAR. Check `current.txt` for the test directory, logs and screenshots. The default run skips setup and replays the saved example.

To run a fresh analysis, set `DUOVIDEO` to the local tutorial path and run `python launch.py scan setup`. The **setup** flag accepts the prompt in the isolated client and can download tools and model files to your user account. To retrack a local copy with the example's layout and material choices, use `python compile.py track input.mp4 detail.json new.json`. The video-specific test expectations, harness and original tutorial are excluded from the mod.
