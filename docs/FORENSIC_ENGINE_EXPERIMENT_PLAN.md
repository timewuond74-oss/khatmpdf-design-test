# Forensic Engine — Experimental Design and Candidate Selection

Status: phase-2 research/experiment plan; no production algorithm selected yet
Branch: `fix/spatial-engine-review`
Parent design: `docs/FORENSIC_ENGINE_DESIGN.md`

## 1. Current implementation facts that constrain migration

The inspected branch implementation currently:
- uses a 256×256 spatial tile with a 32×28 cell grid, 8px cells, 4px patches, and amplitude 2;
- selects tile positions based on image content and embeds a coded payload in each selected tile;
- constructs a 16-byte envelope from the existing 8-byte recipient-ID+CRC frame plus the first 8 bytes of SHA-256(frame), then applies the existing error-correction encoder;
- includes direct/aligned image extraction and a bounded PDF grid scan, but this does not provide crop synchronization for the PDF screenshot path;
- still uses the same spatial tile scanner as the underlying decoder rather than a proven independent partial-crop localization stage.

The current 16-byte envelope and FEC behavior must be documented and preserved during the redesign unless a deliberate protocol migration is separately approved. The user-visible recipient ID format, registry mapping, and CRC semantics are invariant. Do not silently remove the SHA-256 check extension or alter FEC framing.

The existing tile method is a baseline only, not the selected new design. Its dense spatial coverage and current visual defects make it unsuitable as the assumed target.

## 2. Evidence translated into engineering requirements

### 2.1 DFT polar / local-region scale-and-crop candidate

Wu et al., Signal Processing 226 (January 2025), article 109655, DOI 10.1016/j.sigpro.2024.109655:
- pads arbitrary-resolution images;
- embeds using DFT-based polar-coordinate mapping;
- estimates arbitrary scale parameters at extraction;
- explicitly studies arbitrary crop and arbitrary scale, including extraction from local regions.

Engineering implication: test local DFT/polar synchronization and scale estimation on page-derived crops. Do not assume global Fourier invariance alone solves cropping; the method's local-region formulation and minimum retained-area limits must be reproduced/validated.

### 2.2 Separate synchronization from message payload

Chen et al., Knowledge-Based Systems 302 (25 October 2024), article 112380, DOI 10.1016/j.knosys.2024.112380:
- uses a template containing message and synchronization watermark components;
- uses synchronization response to locate embedded regions;
- corrects perspective before extracting message data;
- adapts strength using a simplified just-noticeable-difference model.

Engineering implication: synchronization must be a first-class signal and decoder stage, not an incidental property of the payload. This paper targets screen-camera capture and a Windows display pipeline; only its signal architecture is transferable, not its OS-specific implementation.

### 2.3 Social-platform mixed transformations

Xia et al., Journal of Information Security and Applications 86 (November 2024), article 103884, DOI 10.1016/j.jisa.2024.103884:
- combines Fourier-Mellin/log-polar processing with adaptive embedding and sliding-window/flip detection;
- targets hybrid social-network distortions.

Engineering implication: include platform-like resize/recompression combinations and sliding local detection in the candidate comparison. Validate with actual WhatsApp/Facebook/Signal outputs; paper results do not establish those exact app versions or sharing modes.

### 2.4 Partial screenshot localization

Chen et al., IEEE Transactions on Circuits and Systems for Video Technology 35(12), December 2025, DOI 10.1109/TCSVT.2025.3585739 (FPSMark):
- explicitly addresses partial screen captures;
- decouples localization from information decoding;
- distributes consistent watermark evidence across multiple cover blocks;
- reports extraction results at different capture ratios.

Engineering implication: evaluate a distinct localization channel and distributed local carriers. Report recovery against retained-page fraction and crop location; do not generalize published accuracy figures to this app or dataset.

### 2.5 Screen-captured documents

“Enhanced Screen Shooting Resilient Document Watermarking,” ICASSP 2024, DOI 10.1109/ICASSP48485.2024.10447457:
- identifies the trade-off among imperceptibility, robustness, text-processing adaptability, and efficiency;
- proposes underpainting-independent embedding and fast resynchronization.

Engineering implication: compare document-aware embedding that avoids damaging text edges with the frequency-domain candidate. Any underpainting-like method must pass the user's strict no-visible-artifact requirement and cannot be adopted just because the paper reports good results.

### 2.6 Removal/tampering threat

Melman & Evsutin, Journal of Visual Communication and Image Representation 99 (March 2024), article 104073, DOI 10.1016/j.jvcir.2024.104073, reviews targeted watermark attacks and countermeasures.

Engineering implication: test localized erasure/inpainting, blur, denoise, sharpening, patch replacement, and combinations. Distinguish robustness to incidental damage from targeted removal. If all surviving carrier evidence is destroyed, the correct result is no-match/insufficient evidence, not a guessed recipient.

## 3. Candidate architectures to compare

Only three controlled candidates will be implemented in the research harness. They share the same payload, FEC, carrier images, and attack corpus.

### Candidate A — Local DFT-polar synchronization + frequency payload
- local-window DFT polar/log-polar descriptors propose scale and rotation hypotheses;
- a compact synchronization pattern is detected independently of payload bits;
- a spread-spectrum or coefficient-modulation payload is decoded only after local normalization;
- multiple overlapping local carriers allow a crop to retain some independently decodable regions.

Primary question: can local DFT descriptors provide stable scale/crop synchronization at a computational cost suitable for Android 9+?

### Candidate B — DCT/DWT robust payload + independent feature synchronization
- payload resides in selected mid-frequency coefficients using a robust modulation method;
- synchronization uses local image structure/keypoint consensus, not the payload itself;
- extraction maps candidate regions to a canonical patch before soft decoding.

Primary question: does this offer better visual fidelity and social recompression performance than Candidate A, while remaining reliable on text-heavy PDF pages?

### Candidate C — Hybrid local frequency synchronization + distributed payload
- local Fourier/log-polar stage estimates scale/rotation and proposes regions;
- optional lightweight local features refine translation/affine mapping where enough texture exists;
- payload is distributed over multiple perceptually masked frequency carriers;
- a soft-decision decoder combines independent surviving carrier observations.

Primary question: does combining complementary synchronization and payload channels measurably improve the robustness/quality/runtime frontier, or merely add complexity?

No large neural model is assumed. A learned estimator is considered only if it can be trained/reproduced lawfully, exported to a small offline Android runtime, and shown to outperform deterministic alternatives on the same blind test set.

## 4. Shared experimental protocol

### Fixed inputs
- same recipient-ID test vectors;
- same current 16-byte envelope semantics and FEC, until a separately reviewed protocol proposal;
- same source images and PDF page renders;
- same payload bit order and cryptographic/check validation;
- same output bit budget and carrier-area budget across candidates.

### Dataset composition
Create a small, manually reviewed development set and a disjoint holdout set:
- photographic images: high texture, low texture, faces, gradients, flat regions;
- document pages: dense text, sparse text, tables, diagrams, mixed text/image, thin lines;
- PDF fixtures: multiple page sizes, CropBox offsets, MediaBox/CropBox mismatch, and rotated-page cases where supported;
- the user's previously supplied successful and failed examples, when available in the active repository/test fixtures.

Never tune thresholds on the final holdout set.

### Attack matrix
1. Screenshot rasterization: multiple viewer zoom/page-fit settings and render dimensions.
2. Crop: central, edge, corner, random, narrow strip; record exact retained page-area ratio and crop coordinates.
3. Resize: 0.25×, 0.33×, 0.5×, 0.67×, 0.75×, 0.9×, 1.1×, 1.5×, 2×; include non-uniform scaling.
4. Recompression: JPEG qualities 95, 90, 85, 75, 60, 45; repeated recompression; chroma 4:2:0 where available.
5. Social transfer: actual WhatsApp, Facebook, Signal. Record app version, Android version, send mode (photo/document), source and returned dimensions, format, and byte size. Do not infer behavior from app brand alone.
6. Photometric: brightness/contrast/gamma, mild color shifts, blur, denoise, sharpening.
7. Geometric: small rotation, translation, mild perspective/keystone.
8. Targeted removal: localized blur, masking, patch replacement, inpainting-like reconstruction, and attacks aimed at detected carrier regions.
9. Combined sequences: screenshot → crop → resize → platform transfer → targeted local edits; vary order where meaningful.

For each case, preserve both the attacked file and a machine-readable transformation record.

## 5. Metrics and decision thresholds

Measure per candidate and per attack class:
- exact recipient-ID recovery rate;
- false-positive recipient assignment rate on unmarked and wrong-ID images;
- synchronization success rate and geometric estimation error;
- bit error rate and erasure rate before FEC;
- PSNR and SSIM, plus blinded visual review at normal and zoomed viewing scales;
- recovery versus retained-page area and crop location;
- median and p95 extraction time;
- peak heap usage and allocation pressure on a representative Android 9+ device.

A candidate cannot pass if it achieves high average recovery by producing visible marks, false recipient assignments, unbounded search, or severe PDF rendering artifacts.

Thresholds must be agreed before the holdout evaluation. At minimum:
- zero false recipient assignments in the defined negative corpus;
- exact recovery for unmodified protected image/PDF fixtures;
- no visible watermark/artifact in blinded review;
- no regression in the direct image path while PDF screenshot recovery is developed;
- monotonic progress reporting and bounded time/memory;
- publish minimum retained-area/crop-location performance rather than a single aggregate score.

## 6. Runtime architecture and bounded search

The final Android decoder should use a staged cascade:
1. cheap normalization and signal survey;
2. local synchronization scan at coarse resolution;
3. rank a bounded number of scale/rotation/translation hypotheses;
4. refine only top candidates;
5. decode soft payload evidence from independent local carriers;
6. combine via deinterleaving/FEC;
7. validate the complete frame and confidence;
8. if needed, expand the search budget once or twice under explicit time/memory limits;
9. return a structured result: MATCH, NO_MATCH, or INSUFFICIENT_EVIDENCE, including reason, progress, elapsed time, and evidence counts.

The scan must not use a full-resolution exhaustive sliding search as its normal path. Use cancellation checks and bounded intermediate buffers. Android 9+ is the minimum platform.

## 7. PDF adapter validation

Before accepting a PDF embedding method:
- define a single page coordinate convention;
- explicitly map MediaBox, CropBox, page rotation, PDF user units, raster width/height, and pixel-center conventions;
- render original and protected PDFs with at least two independent rendering implementations;
- compare text edges, glyphs, vector lines, images, page bounds, and visual differences;
- ensure screenshot crop localization works on the rasterized page without needing the screen frame.

Do not approve the existing opaque-delta overlay merely because pixel-level unit tests pass.

## 8. Work order and resource limits

1. Complete source inventory: identify the actual codec, FEC, registry, PDF renderer, save/share, and licensing files and their current contracts.
2. Add a deterministic offline experiment harness and attack generators; no network calls in the app.
3. Run only small local math/fixture experiments first. No GitHub Actions build, APK build, or long test suite until the user agrees to the proposed budget and the tests are expected to answer a defined question.
4. Compare A/B/C on development data; choose one only if results show a clear benefit.
5. Freeze the protocol and write implementation-level module contracts.
6. Implement the shared embed/decode core and adapters in isolated commits.
7. Validate direct images, original PDFs, screenshots/crops, social transfers, and removal attempts in separate gates.
8. Only then prepare a release build.

## 9. Decision not to overclaim

The literature demonstrates promising approaches for specific datasets and attack profiles. Published accuracy, PSNR, or robustness numbers are not transferable guarantees for this app, this payload, Arabic/text-heavy PDFs, the user's phone, or the current versions of social apps. Every final claim must cite the app's own measured test evidence.


## 10. Source inventory findings from the current branch

The source review confirms these integration contracts:

- `ForensicRecipientRegistry` creates permanent eight-character IDs, does not recycle retired IDs, and stores recipient names and optional phone fields. The redesign must not regenerate IDs or rewrite registry records.
- The image protection path calls `ForensicSpatialEngine.embed(original, recipientId)`, then saves PNG or JPEG (quality 98 for JPEG). The new shared embedder must preserve this app flow and its save/share behavior.
- The PDF protection path is implemented in `MainActivity.prepareOutput()`, using PdfRenderer/PDFBox and the same `ForensicSpatialEngine.embed` call on rendered page content. The PDF adapter therefore needs to replace the current page raster/overlay strategy without changing recipient selection or licensing.
- PDF inspection renders pages with `renderForensicPage(page, 2000)` and calls `ForensicSpatialEngine.extractPdf(bitmap)`.
- Image inspection decodes the image and calls `ForensicSpatialEngine.extract(bitmap)`.
- The screenshot/crop entry point currently routes an image input through the same image `extract(bitmap)` branch; it does not yet have the dedicated localization-first crop-recovery front end specified by this design.
- The app manifest has no `INTERNET` permission. The redesign must preserve this local-only property.
- The inspected Gradle configuration has `minSdk = 28` (Android 9), Java 17, Kotlin/JVM target 17, and currently includes AndroidX Core, ExifInterface, PDFBox-Android, BouncyCastle, JUnit, and Robolectric. Do not add a large ML runtime or network dependency without a measured, separately reviewed justification.

This inventory is a static source review only. No build, unit test, PDF render comparison, or handset experiment was run as part of this phase.
