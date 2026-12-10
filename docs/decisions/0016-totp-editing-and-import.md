# ADR-0016: Editing two-factor codes (TOTP) and importing them from Google Authenticator

[English](0016-totp-editing-and-import.md) | [Español](../es/decisions/0016-totp-editing-and-import.md)

- **Status:** Accepted (2026-12-09; the owner chose the recommended answer to both open points: camera scanning on 2026-11-02, the code in the entry list on 2026-12-09)
- **Date:** 2026-11-02
- **Extends:** the read-only TOTP support in `core/vault` (`Totp.kt`); [ADR-0010](0010-in-app-password-keypad.md) and [ADR-0012](0012-windows-desktop-client.md) for the screens
- **Adds:** threat T30 of the [threat model](../THREAT_MODEL.md)

## Context

KeyNexa already shows the one-time code of an entry that has one, read-only: a KeePassXC `otp` field (an `otpauth://totp/...` URI) or the KeeTrayTOTP fields (`TOTP Seed`, `TOTP Settings`). It cannot add, change or remove a code, and it cannot read the fields KeePass 2.47+ writes itself (`TimeOtp-*`). The owner wants to move every code out of Google Authenticator into KeyNexa (2026-11-02), on the phone and on the desktop.

A TOTP secret is as sensitive as a password: whoever has it produces the codes forever, until the account's two-factor setup is redone. A QR code that carries it is the same secret in picture form, and a Google Authenticator export carries **all** of them at once.

Constraints:

- The vault stays standard KDBX: KeePassXC, KeePassDX and Keepass2Android must keep reading the codes KeyNexa writes.
- No secret, URI, QR content or camera frame is ever logged, written to a temporary file or kept after the screen closes.
- The `offline` build keeps no `INTERNET` permission; nothing here needs the network.
- No proprietary SDKs (Google ML Kit is not an option: its models are not free software).

## Options

### Where the code is stored

1. **The `otp` field with an `otpauth://totp/` URI, protected**, as KeePassXC writes it. KeePassXC, KeePassDX and Keepass2Android read it.
2. **The KeePass 2.47+ `TimeOtp-*` fields.** Read by KeePass itself; fewer mobile clients write them.
3. **Both.** Two copies of the same secret that can drift apart after an edit in another app.

### How the secret gets in

1. **Paste an `otpauth://` link, or type the Base32 secret** (with advanced settings: algorithm, digits, period). Works everywhere, no new dependency.
2. **Scan the QR code with the camera** (Android): needs the `CAMERA` permission, a camera library (CameraX, Apache-2.0) and a QR decoder (ZXing core, Apache-2.0, pure Java).
3. **Read the QR code from an image file** (a screenshot), on both platforms, with the same decoder: no camera, but the screenshot is the secret and may stay in the gallery.

### Importing from Google Authenticator

Google Authenticator's "Transfer accounts" export shows one or more QR codes with an `otpauth-migration://offline?data=...` URI: a Protocol Buffers message with every account (secret, name, issuer, algorithm, digits, type). The format is not documented by Google; it is known from open-source projects that read it, so it must be parsed defensively.

1. **Decode it with a small, strict, hand-written reader** of the few protobuf fields it uses (varints and length-delimited fields only, with size limits), in `core/vault`.
2. **Add the protobuf runtime.** A large dependency for five fields.
3. **No import:** the user re-enrols every account by hand. Safe, but many accounts make it impractical.

## Decision

1. **Storage: option 1.** KeyNexa writes only the protected `otp` field with an `otpauth://totp/` URI (`issuer`, `secret`, and `algorithm`, `digits`, `period` when they are not the defaults). It **reads** the three formats (`otp`, KeeTrayTOTP and `TimeOtp-*`, in that order). Saving a code removes the other formats from the entry, so an entry never holds two different secrets. Removing the code removes all of them. Earlier versions in the entry's history keep the old secret, as for a password; the history can be cleared.
2. **Input: the three options**, all opt-in inside the entry editor:
   - paste a link or type the secret, on both platforms;
   - scan with the camera on Android, in both builds. `CAMERA` is requested only when the user presses *Scan*, frames are analysed in memory and never saved, and the scanner closes as soon as a valid code is read;
   - open an image file, on both platforms, with a reminder to delete the screenshot afterwards.
   The editor shows the issuer and account, the settings and a live preview of the current code before saving, so a wrong secret is caught before it replaces the old one. After a paste, Android clears the clipboard if it still holds the link.
3. **Import: option 1**, from a vault-level action *Import from Google Authenticator*. The user scans or opens each QR code of the export (the batch counter tells how many are left). KeyNexa lists the accounts found. For each one the user chooses: attach to an existing entry (suggested by matching the issuer and account with entry titles, URLs and user names, never applied without confirmation), create a new entry in a chosen group, or skip. Everything is saved in one go, and nothing is written until the user confirms. HOTP accounts and unknown algorithms (MD5) are listed as not supported and skipped. The decoded batch lives only in memory and is dropped when the screen closes.
4. **Dependencies:** ZXing `core` (QR decoding, Apache-2.0) in a new pure-JVM module `core/qr`, and CameraX (Apache-2.0) in the Android app only. Both are registered with their verified license in [DEPENDENCIES_AND_LICENSES](../DEPENDENCIES_AND_LICENSES.md) and CREDITS before they are used.
5. **Threat T30:** keeping the second factor in the same vault as the password means that whoever opens the vault has both. The app says so once, in the TOTP section of the editor, and suggests keeping the most important accounts (the main e-mail, for example) on a separate authenticator.

### Points the owner decided

1. Camera scanning on Android, which adds the `CAMERA` permission to both builds (recommended: yes, asked only when *Scan* is pressed; the alternative is image files and links only). **Decided: yes (2026-11-02).**
2. Whether the one-time code also shows in the entry list, beside the title (recommended: not now; first the editor and the import). **Decided: not now (2026-12-09).** Reopened on 2026-12-10 and replaced by [ADR-0017](0017-codes-screen.md): a separate codes screen, opened with the fingerprint only.

## Consequences

- Codes written by KeyNexa open in KeePassXC and the mobile KeePass clients; codes written by KeePass 2 are shown as well.
- The Android app gains the `CAMERA` permission (if point 1 is accepted) and two Apache-2.0 dependencies; the desktop gains only ZXing core.
- The Google Authenticator migration reader is new code that handles every secret of the user at once: it gets tests with real-shaped payloads built in the tests, malformed and truncated input, oversized fields and fuzzing, and a security review before it ships.
- Users can leave Google Authenticator. Their two factors then depend on the vault and its copies, which the threat model documents as T30.
