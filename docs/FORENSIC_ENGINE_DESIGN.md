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
