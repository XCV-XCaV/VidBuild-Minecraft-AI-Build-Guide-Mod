# V!dBuild (Minecraft Ai build guide mod)

**VidBuild 1.6.0** turns a local Minecraft build tutorial into a translucent, block-by-block guide. Scrub to a moment in the tutorial, isolate a layer, or inspect the video evidence behind a ghost block.

## Install

1. Download [VidBuild 1.6.0 for Fabric 26.4.1](releases/VidBuild-1.6.0%2B26.4.1.jar) using the download button on the file page.
2. Place the JAR in the profile's `mods` folder. Move older VidBuild JARs out of that folder before starting Minecraft.
3. Launch the profile and run `/vidbuild demo` to check the renderer. See [the test report](report.md) for tracking results and known gaps.

The SHA-256 of the tested JAR is `90361a3b82ccf94ab1909ff19fbca509ec7f41772f6983b961b4cf1a7cb05d4e`.

Fabric client mod for Minecraft Java 26.4.1, Java 25, Fabric Loader 0.20.1 and Fabric API 0.170.0. Install only one VidBuild JAR. For new imports use FFmpeg and FFprobe on PATH and a local Ollama server with gemma3:4b. Saved blueprints work offline without the model.

## In game

Use /vidbuild review after loading a tracked 1.6 timeline. The native frame pass and evidence fields are described in report.md. Use python compile.py regression for all synthetic checks.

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
python compile.py history variable16.mp4
python compile.py test
python compile.py deck
python compile.py space
python compile.py fallback "test house.mp4"
python compile.py verify detail.json verify.csv
python score.py detail.json
python score_floor.py detail.json
python score_upper.py detail.json
python launch.py
```

The launch harness creates a fresh temporary Creative world with a test-only helper. It copies profile mods except Dynamic FPS and installed VidBuild versions. It uses the newly compiled JAR. Check current.txt for the test directory, logs and screenshots. To run a fresh analysis set DUOVIDEO to the local tutorial path and use python launch.py scan. For repeatability, python compile.py track input.mp4 detail.json new.json reuses the measured layout and material choices and retracks a local copy of the original MP4. Test.java and the score scripts include video-specific test expectations. They are excluded from the mod. The tutorial itself is excluded from the archive.
