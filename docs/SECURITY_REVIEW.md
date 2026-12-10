# Security review

[English](SECURITY_REVIEW.md) | [Español](es/SECURITY_REVIEW.md)

Four reviews are kept here. The first is the final review before the Android 1.0 (step B3 of the roadmap and the code part of step Z), done on 2026-10-18 on version 0.33.3; the fixes it led to are in 0.33.4 to 0.33.11. The second, [review of the desktop client](#desktop-review-2026-10-27), covers what came after it, the third, [review of the two-factor codes and the updates](#two-factor-codes-and-updates-review-2026-12-09), what came after that, and the fourth, [review of the codes screen](#codes-screen-review-2026-12-10), the copy of the codes opened with the fingerprint.

## Scope and method

- **Code:** every module of the repository: `core/vault`, `core/kdbx`, `core/sync`, `platform/android`, `platform/cloud`, `apps/android` (main, `offline` and `cloud` sources), the vendored `third_party/kotpass` (only where it touches untrusted input and the local changes), and the CI and release workflows. About 15,000 lines of KeyNexa code and 10,000 of vendored code.
- **How:** a manual read by risk (secrets in memory and on disk, safe save and recovery, cloud, Android surface, vendored parser, supply chain) and automated searches over the whole code for logging, `http://`, insecure randomness, exported components, temporary or world-readable files and passwords held as `String`. Every fix came with a test, and a test that failed before the fix where that was possible.
- **Device:** a Pixel 10 Pro (Android 17) over adb with the fictitious vault `prova-nube`: unlocking with the keypad and the system keyboard, wiping on background, background lock, cloud copy to Backblaze B2, recovery of a stranded unsaved copy, large text. The connection dropped during the review; the checks still pending are listed below.
- **Who:** an AI model (Claude Opus) working for the owner. It is a documented review, **not an independent external audit**; the roadmap asks for one of the two before 1.0, and a second, independent opinion (another model or a person) is recommended.

## Findings fixed

| # | Severity | Area | Finding | Fixed in |
| --- | --- | --- | --- | --- |
| R1 | Medium | Cloud | Two vaults with the same name shared one cloud folder and one "copies to keep" count, so uploads of one could rotate away every copy of the other. | 0.33.4 |
| R2 | Medium (JVM), low (Android) | Vendored parser | The XML parser bundled with kotpass resolved external entities on the JVM (XXE). A hostile XML key file could read a local file into the key or reach the network. `THREAT_MODEL` T11 already claimed this was disabled; it was not. Android's parser did not load them, but the desktop clients will run on the JVM. | 0.33.7 |
| R3 | Medium | Release | The release job ran the build (Gradle, plugins, dependencies, third-party actions pinned by tag) on the same machine where it later decoded the signing key, and it did not check that the offline APK has no Internet permission, a check the plan assumed. | 0.33.6 (proved by the next tag) |
| R4 | Low to medium | Sync | A conflict copy's unencrypted header could ask for a huge key derivation within the engine's absolute limits; it was decrypted on every open on the thread that also saves. | 0.33.5 |
| R5 | Low | Keypad | With a screen reader on, the KeyNexa keypad would speak every key, while the system keyboard follows Android's setting not to speak passwords. | 0.33.3 |
| R6 | Low | Save | A save that failed cleanly left its private unsaved copy unseen after the app was closed, and copies of failed attempts were never deleted after a later save succeeded. | 0.31.0 |
| R7 | Low | Entry | *Open URL* was offered for any address but only http and https open; a phone without a browser would crash on it. | 0.33.8 |
| R8 | Low | Accessibility | Buttons with a fixed height cut their label with large text (*Unlock with biometrics*). | 0.33.1 |
| R9 | Info | CI | The intermittent failure of the keepass-rs job was Gradle dependency verification of a POM without checksum, not an interoperability difference. | 0.33.9 |

**Regression caused by this review:** the first version of the R2 fix (0.33.7) also set `isExpandEntityReferences = false`, which on Android breaks the predefined XML entities every vault contains, so every vault read as damaged. Unit tests run on the JVM and did not catch it; the phone did. Fixed in 0.33.11, keeping the protection against external entities.

Also hardened during the same days, before this review: touches are ignored under other apps' windows (0.30.5), the unlock screen quietly mentions a keyboard or accessibility service that does not come with the system (0.31.0), and master passwords are typed with the KeyNexa keypad (0.32.0 to 0.33.0; [ADR-0010](decisions/0010-in-app-password-keypad.md)).

## Accepted risks and open points

| # | Severity | Point | Decision |
| --- | --- | --- | --- |
| A1 | Low | The cloud secret key is held as a `String` while in use, and the serialized credentials are not wiped after sealing. | Accepted: they are encrypted at rest with a non-exportable Keystore key; JVM strings cannot be wiped reliably anyway. |
| A2 | Low | The S3 answer check for `<!DOCTYPE` reads the bytes as Latin-1, so a UTF-16 document would pass it. | Accepted: the server is the one the user configured, over HTTPS, and Android's parser does not load external entities; the parser hardening still applies. |
| A3 | Low | The size of an S3 answer is not bounded. | Accepted: same trust as A2. |
| A4 | Info | Cloud object names show the sanitised vault name (T20). | Documented; the user can choose a neutral name. |
| A5 | Info | `ci.yml` and `fuzz.yml` use actions pinned by tag. | Accepted for now: those jobs hold no secrets. Pin them when the tooling is updated. |
| A6 | Low | `BiometricStore.save` is not atomic (from the 0.10.2 review). | Accepted: a broken blob ends in the password prompt and is deleted. |
| A7 | Residual | An accessibility service or a compromised system can still read what is typed or shown (T22). | Out of scope for an app; mitigated by the quiet notice, the key file option and 2FA. |

## Checks on the phone

Done on 2026-10-18 after the connection came back (version 0.33.11):

- **Killing the app during a save:** 13 forced stops between 0.4 and 4.4 seconds after *Save*. Before the write the edit in progress is lost and the file is untouched; after it the edit is saved. The file was never damaged. The write itself lasts a few milliseconds and could not be hit from adb; recovery after a torn write stays covered by the fault-injection tests (AC3).
- **One variant over the other:** `offline` installed over `cloud` keeps vaults and settings and shows no cloud option; `cloud` installed back keeps the cloud setup, and a copy uploads to Backblaze B2 with the new folder of R1.
- **Clearing an entry's history:** 10 previous versions to 0, still 0 after locking and opening again.
- **Screen reader:** with TalkBack on, the unlock screen offers the system keyboard and no keypad. TalkBack was turned off again and the accessibility settings restored.

- **The "other password" dialog of a conflict copy:** a copy of `prova-nube` re-encrypted with another password and one more entry (made with `keepassxc-cli`). The dialog opens with the KeyNexa keypad and no system keyboard; a wrong password is refused with a clear message; the right one merges the copy (the new entry appears and the vault saves), and *Delete the copies* removes the file.

Postponed by the owner, not blocking 1.0: biometric unlock on a phone without StrongBox and on API 26–29, and Argon2 on a modest phone.

## Desktop review (2026-10-27)

Done on version 1.11.2; the fixes are in 1.11.2 and 1.11.3.

- **Scope:** everything added since 0.33.11, about 15,300 lines of production Kotlin: `platform/windows` (DPAPI, clipboard, capture guard, session and power events, Windows Hello over WinRT), `platform/desktop` (file storage, settings, clipboard timer, cloud stores, the quick-unlock policy), the stores of `platform/jvm`, the cloud synchronisation in `core/sync`, `core/session` and `platform/cloud`, the unlock, clipboard and quick-unlock wiring of `apps/desktop`, the user name suggestions, and the `windows` job of the release workflow.
- **How:** the same method as above. Screens that never touch a secret were only skimmed, not read line by line.
- **Who:** the same AI model (Claude Opus) for the owner; again **not an independent review**.

### Findings fixed

| # | Severity | Area | Finding | Fixed in |
| --- | --- | --- | --- | --- |
| R10 | Medium | Windows Hello | While waiting for the PIN, the code that brings the Hello prompt to the front ran every 150 ms for up to five minutes, with a synthetic Alt press each time. A user who switched to another window was pulled back, and typing meant for that window could reach the PIN box, where wrong attempts count towards the Hello lockout. Now it stops once the prompt is in front, or after five seconds. | 1.11.2 |
| R11 | Low to medium | Sync | A copy downloaded from the cloud was decrypted without the key-derivation cost limit that R4 gave conflict copies, so whoever could write to the bucket could keep the thread that also saves busy for a long time. Both paths now share one limit, with a test that fails without it. | 1.11.3 |

### Accepted risks and open points

| # | Severity | Point | Decision |
| --- | --- | --- | --- |
| A8 | Low to medium | On the desktop the system keyboard is the default, and with it the master password lives in Compose `String`s, one per keystroke, that cannot be wiped and stay in memory until the collector reuses it. The same goes for the password of the conflict-copy dialog. A dump of the process, a crash dump, the page file or the hibernation file can hold them. ADR-0014 claimed that a dump of the locked process held only ciphertext; that holds for what the quick unlock keeps, not for these leftovers, and the ADR now says so. | Accepted for now (JVM strings cannot be wiped reliably, and on Android the keypad is the default). Follow-up in the [to-do list](../TODO.md): a wipeable master-password field on the desktop. |
| A9 | Info | The per-user install folder is writable by the user, so code running as that user could replace the program files. | Same as T23: a compromised session is out of scope. |
| A10 | Low | The MSI and the ZIP are not signed, and their SHA-256 comes from the same release, so it proves the download, not who built it. | Open: decision D9 and the automatic-updates ADR. |
| A11 | Info | The `windows` release job installs WiX from Chocolatey, without a fixed version, when the runner lacks it. | Accepted: that job holds no secrets and the files are built from the tagged source; pin it if the runner ever stops shipping WiX. |
| A12 | Info | While the Hello prompt is raised, KeyNexa allows any process to take the foreground (`ASFW_ANY`) and sends a synthetic Alt press. | Accepted: it only lasts until the prompt is in front (at most five seconds) and changes focus, nothing else. |

### Checked without findings

- **Data at rest:** only encrypted KDBX bytes reach the vault file, the private copies and the cloud; writes go to a temporary file in the same folder, forced to disk and moved into place; the data folder is `%LOCALAPPDATA%\KeyNexa`, readable only by the user. The save journal holds fingerprints and references, never content.
- **Cloud credentials:** sealed with DPAPI for the current user, with KeyNexa's own entropy and a version byte; a damaged blob opens as nothing.
- **Clipboard:** the marks that keep a secret out of the clipboard history and the cloud clipboard are put before the text; the clear only empties the clipboard while it still holds KeyNexa's copy; lock and exit clear it at once; the copied array is wiped.
- **Locking:** Win+L and suspend reach the app through a hidden window on its own thread; a failing callback cannot stop the watch.
- **Network:** HTTPS only (plain HTTP only in tests), redirects never followed, the XML parser of the S3 answers refuses DTDs and external entities, and synchronisation errors are stored as closed kinds, never as messages.
- **Quick unlock:** HKDF-SHA256 over the JCA's HMAC, checked against RFC 5869; AES-256-GCM with the vault location and arming time as associated data; signature, key and plaintext wiped on every path; nothing logged; a Hello error, a failed decryption, another vault, the time limit or changed credentials disarm it.
- **Logging:** the only output is the uncaught-exception handler, which prints the exception class and its stack, never its message.
- **Release:** actions pinned by commit, the `windows` job holds no secrets, and the MSI is installed and removed on the runner before it is published.

### Still to check by hand

Locking on Win+L and on suspend, the quick unlock on a machine without Windows Hello (the option must stay hidden), and an MSI installed over an earlier one.

## Two-factor codes and updates review (2026-12-09)

Done on version 1.20.0; the fixes are in 1.20.1. It closes the security part of step 7 of the two-factor plan and step 5 of the automatic-updates plan.

- **Scope:** the two-factor code of 1.17.0 to 1.20.0 (`Totp`, `TotpEdit`, `AuthenticatorMigration`, `AuthenticatorImport` and `AuthenticatorMatch` in `core/vault`; `core/qr`; the code sections of both editors, the camera scanner and both import screens) and the automatic updates of 1.12.0 to 1.14.0 (`core/update`, `platform/update`, the Windows install, the Android `cloud` installer and the publish job of the release workflow).
- **How:** the same method as above, with the secret's path followed from where it enters (paste, typing, picture, camera, export) to the vault, and the update's path from the channel to the installer.
- **Who:** the same AI model (Claude Opus) for the owner; again **not an independent review**.

### Findings fixed

| # | Severity | Area | Finding | Fixed in |
| --- | --- | --- | --- | --- |
| R12 | Medium | Import (desktop) | The import dialog closed even when the vault refused the save because another save was running: the choices were lost without a word, and the user could then delete the codes from Google Authenticator believing they were safe. It now stays open, as the entry editor does. | 1.20.1 |
| R13 | Low | Picture (desktop) | *Open image…* decoded the whole picture before checking its size, so a small file that declares a huge picture could exhaust the memory and close the app. The size is now read from the header first, with a test. | 1.20.1 |
| R14 | Low | Camera (Android) | The scanner preview used a `SurfaceView`, a separate layer that older Android versions do not always cover with `FLAG_SECURE`, so a screen capture could show the QR code, which is the secret. It now uses a `TextureView`, drawn inside the protected window. | 1.20.1 |
| R15 | Low | Export reader | The decoded export, which holds every secret in clear, and the secrets of skipped accounts or of a rejected batch stayed in memory without being zeroed. They are zeroed now; the text of the link itself cannot be (A13). | 1.20.1 |
| R16 | Low | Leaving the desktop | The vault thread is a daemon, so closing the window, or the restart that installs an update, right after an edit could end the process before that edit's save started, and the edit was lost (a save already running is recovered by the safe-save pipeline). Leaving now waits up to 30 seconds for the queued work. | 1.20.1 |

### Accepted risks and open points

| # | Severity | Point | Decision |
| --- | --- | --- | --- |
| A13 | Low | A two-factor secret passes through text the JVM cannot wipe: the pasted link, the text of a QR code, the Base32 field, and the entry's `otp` field, like any field value. | Accepted, for the reasons and with the limits of A8 and T3. |
| A14 | Info | A pasted `otpauth` link can stay in the clipboard history (Win+V on Windows, the history of some Android keyboards): KeyNexa empties the current clipboard but cannot reach the history. | Accepted: scanning or opening a picture avoids the clipboard. |
| A15 | Medium | The update key (`UPDATE_SIGNING_KEY`) and the APK signing keystore are repository secrets of GitHub Actions. Whoever takes over the GitHub account, or any token allowed to change workflows, can push a tag with a modified release workflow and sign anything with both. ADR-0015 claimed that a stolen account alone could not deliver an update; that was too strong: the update key protects against a replaced release file, a tampered download and a hostile network, not against the account. | **Accepted by the owner on 2026-12-09 (option a):** the GitHub account is the root of trust and is protected as such: a hardware second factor, no tokens with the `workflow` scope, and the SSH keys that can push to the repository kept only on the owner's machines. ADR-0015 is corrected (1.20.1). Signing the manifest by hand on the owner's computer, with the key never in GitHub, stays as the next step if releases become frequent or the threat grows. |
| A16 | Info | A manifest has no expiry, so whoever controls the update channel can keep serving the last signed one and hold users on an old version without notice; anything older is refused. | Accepted: the releases page still shows newer versions. |
| A17 | Info | A download has a time limit for each read but none in total, so a slow server can keep it going; its size is bounded. | Accepted. |

### Checked without findings

- **Two-factor core:** RFC 6238 vectors; the `toString` of every result hides secrets, accounts and codes; reading never throws; saving leaves a single protected `otp` field and removes the other formats; codes and history follow the normal save.
- **Export reader:** a strict, hand-written protobuf reader with limits on the link, the decoded data, the accounts, the secrets and the names; nested messages cannot read outside their field; varints, field numbers and wire types are checked; fuzz and truncation tests.
- **Pictures and camera:** the size is checked before pixels are allocated (Android shrinks a large picture while decoding); pixels and camera frames are zeroed after use and nothing reaches the disk; `CAMERA` is asked only when *Scan* is pressed, and the scanner stops at the first valid code; the `offline` build still has no `INTERNET`.
- **Import:** nothing is written until the user confirms, everything goes in one save, a different existing code asks first, and the secrets are zeroed when the screen closes; the save runs the change at once, so zeroing cannot reach a pending write.
- **Clipboard and logging:** a pasted link is cleared if it is still there; nothing in this code logs.
- **Updates:** the signature is checked before the manifest is read; a strict manifest parser; only newer versions are offered, and anything older than the highest version seen is refused; HTTPS only, each redirect checked against GitHub's hosts; size limits; the SHA-256 is checked after the download and again before installing; `msiexec` from the system folder, without a shell; on Android the result receiver is not exported, the pending intent is explicit, and the package name, the version and the signing certificates are compared before the system installer, which checks them again; the public key in the workflow matches the app's; the key file is removed at the end of the job, also on failure.

### Still to check by hand

- Two-factor codes on the phone: the Android editor (1.19.0), the import (1.20.0), a dense QR code, and a screen capture with the scanner open, which must come out black.
- Updates end to end: an installed release offering and installing the next one on Windows and on Android, including an install while a save is queued.

## Codes screen review (2026-12-10)

Done on version 1.22.0; the fixes are in 1.22.1. It closes step 6 of the codes-screen plan ([ADR-0017](decisions/0017-codes-screen.md)) and the Android part of T31.

- **Scope:** the codes copy and the codes screen of 1.20.4 to 1.22.0: `CodesSnapshot` in `core/vault`; `CodesCrypto`, `CodesKeys`, `CodesStore` and `CodesCopy` in `apps/android/.../security`; `CodesScreen` and `LockedCodes` in `ui/codes`; the *Codes with fingerprint* switch, the *Codes* button, the launcher shortcut and its intent in `MainActivity`.
- **How:** the same method as above, with the secret followed from the open vault to the encrypted file and from the file, after the fingerprint, to the screen and the clipboard; every failure path of the Keystore and the files was read for what it leaves on disk and in memory.
- **Who:** the same AI model (Claude Opus) for the owner; again **not an independent review**.

### Findings fixed

| # | Severity | Area | Finding | Fixed in |
| --- | --- | --- | --- | --- |
| R17 | Low | Codes copy | The copy is written in a coroutine scope without an exception handler. An undeclared failure of the Keystore, the files or the launcher's shortcut service would end the process, and again at every unlock, which refreshes the copy. Such a failure is now reported as *key unavailable* and the queue goes on, with a test. | 1.22.1 |
| R18 | Low | Codes screen | Opening the codes caught only `GeneralSecurityException` when preparing the key, so a `ProviderException` from a failing Keystore closed the app at each tap on *Codes*. It is now handled like an unusable key. | 1.22.1 |

### Accepted risks and open points

| # | Severity | Point | Decision |
| --- | --- | --- | --- |
| A18 | Low | The public key encrypts without a prompt, so code that can write to the app's private folder could replace the copy with a forged or older one; it still cannot read it. | **Accepted by the owner on 2026-12-10**: writing there means the app's sandbox is already broken (T22). |
| A19 | Info | The shortcut's action reaches the exported main activity, like the launcher's own intent, so another app can bring KeyNexa to the fingerprint prompt of the codes; that ends an edit in progress that was not saved. It learns nothing and the fingerprint is still asked. | **Accepted by the owner on 2026-12-10**. |
| A20 | Info | With *Allow screenshots* on (off by default), the recents thumbnail can show the codes screen, as it can any vault screen. | **Accepted by the owner on 2026-12-10**: the owner's choice. |
| A21 | Info | An entry whose title, user name or account is longer than the copy allows (512 characters), or whose secret is outside 1 to 128 bytes, is left out of the copy without a notice. | **Accepted by the owner on 2026-12-10**: its code still shows in the open vault; a notice can come later. |

### Checked without findings

- **Key:** RSA-2048 in the Android Keystore, decrypt only, `BIOMETRIC_STRONG` for every use (no PIN or pattern instead), invalidated when fingerprints are enrolled, usable only on an unlocked device, StrongBox when there is one. The prompt carries a `CryptoObject`, so the key itself checks the fingerprint, not a callback the app could be fooled into.
- **Envelope and format:** a fresh AES-256 key and IV for each write, associated data bound to the vault's alias, a strict parser with fixed lengths that rejects a damaged file as a whole, and the data key and the plaintext zeroed; the snapshot format is the one of step 3, strict, bounded and fuzzed.
- **Storage:** `noBackupFilesDir` (outside backup and device transfer), atomic rename, file names from a hash of the location, nothing in clear on disk.
- **Lifecycle:** turning the option off or removing the vault deletes the key, the copy and the mark; an invalidated key or an unreadable copy deletes the copy and the key and keeps the option; writes run in the order they were asked; the copy follows the open vault by identity.
- **Screen:** only codes, never secrets or passwords; a copied code is a sensitive clip with the clipboard timer; the decrypted snapshot is zeroed when the screen leaves and when the app stops, which also cancels a pending prompt; the vault that is already open shows its live codes.
- **Shortcut:** dynamic, present only while a copy exists, and its intent carries no vault, location or code; a recreated activity does not repeat it.
- **Logging:** nothing in this code logs.

### Checked on the phone

Over adb with a fictitious vault, on 2026-12-10: the codes match the desktop's; the encrypted file (522 bytes) holds nothing in clear; with the vault locked, the fingerprint opens the codes and the date of the copy shows; *Cancel* goes back to the start; going to the background closes the codes; the shortcut exists only with a copy and asks for the fingerprint. The two-factor hand checks of the previous review (editor, import, dense QR code, black capture with the scanner open) were also done that day.

### Still to check by hand

- Enrolling a new fingerprint: the copy must be refused with its message, and written again at the next unlock with the master password.
- The choice of vault, with two vaults that keep a copy.
- Updates end to end, as in the previous review.

### Desktop part (2026-12-10)

Done on version 1.24.0, after the desktop steps of the plan (1.22.2 to 1.24.0): the move of the copy to `platform/jvm`, `DesktopCodesKeys` in `platform/desktop`, and the switch, the codes screen and the locked flow in `apps/desktop`. A spike first confirmed that a Windows Hello signature of one challenge is the same across processes (ADR-0017). No finding needed a fix.

| # | Severity | Point | Decision |
| --- | --- | --- | --- |
| A22 | Low | The public key in `<alias>.key` is in clear and refreshing uses it without Hello, so another process of the same Windows user could replace it, and the next refresh would encrypt the codes for its own key. | **Pending the owner's decision** (proposed: accept). Such a process can already read KeyNexa's memory and private data (T23); the associated data still stops a replaced public key from opening the real private key. |
| A23 | Info | After Hello, the private key is a JCA object and the decrypting cipher holds it until the garbage collector frees it; neither can be zeroed. | **Pending the owner's decision** (proposed: accept), as A8 and A13: the PKCS#8 bytes, the signature and the derived key are zeroed, and the cipher is used once. |
| A24 | Info | The idle check of the locked codes screen runs every 15 seconds, so the screen can stay up to 15 seconds past the idle time. | **Pending the owner's decision** (proposed: accept). |
| A25 | Info | The codes and the quick unlock share the Windows Hello credential. Resetting or removing Windows Hello makes the codes copy unreadable: it is deleted at the next attempt and comes back after turning the option on again. | **Pending the owner's decision** (proposed: accept): it is the desktop counterpart of the fingerprint invalidation on Android. |

**Checked without findings:** the key file has a strict parser (version, lengths, total size, a valid X.509 public key) and is replaced atomically; the private key is sealed with AES-256-GCM under HKDF-SHA256 of the Hello signature, with the alias and the public key in the associated data; a cancel or a Hello failure deletes nothing, and only an unreadable key or copy is invalidated; the Hello credential is created only when missing and never deleted or replaced (`FailIfExists`), so turning off the quick unlock leaves the codes working; the decrypted codes are zeroed when the screen leaves, when the window is minimised, when Windows locks or suspends (whatever the vault settings), and after the idle time; a copied code goes through the sensitive clipboard; the switch appears only with Hello and an open vault; nothing logs.

**Still to check by hand (desktop, with the owner's PIN):** turning the option on asks for Hello and leaves `<alias>.key` and `<alias>.codes` in `%LOCALAPPDATA%\KeyNexa\codes` with nothing in clear; the *Codes* button of the home opens the codes with Hello and the codes match the phone; cancelling goes back; minimising closes them; the option off deletes the key and the copy.

## Verdict

No high-severity finding is open in any of the four reviews. The Android 1.0 shipped after the first one. The owner accepted point A15 (option a). For the desktop to leave pre-release: the hand checks above, decision D9, A8's follow-up, and the independent review the roadmap asks for (another model or a person), which none of these reviews is.
