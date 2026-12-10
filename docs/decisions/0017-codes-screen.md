# ADR-0017: A codes screen opened with the fingerprint only, from a separate copy of the two-factor codes

[English](0017-codes-screen.md) | [Español](../es/decisions/0017-codes-screen.md)

- **Status:** Accepted (2026-12-10, option B chosen by the owner)
- **Date:** 2026-12-10
- **Replaces:** point 2 of [ADR-0016](0016-totp-editing-and-import.md) (the code in the entry list)
- **Extends:** [ADR-0006](0006-biometric-unlock.md) (biometric unlock) and [ADR-0014](0014-windows-hello-quick-unlock.md) (Windows Hello)
- **Adds:** threat T31 of the [threat model](../THREAT_MODEL.md)

## Context

Since 1.20.0 KeyNexa keeps the two-factor codes (TOTP) inside the vault entries, and each code is shown in its own entry. The owner moved their codes out of Google Authenticator and wants the same habit as there (2026-12-10): open one screen with every code, find the one a site asks for, copy it. They want that screen to open with the fingerprint (on the desktop, with Windows Hello: PIN, fingerprint or face) every time, and **never** with the master password, which is too long to type for a code, even when the biometric unlock asks for the password again (every 7 days by default).

The vault itself must keep its protection: after those 7 days, a fingerprint must not open the passwords.

Constraints:

- The vault file stays standard KDBX; nothing about the codes screen goes into it.
- No secret, `otpauth` URI or code is ever logged, written to a temporary file in clear or put in `toString`.
- The `offline` build keeps no `INTERNET` permission.
- No new dependency: the Android Keystore, `BiometricPrompt` and the JCA already in use are enough.

## Options

### A. The same biometric key, without the 7-day rule for the codes screen

The fingerprint unlocks the whole vault as today (ADR-0006), and when it is opened from *Codes* the password re-prompt is skipped and the app shows only the codes.

- Simple: no new storage.
- But after the 7 days the fingerprint still gives the master key to the app, so the rule becomes cosmetic: only the screens keep the passwords out of sight, and one bug in them shows everything.

### B. A separate encrypted copy that holds only the codes

Every time the vault is open, KeyNexa writes a copy of its two-factor codes, and nothing else, encrypted for a hardware key that needs a strong biometric for every use. The codes screen decrypts that copy and never touches the vault.

- The separation is cryptographic: the fingerprint opens the copy, never the vault.
- It is a second copy of the secrets on the device, which can lag behind the vault: a code added on another device appears after the vault is opened once on this one.

### C. No codes screen outside the open vault

The codes screen exists only inside an unlocked vault (fingerprint within the 7 days, otherwise the password).

- Nothing new to protect, but it does not do what the owner asked.

## Decision

**Option B**, opt-in per vault, first on Android, then on the desktop.

### What the copy holds

For each entry of the vault that has a readable two-factor code and is not in the recycle bin: the entry id, its title, its user name, the code issuer and account, the algorithm, the digits, the period and the secret. Also the moment the copy was written. **Nothing else**: no password, URL, note, custom field, attachment or history.

The format is a small binary one written and read by `core/vault` (`CodesSnapshot`), pure Kotlin and tested on its own: a version byte, then length-prefixed fields, read strictly with limits (at most 1000 codes, a secret of 1 to 128 bytes, texts of at most 512 characters of valid UTF-8). A malformed copy is rejected as a whole, never half read. The secrets stay in `ByteArray`s and are zeroed when they are no longer needed.

### How it is encrypted (Android)

Envelope encryption, so the copy can be refreshed without a fingerprint and read only with one:

1. **Codes key:** one RSA-2048 key pair per vault in the Android Keystore, alias `keynexa.codes.` plus a hash of the vault location (as `BiometricStore.aliasFor`, never the location itself). The private key can only decrypt, with `setUserAuthenticationRequired(true)`, an authentication for **every** use with `BIOMETRIC_STRONG` only (no screen-lock PIN as an alternative), `setInvalidatedByBiometricEnrollment(true)`, `setUnlockedDeviceRequired(true)` and StrongBox when the device has it (falling back to the TEE, as `BiometricKeys` does). Padding RSA-OAEP with SHA-256 and MGF1-SHA-1, the combination every Keystore accepts.
2. **Writing** (no prompt): a fresh random AES-256 data key and 12-byte IV; the snapshot is encrypted with AES-GCM, with `KeyNexa codes v1` and the alias as associated data; the data key is wrapped with the **public** key, which needs no authentication. The file holds the format version, the wrapped data key, the IV and the ciphertext. The data key and the plaintext snapshot are zeroed right away.
3. **Reading:** a `BiometricPrompt` with a `CryptoObject` around the private-key cipher unwraps the data key, which decrypts the snapshot; then the data key is zeroed.
4. **Where:** `noBackupFilesDir/codes/<alias>.codes`, excluded from backup like the biometric unlock files. It is replaced atomically: the new ciphertext goes to a file in the same directory that is then renamed; nothing in clear is ever written.

### When it is written and deleted

- **Written** while the vault is open and the option is on: after each unlock (with the password or the fingerprint), after each successful save, and after the vault is reloaded because the file changed. Off the main thread; a failure leaves the previous copy and is shown as a notice, never with a value.
- **Turned on** in *Settings → Codes with fingerprint* for the open vault, offered only when the device has a strong biometric. Turning it on creates the key and writes the copy.
- **Deleted** with its key when the option is turned off, when the vault is removed from the list, and when the key is no longer usable (new fingerprints enrolled, screen lock removed: `KeyPermanentlyInvalidatedException`) or the copy does not decrypt or parse. Then the app says to open the vault once with the master password, which writes it again.
- **Independent** of the biometric unlock: it does not read or extend the moment the password was last typed, and turning one off does not turn the other off.

### The codes screen

- **Entry points:** a *Codes* button on the vault list when at least one vault has a copy; a launcher shortcut *Codes* (long press on the icon); and *Codes* in the menu of an open vault, which shows the same screen from the open vault, with no prompt and no copy needed.
- **Opening without the vault:** the fingerprint is asked **every time** the screen opens. With several vaults that have a copy, the user picks one first. A cancel goes back.
- **Content:** one row per code with the title, issuer and account, the current code and its countdown, and a search field. Tapping a row copies the code, as a sensitive clip cleared by the clipboard timer (ClipboardGuard). A line says when the copy was written, so an old copy is visible. No editing and no link to the entry: the vault is still locked.
- **Lifetime:** the decrypted codes live in memory only while the screen is in front. Leaving it, or the app going to the background, zeroes them and closes it, whatever the auto-lock setting says. Screen-capture protection follows the same setting as the rest of the app.

### Desktop

The same snapshot format and screen, with Windows Hello instead of the fingerprint. ADR-0014 keeps its Hello secret only in memory, so the desktop needs a persistent key: a software RSA key pair whose private key is encrypted with a key derived (HKDF-SHA256, as in ADR-0014) from a Hello signature of a random challenge stored next to the copy. Refreshing uses only the public key; reading asks for Hello. This depends on Hello signatures being deterministic for the same challenge (RSA PKCS#1 v1.5, as documented for `KeyCredential`), which a **spike must confirm before** the desktop step. If it does not hold, the desktop part stops and this record is amended.

**Desktop details (2026-12-10):** the key file sits next to the copy and holds the public key in clear, the challenge, and the private key sealed with AES-256-GCM under `HKDF-SHA256(signature, challenge, "KeyNexa codes key v1")`, with the alias and the public key in the associated data. Hello uses the quick unlock's credential; the separate random challenge and the `info` text keep the two uses apart. Unlike Android, a missing or unreadable key is not recreated silently, since that needs Hello: the settings offer to turn the option on again. There is no launcher shortcut on the desktop yet. The decrypted codes close when the user goes back, the window is minimised, Windows locks or suspends, or after the idle time of the settings. Another process of the same Windows user could replace the public key so that the next refresh encrypts for its own key; that falls under T23, like reading the process memory.

**Spike result (2026-12-10):** it holds. On the owner's PC, with a test credential of its own (`KeyNexa.QuickUnlock.Probe`), the same random challenge was signed in two separate processes with the PIN: both signatures were 256 bytes and their SHA-256 tags matched; the probe printed only the tags, never the signatures (`helloProbe --args="persistencia <file>"`). On 2026-10-19 two signatures in one process had already been byte-identical (ADR-0014). A new Hello key (PIN reset, Hello removed and set up again) signs differently: the copy then fails its GCM check and is treated as an unreadable copy, deleted and written again at the next unlock with the master password, as on Android.

## Consequences

- The owner opens every code with the fingerprint alone, while the passwords keep their rule.
- There is a second copy of the two-factor secrets on the device, outside the `.kdbx`. It is protected by a key that never leaves the secure hardware and needs a strong biometric for each use, it is not backed up, and it is deleted when the option is turned off or the vault is removed. Threat T31 records what is left.
- The copy can be older than the vault: codes added or removed elsewhere show up after the next unlock on this device. The screen says when it was written.
- Changing the vault's master password does not affect the copy; enrolling a new fingerprint deletes it until the next unlock with the password.
- New code in `core/vault` (the snapshot reader, which handles every secret at once) gets tests with malformed, truncated and oversized input and fuzzing, and the whole feature gets a security review before it is published.
