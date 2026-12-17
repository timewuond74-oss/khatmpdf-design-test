# Forensic subsystem — clean architecture contract

Status: legacy engines and their execution paths removed; replacement implementation not started.
Branch: `fix/spatial-engine-review`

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
The replacement subsystem exposes interfaces in `ForensicEngineContracts.kt`:
1. `ForensicEmbeddingEngine`: new image and PDF protection entry points.
2. `ForensicExtractionEngine`: direct inspection of original protected images and PDF documents.
3. `PdfScreenshotRecoveryEngine`: separate localization and recovery entry point for cropped screenshots of PDF pages.
4. Shared result types: MATCH, NO_MATCH, INSUFFICIENT_EVIDENCE, and ERROR.

Screenshot recovery is independent in localization and geometric recovery, but must decode the same approved payload contract. It must not introduce an incompatible recipient format.

No implementation is attached yet. Protection and extraction actions are safely unavailable rather than generating an unmarked file or claiming a false match.

## 4. Data and compatibility boundaries
Retain without mutation:
- `ForensicRecipientRegistry` records, permanent recipient IDs, names, and backup/restore behavior;
- eight-character Base36 recipient ID semantics;
- the existing ID/CRC codec and error-correction utility as protocol components pending separate framing review;
- license storage and validation behavior.

Do not silently change payload framing, CRC semantics, SHA-256 extension, FEC framing, registry schema, or license format. Any protocol migration requires a separate proposal and explicit approval.

## 5. Non-functional constraints
- The installed application remains offline-only; no INTERNET permission, network API, cloud service, telemetry, or remote dependency is introduced.
- No visible watermark, text distortion, halos, or document-layout changes are acceptable.
- The engine returns no-match or insufficient-evidence when evidence is inadequate; it never guesses a recipient.
- Search and memory use are bounded and cancellable, with monotonic progress and a useful failure reason.
- PDF handling preserves page geometry, text, vectors, and original content.
- Protection never mutates the user's source file.

## 6. Cleanup status
- Old spatial embedding/extraction implementation: removed from the active application branch.
- Old PDF delta-overlay path: removed from the active application branch.
- Old scanner entry points and dedicated picker routes: removed from the active application branch.
- Old spatial-engine and delta-overlay tests: removed.
- Recipient registry, recipient ID codec, FEC utility, licensing, selection/preview, and share/save infrastructure: retained.
- New engine interfaces: defined; implementations not yet written.
- No build, unit tests, CI workflow, APK generation, or handset test was run as part of cleanup.
