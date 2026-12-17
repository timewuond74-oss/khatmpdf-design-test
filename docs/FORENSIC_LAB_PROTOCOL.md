# Isolated forensic-engine laboratory

Status: baseline harness only; no carrier, embedding, synchronization, or extraction algorithm is implemented.

## Scope and safety boundaries

This laboratory lives under the app's test source set. It does not run in the installed application and does not change production engine interfaces or application behavior.

It must remain:
- offline-only;
- independent from the recipient registry, licensing, backup, and UI;
- compatible with the retained eight-byte recipient payload and sevenfold FEC contract;
- isolated from all removed legacy carrier/extraction implementations.

No candidate may be described as successful until it has passed the image-quality and extraction gates below on both synthetic and representative real-world samples.

## Baseline harness currently present

- Deterministic synthetic raster generation.
- Exact crop operation.
- Deterministic nearest-neighbour resize.
- Deterministic scalar quantization approximation for a generic lossy pipeline (not a JPEG encoder).
- Image-difference metrics: mean absolute channel error, PSNR, changed-channel fraction, and maximum channel delta.
- Unit tests for fixture repeatability, geometry, lossy-approximation behavior, and metric sanity.

The quantization approximation is only a deterministic stress transform. Real JPEG compatibility must later be tested with an actual JPEG codec in an Android-compatible instrumentation environment or another explicitly validated codec. These tests validate test-data and measurement primitives only; they do not demonstrate hidden marking, successful payload recovery, screenshot survival, or recipient identification.

## Candidate adapter boundary (future test-only code)

Each candidate will be adapted behind a test-only interface with:
- input raster and immutable payload bytes;
- output raster, with dimensions preserved;
- extraction result containing raw bit evidence, synchronization diagnostics, and candidate regions;
- deterministic seed/configuration for reproducibility.

Candidate implementations must not call the production UI, registry, license, backup, or storage layers. The production payload codec and FEC are invoked only at the explicit encode/decode boundary; their formats are not changed by this laboratory.

## Evaluation matrix

Run each candidate against the same deterministic fixtures and record every result:

1. Untouched encoded raster.
2. Crop retaining 90%, 75%, and 50% of each dimension, with center and off-centre crop positions.
3. Resize to 50%, 75%, 125%, and 150% of original dimensions.
4. Lossy quantization approximation at configured strengths, clearly labeled as simulated and not JPEG.
5. Combined crop + resize + lossy approximation.
6. Small rotations and screenshot-like resampling, added as deterministic transforms before candidate evaluation.
7. Actual JPEG encode/decode using a separately validated codec; not covered by the current JVM baseline tests.

The matrix is a test plan, not a claim that every transformation is recoverable. Results must distinguish complete recovery, partial evidence, insufficient evidence, and false match.

## Required reporting

For every candidate/configuration record:
- fixture and transform identifiers;
- source/output dimensions and compression parameters;
- MAE, PSNR, changed-channel fraction, and maximum channel delta;
- synchronization success and localization error;
- number of candidate, usable, and damaged regions;
- per-bit evidence strength and final CRC outcome;
- exact extraction status and elapsed time;
- memory use where measurable;
- false-positive results on unmarked controls.

Confidence remains uncalibrated and must be null until evaluated against a representative held-out corpus. CRC success alone is not sufficient evidence to assign a recipient if localization or evidence quality is weak.

## Acceptance gates before production integration

1. **Visual invisibility:** blinded visual review plus quantitative metrics; no halos, visible patterns, text distortion, or layout changes.
2. **Exact direct extraction:** every accepted original test sample returns the correct payload and passes CRC.
3. **No false recipient:** unmarked controls and unrelated images never produce a recipient match.
4. **Robustness characterization:** crop, resize, actual JPEG, rotation, and combined transformations are reported separately; no universal guarantee is inferred from a subset.
5. **Operational safety:** bounded memory, cancellation, monotonic progress, and safe failure without producing a deliverable marked file when verification fails.
6. **PDF gate:** after image-candidate evaluation, every page is evaluated independently; one failed page rejects the whole PDF output.

## Next development increment

Implement the first test-only candidate adapters and transform matrix, then compare a local-frequency DCT candidate with a spread-spectrum candidate under identical fixtures. Candidate algorithms and parameters remain experimental until the acceptance gates are met. Do not modify production engine classes as part of that experiment.
