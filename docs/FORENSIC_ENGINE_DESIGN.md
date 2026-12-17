# Forensic subsystem — clean architecture contract

Status: legacy engines and their execution paths removed; replacement implementation not started.
Branch: fix/spatial-engine-review

## 1. Purpose
This document defines the retained application boundaries and clean replacement architecture only. It does not preserve, port, benchmark, or compare any previous embedding or extraction algorithm.

## 2. Retained application responsibilities
The Android application continues to own:
- PDF and image selection and preview;
- recipient registration, permanent recipient IDs, lookup, and backup/restore;
- license activation, expiry checks, and renewal;
- output destination handling, Android share sheet, and archive folders;
- local-only operation, progress presentation, and user-facing result dialogs.

These responsibilities remain independent of the forensic signal algorithm.

## 3. Replacement module boundaries
The replacement subsystem exposes interfaces in ForensicEngineContracts.kt:
1. ForensicEmbeddingEngine: new image and PDF protection entry points.
2. ForensicExtractionEngine: direct inspection of original protected images and PDF documents.
3. PdfScreenshotRecoveryEngine: separate localization and recovery entry point for cropped screenshots of PDF pages.
4. Shared result types: MATCH, NO_MATCH, INSUFFICIENT_EVIDENCE, and ERROR.

Screenshot recovery is independent in localization and geometric recovery, but must decode the same approved payload contract. It must not introduce an incompatible recipient format.

No implementation is attached yet. Protection and extraction actions are safely unavailable rather than generating an unmarked file or claiming a false match.

## 4. Data and compatibility boundaries — audit findings
Retain without mutation:
- ForensicRecipientRegistry records, permanent recipient IDs, names, and backup/restore behavior;
- eight-character Base36 recipient ID semantics;
- six-byte recipient-ID representation followed by two-byte CRC-16/CCITT-FALSE;
- the current sevenfold repetition FEC utility and deterministic interleaving, as a separate coding layer;
- license storage and validation behavior.

### Payload wire contract — recovered from repository history

The current retained codec and its history establish the following byte-level contract for the eight-character Base36 recipient IDs:

1. Validate exactly eight uppercase characters from `0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ`; interpret them as one unsigned Base36 integer in the range `0 .. 36^8-1`.
2. Serialize that integer into exactly six bytes, big-endian. The six-byte representation is sufficient for the full eight-character ID space.
3. Compute CRC-16/CCITT-FALSE over those six ID bytes: initial value `0xFFFF`, polynomial `0x1021`, non-reflected input/output, xor-out `0x0000`. Append the CRC high byte first, then low byte.
4. The resulting payload is exactly eight bytes: six ID bytes followed by two CRC bytes. There is no version byte in this current frame.
5. Convert payload bytes to bits MSB-first. Repeat every payload bit seven times. Interleave the repeated stream with the deterministic modular permutation `out[(i * k) mod N] = input[i]`, where `N` is the repeated-stream length and `k` is the smallest integer at least 5 that is coprime to `N`. Decode by applying the inverse permutation and majority voting; a bit is one when at least four of its seven copies are one.

For this eight-byte payload, the repeated/interleaved stream is 448 bits. The current encoder's dynamic coprime-stride rule is part of the coding contract; do not replace it with a fixed stride for arbitrary payload sizes.

### Historical variants distinguished from the current contract

Repository history contains an intermediate nine-byte frame with a leading version byte, six ID bytes, and CRC-16. That intermediate frame was subsequently replaced by the current eight-byte ID-plus-CRC frame. An older, separate experimental codec used a UUID, a `KDFP` magic header, a version byte, and CRC-32; it is not the current eight-character Base36 recipient protocol and must not be mixed into it.

### SHA-256 payload extension — not evidenced

The current payload codec and FEC source contain no SHA-256 extension. Inspection of the historical carrier and screenshot-extraction source files also found no SHA-256 payload field or digest operation. The SHA-256 use in `LicenseStore.kt` derives a device identifier; PBKDF2-HMAC-SHA256 in `RecipientBackupCrypto.kt` derives backup-encryption key material. Neither is part of the forensic payload.

Accordingly, the repository evidence does not support adding any SHA-256 bytes, digest input, truncation, or placement to this payload. Do not add such an extension unless a trusted historical fixture or explicit protocol record proves it was part of the exact format used to create the user's existing protected files. The recovered contract above describes the current retained Base36 payload and FEC layers; it does not establish that every older app release used this same frame.

Do not silently change payload framing, CRC semantics, FEC framing, registry schema, or license format. Any protocol migration requires a separate proposal and explicit approval.
## 5. Interface review findings
The current contracts are intentionally minimal, but they are not yet sufficient for the required operational behavior:
- image embedding has no progress callback, unlike PDF embedding;
- no engine method exposes cancellation;
- extraction progress is callback-based, but there is no formal guarantee of monotonicity, terminal 100%, or stage/error detail structure;
- ForensicScanResult carries a percentage and reason, but does not define confidence calibration or evidence metrics.

These are contract-level design gaps to resolve before implementation. No algorithm or production engine was added in this cleanup step.

## 6. Non-functional constraints
- The installed application remains offline-only; no INTERNET permission, network API, cloud service, telemetry, or remote dependency is introduced.
- No visible watermark, text distortion, halos, or document-layout changes are acceptable.
- The engine returns no-match or insufficient-evidence when evidence is inadequate; it never guesses a recipient.
- Search and memory use are bounded and cancellable, with monotonic progress and a useful failure reason.
- PDF handling preserves page geometry, text, vectors, and original content.
- Protection never mutates the user's source file.

## 7. Dependency audit
The full tracked source tree was reviewed for PDFBox imports and API usage. No use was found; the only PDF rendering reference retained by the app is Android's platform PdfRenderer for preview. The unused pdfbox-android implementation dependency was therefore removed from the app module. This is a static source audit; no Gradle build was run to verify dependency resolution or runtime behavior.

## 8. Cleanup status
- Old spatial embedding/extraction implementation: removed from the active application branch.
- Old PDF delta-overlay path: removed from the active application branch.
- Old scanner entry points and dedicated picker routes: removed from the active application branch.
- Old spatial-engine and delta-overlay tests: removed.
- Recipient registry, recipient ID codec, FEC utility, licensing, selection/preview, and share/save infrastructure: retained.
- New engine interfaces: defined; implementations not yet written.
- README corrected to reflect the actual replacement status and known protocol limits.
- Unused PDFBox dependency removed after source-tree audit; Android PdfRenderer preview remains.
- No build, unit tests, CI workflow, APK generation, or handset test was run as part of this cleanup.


## 9. First implementation increment — cancellable engine contracts

Implemented on the isolated branch after design approval:

- Added a shared cooperative cancellation token and cancellation exception.
- Replaced unstructured progress callbacks with typed stages and work-based progress records.
- Defined monotonic-progress and terminal-completion requirements for engine implementations.
- Added descriptive evidence summary fields for synchronization, payload evidence, candidate/usable/damaged regions, and CRC verification.
- Kept confidence nullable and explicitly reserved it for statistically calibrated values.
- Enforced that a recipient ID can only be returned with MATCH.
- Added per-page result containers so PDF pages and screenshot page regions can be reported independently.
- Extended image embedding and extraction contracts with cancellation and typed progress.
- Changed PDF extraction and screenshot recovery contracts to return independent page results.
- Kept screenshot recovery as a separate geometric-recovery interface.

This increment changes interfaces only. It does not add an embedding carrier, image/PDF extractor, screenshot localization algorithm, evidence classifier implementation, or UI integration. No recipient-ID codec, FEC, registry, license, backup, manifest permission, or storage behavior was changed.

No Gradle build, unit tests, CI workflow, APK generation, or handset test was run for this increment. Interface compatibility and compilation remain unverified until a separately approved validation plan is executed.

## 10. Approved adaptive hybrid extraction policy

Decision: use the adaptive hybrid policy. This is the approved production design target; it is not a claim that production carrier or extraction implementations already exist.

### 10.1 Signal roles
- DCT Spread Spectrum is the primary embedding and extraction channel.
- DCT Differential is the supporting channel. It is invoked only when the primary channel's evidence is incomplete, ambiguous, or fails payload verification.
- Both channels carry evidence for the same existing eight-byte recipient payload. They must not create separate recipient IDs, payload formats, registries, or compatibility paths.
- The existing payload codec, sevenfold FEC, CRC-16/CCITT-FALSE, recipient registry, and license behavior remain unchanged.

### 10.2 Adaptive extraction sequence
1. Perform the applicable geometric localization/synchronization.
2. Run Spread Spectrum extraction first and retain its signed per-bit evidence, geometry hypothesis, usable-region counts, and diagnostic measurements.
3. Evaluate the primary evidence using thresholds calibrated on marked and unmarked validation corpora. Do not invent fixed confidence percentages or infer confidence from raw correlation magnitude alone.
4. If primary evidence is decisive and the decoded payload passes FEC and CRC, accept the verified payload without running Differential. Recipient lookup is performed only after payload verification.
5. If primary evidence is weak, incomplete, geometrically ambiguous, or fails FEC/CRC, invoke Differential as the supporting extraction channel.
6. Merge channel evidence only when both outputs refer to comparable geometry, block/region correspondence, and identical payload bit positions. Normalize and weight the per-bit evidence using calibration results; do not use unweighted voting or arbitrary constants.
7. If the channels are not geometrically comparable, do not merge them. Evaluate each candidate independently under the calibrated acceptance policy.
8. Run FEC and CRC on the resulting candidate. A recipient ID and registry name may be exposed only after the payload passes integrity validation and the ID resolves in the retained registry. Otherwise return NO_MATCH or INSUFFICIENT_EVIDENCE with a diagnostic reason.

### 10.3 Screenshot recovery
The PDF screenshot recovery path remains independently responsible for screenshot localization, crop/scale/phase recovery, and region selection. Once it has produced a valid canonical sample, it uses the same adaptive Spread Spectrum-first / Differential-on-demand payload strategy and the same payload/FEC/CRC contract. It is not a new incompatible carrier or recipient protocol.

### 10.4 Calibration and acceptance gates
Before enabling the policy in the application, compare these modes on the same fixtures and transforms:
- Spread Spectrum only;
- Differential only;
- adaptive extraction with conditional fallback and evidence fusion.

The validation matrix must include untouched originals, multiple crop positions and crop sizes, resize, JPEG recompression at several quality levels, screenshot capture, crop-plus-resize, and unmarked controls. Record exact payload recovery, per-bit evidence, FEC corrections/weak bits, CRC outcomes, false matches, runtime, memory use, and visual distortion (MAE/PSNR and changed-pixel fraction).

The adaptive policy is accepted only if it:
- preserves or improves verified recovery versus the Spread Spectrum baseline on the agreed transform corpus;
- reduces unnecessary Differential invocations on clear primary-channel matches;
- does not increase false matches on unmarked controls;
- reports uncertainty rather than guessing when neither channel meets calibrated acceptance criteria;
- introduces no visible artifacts beyond the validated image-quality limits.

No numeric confidence threshold or channel weight is approved until it has been measured and calibrated on a representative corpus. Synthetic laboratory results are directional evidence only and do not establish real-world screenshot or social-platform robustness.

### 10.5 Implementation boundary
This decision approves the extraction policy, not an incomplete production implementation. Test-only candidates remain test-only. Do not connect them directly to MainActivity or label them production engines. Implement the policy inside the already approved embedding, direct-extraction, and screenshot-recovery contracts; do not introduce additional engine families or restore legacy engines. Keep UI, licensing, recipient registry, backup, share/save, and storage behavior outside the signal algorithm.

### 10.6 Implementation and latest CI evidence (2026-12-17)
- Added `ForensicAdaptiveEvidencePolicy.kt`, a pure Kotlin decision coordinator. It runs Spread Spectrum first, skips Differential when primary FEC+CRC validation succeeds, requests Differential only on primary failure, and fuses calibrated per-bit log-likelihood arrays only when geometry keys and coded-bit mappings match. It rejects malformed/non-finite evidence and returns no recipient ID unless the existing FEC and CRC decoder verifies the eight-byte payload.
- The coordinator requires an injected fusion implementation. No production calibration model or fusion weights are supplied; these must be learned and validated on representative held-out data. The helper is not yet connected to production image/PDF carrier implementations because those implementations do not yet exist.
- Added unit tests for primary short-circuit, conditional Differential fallback, comparable-geometry fusion, non-comparable fallback, and rejection when no verified payload exists.
- Fixed two Kotlin expression-body closing tokens in `MainActivity.kt` that prevented app compilation.
- Fixed the geometry laboratory's phase-step validation: pixel phase steps may be as large as the largest searched cell size, matching the real-size test configuration.
- Latest CI run on commit `9c220a71dfde251ac185ff94f2b753acb938c815`: the forensic lab compiled and ran 19 tests, with 2 remaining failures in crop+resize+JPEG recovery; Android unit tests passed; debug APK assembly and artifact upload passed. The overall workflow correctly remains failed because the forensic acceptance gate records the lab task's underlying failure. The APK artifact is a debug shell build and does not mean the still-pending protection/extraction UI actions are production-ready.

Measured lab findings:
- On the direct synthetic JPEG quality sweep, both experimental carriers recovered 64/64 bits. Differential had lower visual error (MAE approximately 2.27–2.88 and PSNR approximately 36.3–38.6 dB) than Spread Spectrum (MAE approximately 6.21–6.56 and PSNR approximately 29.7–30.2 dB) at the tested strength. These are test-only carrier measurements, not production quality guarantees.
- On the tested crop+resize+real-JPEG pipelines, neither candidate recovered the full payload: the synthetic stress case produced 35/64 bits for Differential and 30/64 for Spread Spectrum; the public-domain photo case produced 26/64 and 34/64 respectively. These failures remain visible and continue to block the forensic acceptance gate.
- The 923x638 geometry test now passes its block-aligned crop, resize, and JPEG case with Spread Spectrum at 64/64 bits, correctly identifying source block origin (16,10). Its unmarked counterpart does not reproduce the planted payload.
- The tested 32-image unmarked synthetic JPEG control set produced zero exact payload matches for either candidate. This small corpus is not a statistical false-positive guarantee.

Do not weaken or delete the two crop+resize+JPEG failure gates merely to obtain a green workflow. They identify a real current limitation that must be solved by carrier/synchronization work and retested.
