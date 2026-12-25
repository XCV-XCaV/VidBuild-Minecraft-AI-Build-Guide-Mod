# VidBuild 1.7.0 setup and in-game tests

VidBuild 1.7 adds first-launch setup for local video analysis. The tracker and its accuracy limits carry over from 1.6.

## First launch on Windows x64

Choose **Set up AI** in Minecraft. VidBuild checks for FFmpeg, FFprobe, Ollama and Gemma 3 4B vision support. It downloads missing programs into the user's `.vidbuild/tools` folder, checks each archive against a pinned SHA-256 value and asks Ollama for the model if needed. Allow about 6 GB of downloads and 8 GB of free space for a fresh installation.

**Skip for now** lets you load a saved guide. Run `/vidbuild setup` in a world to start setup later or retry. On other platforms, install the programs manually.

## Setup checks

- Downloaded and verified the Windows FFmpeg 9.1 and Ollama 0.40.26 portable archives in isolated directories. A second check reused the installed programs.
- Started an isolated Ollama server with the model manifest missing. Ollama retrieved the manifest and missing metadata, and VidBuild confirmed vision support and reuse. The two large model layers were already cached. A complete multi-gigabyte model download from an empty cache remains untested.
- Automated checks covered consent, progress, retry after failure, invalid checksums, unsafe archive paths and a model without vision support.

## Minecraft checks

Both runs used temporary Creative worlds with Minecraft Java 26.4.1, Java 25, Fabric Loader 0.20.1, Fabric API 0.170.0 and the Fabulously Optimized mod set with Dynamic FPS omitted for background testing.

1. **Set up AI** reached **Local AI is ready** with the local tools and model already available. The client imported the original Duo Survival House tutorial through `/vidbuild inbox`. The guide was saved without manual edits.
2. Closing the prompt via the **Skip for now** handler allowed the second client to load that guide. The in-world `/vidbuild setup` command reopened setup.

The game rendered translucent block models. The test exercised layer selection, wireframes, opacity, rotation, moving the guide, timeline playback, evidence inspection and the estimate view. A stair facing the wrong direction produced one mismatch. Correcting its direction cleared the mismatch.

## Tracking results

The import decoded 4,040 source frames and compared 8,158,780 pairs. The saved guide matched the 1.6 example after JSON parsing.

| Measurement | Count |
|---|---:|
| Tracked positions | 834 |
| Visible placement transitions | 576 |
| Tracked positions without verified timing | 258 |
| Separate uncertain candidates | 279 |

Use `/vidbuild tracked` for the measured guide and `/vidbuild uncertain` to review weak candidates. The fuller `/vidbuild estimate` includes inferred geometry. Some upper walls, roof faces and decorations are missing. The [tracking report](https://github.com/XCV-XCaV/VidBuild-Minecraft-AI-Build-Guide-Mod/blob/v1.7.0/report.md) covers the checks on individual parts of the house.

Tested JAR SHA-256 `30dcb2b960c205fb80217c9551dc22c7e0bbd31b2943f879630f874b7a70feae`
