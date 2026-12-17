# Forensic Watermark Engine — Engineering Design Specification

Status: design baseline, implementation not yet started
Target branch: `fix/spatial-engine-review`
Scope: one shared embedding engine and one shared decoding core, with format adapters and a specialized PDF screenshot/crop recovery pipeline.

## 1. Threat model and exact leak path

The primary threat is a protected PDF page displayed on a device, captured as a screenshot, cropped to remove the application/screen frame so that the remaining raster resembles the PDF page, shared through WhatsApp, Facebook, or Signal, and possibly edited to weaken or remove the mark.

Protected standalone images are a separate direct embed/decode use case. They are not assumed to be screenshotted in the primary threat scenario.

Expected transformations include:
- PDF rendering and rasterization at an unknown viewer/device scale;
- page crop, translation, non-uniform resize, and possible small rotation/perspective;
- social-platform resize, recompression, chroma subsampling, and metadata removal;
- local blur, denoise, inpainting, patch replacement, or other intentional removal attempts.

No watermark can guarantee recovery after all watermark-bearing evidence has been erased. The system must return a calibrated no-match/insufficient-evidence result rather than inventing a recipient.

## 2. Non-negotiable invariants

1. Preserve the existing eight-character Base36 recipient ID format.
2. Preserve the existing ID-to-six-byte encoding and CRC-16/CCITT-FALSE frame. The inspected current engine additionally appends the first 8 bytes of SHA-256(frame), producing a 16-byte envelope before the existing FEC encoder. Preserve and document that extension and FEC framing during migration unless a separately approved protocol change is made.
3. Preserve recipient registry semantics, retired-ID behavior, recipient names, backup/restore, licensing, share/save flows, and local-only operation.
4. No Internet permission, remote API, cloud processing, telemetry, ads, or network dependency in the installed app.
5. Android 9+ compatibility and bounded memory on the LT P20 class of device.
6. Do not merge to `main`; all work remains on the isolated feature branch.
7. Do not claim screenshot/social/removal robustness from unit tests alone. Report synthetic, real-app, and handset evidence separately.
8. No visible watermark, text overlay, geometric distortion, or artifacts behind document text are acceptable.

## 3. Architecture

### 3.1 Shared core

- `ForensicMarkProtocol`: versioned framing and bit ordering. Semantic payload remains the recipient ID; the current 8-byte ID+CRC wire frame is preserved.
- `ForensicFecCodec`: explicit error-correction and interleaving layer, with documented code rate, correction capability, and erasure behavior. CRC is error detection, not authentication.
- `ForensicEmbedder`: common signal construction, keyed pattern generation, strength policy, repetition layout, and protocol version.
- `ForensicDecoder`: common synchronization hypotheses, correlation/statistical scoring, FEC decode, CRC validation, confidence calibration, and recipient-ID output.
- `ForensicTransformModel`: estimated scale, rotation, translation, crop-local coordinates, and confidence. This is a search guide, not a source of identity.
- `ForensicFormatAdapter`: converts image or PDF page content to/from a normalized raster domain without changing the protocol.

### 3.2 Separate processing paths, shared mark

- Image protection: normalize orientation/color, embed with the shared embedder, save losslessly or at the app's existing supported quality, then self-check with the shared decoder.
- Image inspection: direct decode first; optional bounded geometric recovery only when needed.
- PDF protection: render each page through one controlled page-coordinate transform; embed the same protocol; map the marked signal back to PDF page coordinates. The PDF adapter must prove that MediaBox/CropBox, page rotation, renderer scale, and PDF user-space coordinates are aligned. Do not use a full opaque RGB difference layer as a shortcut unless fidelity is experimentally proven.
- PDF inspection: render with the same normalization contract, then use the shared decoder.
- PDF screenshot/crop recovery: dedicated synchronization and candidate-search front end feeding the same decoder. It must not change the embedded protocol or weaken direct image/PDF extraction.

## 4. Signal design candidates and selection rule

The current spatial tile design modifies a very large fraction of each tile and has not demonstrated the required crop/screenshot robustness. It is not the target design.

Candidate families to evaluate:

A. DFT/Fourier-Mellin or log-polar synchronization plus a robust frequency-domain payload:
- relevant to scale/rotation estimation and arbitrary crop research;
- can support local-window detection when a sufficient marked region survives;
- must be evaluated for Android cost, small-page behavior, and visible artifacts.

B. DCT/DWT or hybrid spread-spectrum payload:
- candidate for balancing perceptual invisibility and survival under JPEG, blur, and resampling;
- coefficient bands and strength must be selected empirically, not assumed universally robust.

C. Local feature-based registration:
- candidate to recover crop position and geometric mapping before payload decoding;
- use deterministic lightweight features available or implementable offline; do not add a large ML runtime without measured benefit.
- local features may be absent in flat/text-only regions and must not be the sole synchronization mechanism.

Selection must be based on a controlled comparison using the same payload, crop coverage, image set, and attack strengths. Do not simply combine every transform. A hybrid is selected only if it improves the measured robustness/quality frontier.

## 5. Embedding geometry

The embedding plan must be defined in normalized page coordinates, not hard-coded pixel margins or fixed 256-pixel tiles.

- Use multiple spatially separated local carriers across the printable page content.
- Avoid dependence on page corners, margins, or one central square; the crop may preserve different portions.
- Each local carrier contains a synchronization component and a portion/repetition of the same coded payload.
- Distribute the payload with interleaving so a contiguous crop or local removal does not erase all adjacent copies of the same bits.
- Use content-adaptive strength and avoid low-texture/flat regions where marks are either visible or poorly detectable.
- A page with insufficient safe textured support must fail safely with a clear reason; do not force a visible mark.
- PDF text/vector content must remain intact. The final PDF mapping must be validated through independent PDF renderers.

## 6. Synchronization and intelligent extraction pipeline

The screenshot/crop front end should execute in a bounded cascade:

1. Input normalization: decode, honor EXIF where relevant, normalize luminance/chroma, preserve aspect ratio.
2. Cheap signal survey: estimate dimensions, frequency/texture support, and likely resampling/compression.
3. Synchronization proposal: detect local synchronization carriers and/or stable local features; generate a small ranked set of geometric hypotheses.
4. Transform estimation: estimate scale, rotation, translation and local crop mapping; use robust consensus and reject inconsistent matches.
5. Candidate-window search: scan only predicted local regions first; widen progressively if confidence remains insufficient. Avoid exhaustive per-pixel scans as the default.
6. Local carrier decoding: correlate expected patterns in normalized coordinates and produce soft bit likelihoods, not only hard threshold bits.
7. Deinterleave and error-correct: combine surviving copies across independent regions; distinguish erasures from contradictory evidence.
8. Protocol validation: verify CRC and all protocol checks. A weak correlation or a plausible-looking ID is never enough.
9. Confidence decision: use thresholds calibrated on marked and unmarked datasets. Return match, no match, or insufficient evidence, with stage/reason and elapsed time.

Removal resilience comes from spatial diversity, frequency diversity where justified, error correction, and detecting surviving regions. If every carrier is replaced/inpainted or all marked regions are cropped away, recovery is impossible and must be reported as such.

## 7. Social-platform test profiles

Do not assume fixed WhatsApp/Facebook/Signal processing parameters. Build profiles from actual test transfers and record app version, device, send mode, input dimensions, output dimensions, file format, and measured quality.

Synthetic sweeps must also cover:
- scale factors and non-uniform scaling;
- JPEG quality/chroma subsampling and repeated recompression;
- central, edge, random, and narrow-strip crops;
- crop followed by resize and compression;
- small rotation, translation, and perspective perturbation;
- brightness, contrast, gamma, blur, denoise, sharpening;
- localized masking, blur, patch replacement, and inpainting-like removal;
- combinations and order permutations of the above.

The screenshot test set must include PDF viewers/devices with different page-fit modes, zoom levels, status/navigation bars, and screenshot resolutions. Crop ground truth should remove the external screen frame exactly as described in the threat model.

## 8. PDF coordinate and fidelity contract

The PDF adapter must explicitly map:
- PDF user-space coordinates;
- MediaBox and CropBox origins and extents;
- page rotation;
- PdfRenderer raster dimensions and scale;
- output image coordinates and interpolation.

The existing use of a rasterized page plus a PNG delta overlay is not accepted as correct until independent renderer tests prove no text halos, edge artifacts, missing glyphs, or page geometry drift. Prefer a representation/mapping that minimizes changes to original text and vector objects.

Required PDF validation: compare original and protected renders from at least two independent PDF rendering implementations at identical output dimensions; measure pixel differences and inspect text edges, thin lines, images, and page boundaries.

## 9. Evaluation protocol and acceptance gates

Every result must report:
- true positive rate / exact recipient-ID recovery;
- false positive rate on unmarked and wrong-recipient images;
- bit error/erasure rate before FEC;
- perceptual quality (PSNR and SSIM, plus visual inspection);
- crop survival versus retained marked-area fraction and crop location;
- success by each transformation and by transformation sequence;
- median and 95th-percentile runtime;
- peak memory and failure reason.

Initial engineering gates (targets, not claimed results):
- zero visible mark in blinded side-by-side review at normal viewing scale;
- zero false recipient assignments in the defined negative test corpus;
- exact ID recovery on all unmodified protected image/PDF fixtures;
- no regression in direct image/PDF extraction while screenshot recovery is developed;
- PDF text/vector fidelity must not regress;
- extraction time must be bounded and progress must remain monotonic;
- screenshot/crop acceptance thresholds must be declared by retained page fraction and transformation profile before implementation is declared complete.

No single aggregate pass percentage may hide a catastrophic failure class. Publish per-attack results and the minimum crop coverage for each profile.

## 10. Implementation stages

1. Freeze and inventory current behavior; preserve the old implementation in Git history as a baseline only.
2. Build a deterministic offline experiment harness and synthetic attack corpus. Do not run expensive CI or handset builds until the test plan and budget are agreed.
3. Compare candidate synchronization/embedding families on representative page and image fixtures.
4. Select one protocol and freeze version 2 framing/geometry. Preserve the recipient ID and CRC semantics.
5. Implement shared embed/decode core and unit tests for signal math, coordinate transforms, FEC, and confidence calibration.
6. Implement image adapter and establish direct image regression baseline.
7. Implement PDF adapter and renderer-fidelity validation.
8. Implement specialized screenshot/crop synchronization front end.
9. Add social-app transfer and removal-attack test corpus.
10. Run bounded CI, then handset tests; record actual evidence before release.

## 11. Research references

- Wu et al., “Robust watermarking against arbitrary scaling and cropping attacks,” Signal Processing 226 (2025), DOI: 10.1016/j.sigpro.2024.109655. DFT polar mapping and scale estimation for arbitrary scaling/cropping.
- “Enhanced Fourier–Mellin domain watermarking for social networking platforms,” Journal of Information Security and Applications 86 (2024), DOI: 10.1016/j.jisa.2024.103884. Social-platform hybrid distortions and synchronization.
- Cao et al., “Universal screen-shooting robust image watermarking with channel-attention in DCT domain,” Expert Systems with Applications 238 (2024), DOI: 10.1016/j.eswa.2023.122062.
- Guo et al., “DoBMark: A double-branch network for screen-shooting resilient image watermarking,” Expert Systems with Applications 246 (2024), DOI: 10.1016/j.eswa.2024.123159.
- Yang et al., “Robust image watermarking towards iPhone intelligent matting and social platform sharing,” Knowledge-Based Systems 326 (2025), DOI: 10.1016/j.knosys.2025.114029.
- Melman and Evsutin, “Methods for countering attacks on image watermarking schemes: Overview,” Journal of Visual Communication and Image Representation 99 (2024), DOI: 10.1016/j.jvcir.2024.104073.
- “RW-PSCDLD: Robust watermarking for partial screen capture via decoupled localization and keypoint detection” (2026). Useful for the distinction between localization/synchronization and message decoding; the method's full reproducibility and mobile feasibility still require independent assessment.

Research findings are design inputs, not guarantees. Reported results from different papers are not directly comparable unless payload size, dataset, attack severity, false-positive threshold, and evaluation protocol match.
