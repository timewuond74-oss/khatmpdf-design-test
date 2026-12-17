# Isolated forensic-engine laboratory

Status: baseline harness plus experimental test-only DCT carrier candidates. No production watermarking or extraction algorithm is implemented.

## Scope and safety boundaries

This laboratory lives under the app's test source set. It does not run in the installed application and does not change production engine interfaces or application behavior.

It must remain:
- offline-only;
- independent from the recipient registry, licensing, backup, and UI;
- compatible with the retained eight-byte recipient payload and sevenfold FEC contract, without changing either;
- isolated from all removed legacy carrier/extraction implementations.

No candidate may be described as successful until it has passed the image-quality and extraction gates below on both synthetic and representative real-world samples.

## Baseline harness

- Deterministic synthetic raster generation.
- Exact crop operation.
- Deterministic nearest-neighbour resize.
- Deterministic scalar quantization approximation for a generic lossy pipeline (not a JPEG encoder).
- Image-difference metrics: mean absolute channel error, PSNR, changed-channel fraction, and maximum channel delta.
- Unit tests for fixture repeatability, geometry, lossy-approximation behavior, and metric sanity.

The quantization approximation is only a deterministic stress transform. Real JPEG compatibility must later be tested with an actual JPEG codec in an Android-compatible instrumentation environment or another explicitly validated codec.

## Experimental candidate adapters

Two deliberately small test-only baselines now exist:

1. **DCT differential pair:** each 8x8 block encodes one repeated payload bit by forcing the signed difference between a selected pair of mid-frequency DCT coefficients.
2. **DCT spread spectrum:** each 8x8 block spreads one repeated payload bit over a fixed set of mid-frequency DCT coefficients using a deterministic pseudo-noise polarity sequence.

Both candidates:
- accept an immutable byte payload and explicit strength;
- preserve raster dimensions;
- report signed accumulated evidence per bit and number of blocks read;
- use the same 8x8 luminance block transform and the same test fixtures;
- do not implement geometric synchronization, crop-origin search, rotation correction, payload FEC, CRC, registry lookup, or recipient assignment.

These are comparison probes, not the final proposed production architecture. In particular, their block grid is anchored at the top-left; crop and resize tests are expected to expose synchronization weaknesses rather than imply recovery.

## Comparison matrix

Run each candidate against the same deterministic fixtures and record:
1. Untouched marked raster (direct extraction baseline).
2. Center crop retaining 75% of each dimension.
3. Resize to 75% of original dimensions.
4. Deterministic lossy quantization approximation at a named strength (not JPEG).
5. Combined crop + resize + quantization approximation.
6. Unmarked control raster to check this fixed fixture does not trivially decode to the selected payload.

The JVM comparison tests now print a per-candidate/per-transform report containing recovered-bit count, exact payload match, mean absolute bit evidence, block count, dimensions, MAE, PSNR, changed-channel fraction, and maximum channel delta. Visual metrics compare each transformed marked raster with the same transform applied to its unmarked source, so crop/resize geometry is accounted for.

The unmarked-control pass uses 32 deterministic synthetic fixtures per candidate and reports exact payload matches plus the best bit agreement. This is a small engineering smoke-test corpus only: it is not representative, statistically powered, or suitable for claiming a false-positive rate. Evidence magnitudes are descriptive and are not calibrated confidence.

## Required reporting for the next evaluation pass

For every candidate/configuration record:
- fixture and transform identifiers;
- source/output dimensions and transform parameters;
- MAE, PSNR, changed-channel fraction, and maximum channel delta;
- recovered bit count, exact payload match, mean absolute bit evidence, and per-bit evidence distribution;
- number of candidate, usable, and damaged regions;
- exact extraction status and elapsed time;
- memory use where measurable;
- false-positive results over a representative unmarked corpus.

Confidence remains uncalibrated; evidence magnitudes are descriptive only and must not be presented as probabilities. The 32 synthetic controls are not a representative held-out corpus. A matching byte sequence alone is not sufficient evidence to assign a recipient.

## Acceptance gates before production integration

1. **Visual invisibility:** blinded visual review plus quantitative metrics; no halos, visible patterns, text distortion, or layout changes.
2. **Exact direct extraction:** every accepted original test sample returns the correct payload and passes the unchanged payload validation contract at the integration boundary.
3. **No false recipient:** unmarked controls and unrelated images never produce a recipient match across a suitably large held-out corpus.
4. **Robustness characterization:** crop, resize, actual JPEG, rotation, and combined transformations are reported separately; no universal guarantee is inferred from a subset.
5. **Operational safety:** bounded memory, cancellation, monotonic progress, and safe failure without producing a deliverable marked file when verification fails.
6. **PDF gate:** every page is evaluated independently; one failed page rejects the whole PDF output.

## Explicit non-goals

- No changes to app UI, production engine interfaces, registry, license, backup, storage, manifest, or networking.
- No changes to the eight-byte payload, CRC, repetition/FEC, or interleaving contract.
- No production integration and no merge to main.
- No claim that screenshots or arbitrary crops are recoverable.



## Experimental geometric synchronization pass

A separate test-only grid synchronizer now explores a centered-crop model by scanning a small set of candidate block scales and sub-block x/y phases. For each hypothesis it resamples observed cells onto the candidates' canonical 8x8 grid and then runs the unchanged DCT candidate extractor. The comparison test reports baseline versus synchronized recovered-bit counts, selected scale/phase, visible grid dimensions, evidence score, and best-versus-runner-up margin.

Important limitations:
- This is a bounded hypothesis-search probe, not a general-purpose image registration method.
- The current model assumes a centered crop and a known original 40x30 block canvas.
- Scale hypotheses are coarse and phase sampling is deliberately sparse to bound test runtime.
- It does not estimate arbitrary translation, rotation, perspective, or unknown crop placement.
- The evidence score is a selection heuristic, not calibrated confidence; a large score or margin is not proof of a valid payload.
- It must be evaluated against unmarked and unrelated images before any recipient can be assigned.
- It remains in test sources only and is not connected to app functionality.

The first pass is intended to answer whether recovering the block lattice materially improves the existing candidates under controlled crop/resize fixtures. It does not establish robustness on screenshots, JPEG files, PDFs, or real devices.

## Randomized synthetic synchronization pass

A follow-up test-only pass now adds:
- deterministic-seed randomized crop placements at different block-aligned x/y offsets, rather than assuming every crop is centered;
- a bounded placement search over the possible canonical grid origins in the fixture envelope;
- paired crop-only and crop-plus-resize cases at their respective synthetic cell scales;
- unmarked synthetic controls evaluated through the same placement search, reporting exact payload matches and maximum bit agreement.

The crop placements are randomized synthetic fixtures, not user photographs. Offsets are currently block-aligned and constrained to a small 0..3 block search window; this does not test arbitrary sub-block crop phase, rotation, perspective, or unknown scale. The resize is nearest-neighbour, not a phone screenshot pipeline. The control set is intentionally small and is not a statistically representative false-positive study. Exact matches and bit agreement are reported as observations only; the evidence score is not confidence.

This pass still does not test real JPEG encoding, screenshots from Android, PDF rendering, social-media recompression, or physical-device capture. No production code, payload, CRC, FEC, registry, license, backup, or app UI is changed.

## Sub-block crop phase and expanded negative controls

The next randomized synthetic pass adds:
- crop boundaries deliberately placed inside 8x8 carrier blocks using non-zero pixel offsets;
- a separate phase search that tests pixel offsets across the transformed carrier-cell width, reconstructing only complete observed cells onto the canonical grid;
- paired crop-only and nearest-neighbour crop-plus-resize fixtures for four distinct sub-block offset configurations per candidate;
- 32 deterministic unmarked synthetic controls per candidate, mixing structured synthetic gradients with seeded random-texture rasters, each passed through the same block-placement search used by the earlier marked-crop pass;
- reporting of exact payload matches, controls with at least 56/64 bit agreement, and maximum bit agreement.

The sub-block phase test constrains the canonical block-origin range to a small envelope based on the generated fixture coordinates; it is a controlled synchronization experiment, not a fully blind search over all possible image geometry. Phase hypotheses are sampled at one-pixel increments in the transformed image; fractional phase after resizing is still approximated and is not a subpixel-accurate estimator. The resized fixtures use nearest-neighbour resampling and are not screenshots or JPEG encodes.

The 32 controls per candidate remain synthetic and deliberately simple. They are an expanded negative-control smoke test, not a representative natural-image corpus and not a statistically validated false-positive rate. A zero exact-match count does not establish zero operational false positives.

No real-world screenshot, actual JPEG codec, PDF renderer, social-media pipeline, or physical device is tested in this pass. The candidates remain test-only; no app production code, payload format, CRC, FEC, registry, licensing, backup, or UI is modified.


## Real JPEG codec stress pass

A JVM test-only helper now round-trips raster fixtures through the JDK ImageIO JPEG encoder and decoder at explicit quality settings. The added stress tests report:
- quality sweep at 95%, 85%, and 70% for both candidate carriers;
- three deterministic naturalistic synthetic scene families with broad gradients, multi-scale structure, and controlled fine texture;
- a sub-block crop + resize + actual JPEG encode/decode pipeline;
- MAE, PSNR, changed-channel fraction, maximum channel delta, recovered bits, exact payload match, and block count;
- 32 unmarked naturalistic synthetic controls per candidate after JPEG round-trip.

Important limitations:
- The scene fixtures are procedurally generated and are not real photographs or a licensed photographic corpus.
- The JPEG codec is the JDK ImageIO implementation on the GitHub JVM runner, not Android Bitmap compression, a phone screenshot encoder, or a social-media pipeline.
- The crop/resize test is deliberately a stress observation; its direct extraction result is not expected to imply a generally synchronized solution.
- The negative controls are only 32 deterministic synthetic scenes per candidate. They do not establish an operational false-positive rate.
- No production source, payload, CRC, FEC, registry, licensing, backup, UI, permissions, or networking has been changed. No merge to the default branch has been performed.


## Enforced extraction gates and CI reporting

The JPEG and public-photograph stress tests now distinguish a measurement run from a successful recovery:

- A marked sample is PASS only when all 8 payload bytes are recovered exactly; a partial bit score is reported but is not accepted as recovery.
- The actual-JPEG quality sweep (95%, 85%, 70%) is an enforced exact-payload gate for each candidate and each generated scene.
- The crop + resize + JPEG pipeline is a separate enforced exact-payload gate; it cannot be inferred from the untransformed JPEG result.
- The public-domain photograph is tested independently with the same JPEG quality sweep and crop/resize/JPEG gate.
- The 32 unmarked JPEG controls per candidate are a negative gate: any exact match to the test payload fails the lab. The 56/64 agreement count and maximum agreement remain descriptive warning indicators, not calibrated probabilities.
- The direct untransformed candidate test remains an exact-payload gate.

The lab test task runs separately from Android unit tests and APK assembly. CI continues to build the debug APK and upload the forensic-lab HTML/XML reports even if a forensic acceptance gate fails, then marks the overall workflow failed. This makes the failure visible without hiding its detailed measurements or confusing a successful APK build with a successful forensic carrier.

The uploaded test report artifact now includes both Android and standalone forensic-lab HTML and XML results. The job log contains the per-candidate FORENSIC_LAB measurement lines.

Visual metrics are still reported, not passed against a hard numeric invisibility threshold. No threshold has yet been validated against human visual inspection, and the lab's synthetic scenes and one public-domain photo are not a representative corpus. Exact extraction on these fixtures is necessary for the tested condition but does not establish robustness to Android screenshots, PDF rendering, arbitrary crops, social-media recompression, or real devices.
