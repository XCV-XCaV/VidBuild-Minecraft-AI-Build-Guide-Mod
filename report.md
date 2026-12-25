# VidBuild 1.6 · Duo Survival House

The guide contains **834 tracked positions**. Two unsupported wall detections moved to the uncertain view. The tracker recovered a spruce floor plank from the uncertain list at frame 2,469 and a missing front post block at frame 3,562. All 832 other positions kept their materials. There are 279 uncertain candidates.

## How to check a build

Use `/vidbuild load` and `/vidbuild review`. Aim at a transparent ghost and use `/vidbuild inspect`. The first number in the match count includes only color matches. The second counts tested patches, including frames when the site was empty. A low ratio alone does not establish a wrong block. Use `/vidbuild at 118.70` and `/vidbuild at 118.74` to step across the front post transition. Use `/vidbuild tracked` to restore the complete timeline.

## Frame history

The initial camera and shape search still uses sampled frames. A local vision pass then decodes every source frame in presentation order at 426 × 240, keeping the original timestamps. It compares compact color, edge and brightness patterns with every earlier frame. A repeated view only influences timing when the block can be sampled along the same aligned camera path. The pass checks sustained evidence before and after a change and looks for earlier appearances. It does not call the language model once per frame.

| Measurement | Result |
|---|---:|
| Original frames decoded | 4,040 |
| Earlier frame comparisons | 8,158,780 |
| Projected image patches tested | 293,372 |
| Positions reviewed, including two set aside | 836 |
| Tracked positions with a visible transition | 576 |
| Tracked positions without a verified time | 258 |
| Proposed times adjusted by 1–3 frames | 212 |
| Additional support from later aligned views | 21 |

The timeline uses zero-based source frames and microsecond timestamps for measured transitions. Playback uses the existing 30 Hz grid. An empty source frame means the exact transition was not established. Timing changes are estimates. A cut may expose many blocks at once.

## Verification

The tests used the same MP4 and reused its earlier local AI layout and material labels. The entire tracker ran again from the video, and a second run of the history stage reproduced the same output. No manual block edits were applied. In a fresh Minecraft 26.4.1 Creative world I tested loading the release, reviewing evidence, seeking, the translucent models, layers, and detecting and correcting a backward stair. The isolated copy excluded Dynamic FPS to avoid background throttling.

| Hand-checked section | 1.5 | 1.6 |
|---|---:|---:|
| Lower walls | 208/328 and 2 extras | 208/328 and 0 extras |
| Upper deck | 143/156 | 144/156 |
| Front posts and beams | 25/26 | 26/26 |
| Left gable stair trim | 14/14 | 14/14 |
| Right inner roof and eave | 39/44 | 39/44 |
| Shutters and lanterns | 7/10 | 7/10 |

These checks cover selected positions and material families on one tutorial. They do not verify every orientation or the original construction order. There are still missing walls, roof faces and decorations. The estimate view contains inferred geometry.

Synthetic tests covered 60 variable-rate frames with 1,770 comparisons, a distant repeated view, known transition timing, a one-frame flash, obstruction, dropout, temporary placement and removal, camera ambiguity, and a raised floor. Pair comparisons grow quadratically with video length. The native pass handles up to 216,000 decoded frames within the existing 30-minute limit. If native decoding fails, the initial timeline remains available and the mod reports the missing review. A measured grid is required for tracked placements.

JAR SHA-256 `90361a3b82ccf94ab1909ff19fbca509ec7f41772f6983b961b4cf1a7cb05d4e`

Blueprint SHA-256 `8549e6481ddc216a678ed4dda6fb6073345bdb5e029642fe05a3a6cb3adbf1a2`
