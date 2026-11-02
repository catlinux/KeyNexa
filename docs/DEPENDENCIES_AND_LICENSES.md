# Dependencies and licenses

[English](DEPENDENCIES_AND_LICENSES.md) | [Español](es/DEPENDENCIES_AND_LICENSES.md)

> Research date: **2026-10-13**. Licenses were checked in each project's own `LICENSE` file, build file or Maven Central POM, as cited. Items marked *not verified* could not be confirmed. This is technical research, not legal advice.

## KeyNexa's license and compatibility rule

KeyNexa's own code is licensed under **GPL-3.0-only** with the additional terms of section 7 in [NOTICE](../NOTICE) ([ADR-0001](decisions/0001-license.md)). Every component distributed with the app must be compatible with GPL-3.0:

- Compatible: MIT, BSD, ISC, Apache-2.0, Bouncy Castle License (MIT text), SIL OFL 1.1 (fonts), GPL-3.0, LGPL-3.0.
- Not compatible: GPL-2.0-only, proprietary or "all rights reserved" code, licenses with field-of-use restrictions.
- Each third-party component keeps its own license and notices, listed in [CREDITS.md](../CREDITS.md) when included.

## KDBX libraries evaluated

| Library | License (verified) | Platform | KDBX read/write | Ciphers / KDF | Maintenance (Oct 2026) | Verdict |
| --- | --- | --- | --- | --- | --- | --- |
| [kotpass](https://github.com/keemobile/kotpass) (Maven `app.keemobile:kotpass`) | MIT (`LICENSE.txt`, "Copyright (c) 2021 Denis T.") | JVM (not KMP) | 3.x and 4.x, writes 3.1/4.1 | AES, ChaCha20, Twofish; AES-KDF, Argon2d, Argon2id | 0.13.0 (2025-09-28); single maintainer, who calls it "feature complete" (issue #42, 2026-09-03) | **Selected**, vendored and reinforced ([ADR-0005](decisions/0005-reinforced-kotpass.md)) |
| [KeePassJava2](https://github.com/jorabin/KeePassJava2) | Apache-2.0 | JVM (Java 17 for 3.1.0) | 3.1, 4, 4.1 (open issue: 4.1 written back as 4.0, #114) | AES, ChaCha20; AES-KDF, Argon2d only (from source) | 3.1.0 (2026-10-05), very recent breaking API; recent attachment-integrity fixes | Backup candidate |
| [hudeany/kdbx](https://github.com/hudeany/kdbx) | MIT | JVM | 3.x/4.x | AES, ChaCha20; AES-KDF, Argon2d/id | First Maven release 26.1.5 (2026-10-06), 2 stars | Too young |
| [openkeepass](https://github.com/cternes/openkeepass) | Apache-2.0 | JVM | KDBX 3 only | No Argon2/ChaCha20 | Deprecated by its author | Rejected |
| [keepass-rs](https://github.com/sseemayer/keepass-rs) | MIT | Rust | Reads all; writing is behind the `save_kdbx4` feature and described as experimental | Full | Very active (0.15.2, 2026-10-11); open data-loss issues on attachments/history (#360, #375) | Rejected for now ([ARCHITECTURE](ARCHITECTURE.md)) |
| [gokeepasslib](https://github.com/tobischo/gokeepasslib) | MIT | Go | 3.1/4.0/4.1 | — | Active | Rejected: Go toolchain on Android |
| [kdbxweb](https://github.com/keeweb/kdbxweb) | MIT | JavaScript | — | Argon2 provided externally | Last push 2024-12 | Rejected: wrong ecosystem |
| [KeePassDX](https://github.com/Kunzisoft/KeePassDX) | GPL-3.0-or-later | Android app | — | — | Active | Not a published library; native JNI. Used only as a behavioural reference |
| KeePassXC, Keepass2Android, KeePassium | GPL | C++/C#/Swift | — | — | — | Not usable as JVM libraries |

### kotpass details (selected)

- Single runtime dependency: `com.squareup.okio:okio` 3.15.0, Apache-2.0 ([POM](https://repo1.maven.org/maven2/com/squareup/okio/okio/3.15.0/okio-3.15.0.pom)); plus the Kotlin standard library (Apache-2.0).
- Bundled third-party source inside kotpass, each with its license file in the repository: Kotlin XML Builder 1.9.3 (Apache-2.0), Apache Commons Lang 3.17.0 parts (Apache-2.0), and cryptographic engines ported from Bouncy Castle (Argon2, Blake2b, ChaCha, Salsa20, Twofish) carrying the Bouncy Castle License header (MIT text). These notices must be preserved in KeyNexa's credits.
- No native code. Uses `java.time.Instant` (needs API 26+ or desugaring).
- Since 0.13.0 the KDF can be replaced by a native implementation (issue #38).
- Tests: about 62 test files, crypto test vectors and 7 sample `.kdbx` files; no fuzzing found.
- **Gaps to verify in phase C/D:** unknown XML elements are probably not preserved on save (no field in the model; not tested); performance of pure-Kotlin Argon2 on low-end phones with KeePassXC-sized memory parameters.
- Verified commit: `4e0bd6b6b13e59d48ebe0bd9c06de3f918de6945`.
- Imported into the repository in phase C5 as the Gradle module `:kotpass` (`third_party/kotpass/`): main sources only, upstream license files intact. See its [README](../third_party/kotpass/README.md) for local changes.

## Runtime dependencies in the Android APK

The entries below are the external modules locked for the app's release flavors (`offlineReleaseRuntimeClasspath` and `cloudReleaseRuntimeClasspath`) in [apps/android/gradle.lockfile](../apps/android/gradle.lockfile), grouped by project. Test-only and build-only dependencies are excluded. The vendored `:kotpass` source module is included in the app but is not an external lockfile coordinate; its bundled source licenses are listed below. BOM entries in the lockfile provide version alignment and are not packaged in the APK.

| Project | Locked modules and versions | License |
| --- | --- | --- |
| AndroidX | androidx.activity: activity-compose, activity-ktx, activity 1.10.1; androidx.annotation: annotation-experimental 1.4.1, annotation-jvm and annotation 1.9.1; androidx.appcompat: appcompat-resources, appcompat 1.2.0; androidx.arch.core: core-common, core-runtime 2.2.0; androidx.autofill: autofill 1.0.0; androidx.biometric: biometric 1.1.0; androidx.collection: collection-jvm, collection-ktx, collection 1.5.0; androidx.concurrent: concurrent-futures 1.1.0; androidx.core: core-ktx, core-viewtree, core 1.18.0; androidx.cursoradapter: cursoradapter 1.0.0; androidx.customview: customview-poolingcontainer, customview 1.0.0; androidx.drawerlayout: drawerlayout 1.0.0; androidx.emoji2: emoji2 1.4.0; androidx.fragment: fragment 1.8.5; androidx.graphics: graphics-path 1.0.1; androidx.interpolator: interpolator 1.0.0; androidx.lifecycle: lifecycle-common-java8, lifecycle-common-jvm, lifecycle-common, lifecycle-livedata-core-ktx, lifecycle-livedata-core, lifecycle-livedata, lifecycle-process, lifecycle-runtime-android, lifecycle-runtime-compose-android, lifecycle-runtime-compose, lifecycle-runtime-ktx-android, lifecycle-runtime-ktx, lifecycle-runtime, lifecycle-viewmodel-android, lifecycle-viewmodel-ktx, lifecycle-viewmodel-savedstate-android, lifecycle-viewmodel-savedstate, lifecycle-viewmodel 2.9.0; androidx.loader: loader 1.0.0; androidx.profileinstaller: profileinstaller 1.4.0; androidx.savedstate: savedstate-android, savedstate-compose-android, savedstate-compose, savedstate-ktx, savedstate 1.3.0; androidx.startup: startup-runtime 1.1.1; androidx.tracing: tracing 1.2.0; androidx.vectordrawable: vectordrawable-animated, vectordrawable 1.1.0; androidx.versionedparcelable: versionedparcelable 1.1.1; androidx.viewpager: viewpager 1.0.0 | Apache-2.0 |
| Jetpack Compose | androidx.compose.animation: animation-android, animation-core-android, animation-core, animation 1.9.1; androidx.compose.foundation: foundation-android, foundation-layout-android, foundation-layout, foundation 1.9.1; androidx.compose.material: material-icons-core-android, material-icons-core 1.7.8; material-ripple-android, material-ripple 1.9.1; androidx.compose.material3: material3-android, material3 1.3.2; androidx.compose.runtime: runtime-android, runtime-annotation-android, runtime-annotation, runtime-saveable-android, runtime-saveable, runtime 1.9.1; androidx.compose.ui: ui-android, ui-geometry-android, ui-geometry, ui-graphics-android, ui-graphics, ui-text-android, ui-text, ui-unit-android, ui-unit, ui-util-android, ui-util, ui 1.9.1; BOM 2025.09.00 | Apache-2.0 |
| Compose Multiplatform (JetBrains), through `ui/shared` | org.jetbrains.compose.animation: animation, animation-core; org.jetbrains.compose.annotation-internal: annotation; org.jetbrains.compose.collection-internal: collection; org.jetbrains.compose.foundation: foundation, foundation-layout; org.jetbrains.compose.material: material-ripple; org.jetbrains.compose.material3: material3; org.jetbrains.compose.runtime: runtime, runtime-saveable; org.jetbrains.compose.ui: ui, ui-backhandler, ui-backhandler-android, ui-geometry, ui-graphics, ui-text, ui-unit, ui-util 1.8.2; org.jetbrains.androidx.lifecycle: lifecycle-common, lifecycle-runtime, lifecycle-runtime-compose, lifecycle-viewmodel 2.8.4 | Apache-2.0 (verified in the 1.8.2 POMs). On Android these coordinates only redirect to the AndroidX modules above, at the versions already listed; the one exception is `ui-backhandler-android` (two small classes for the back gesture) |
| Kotlin | `kotlin-stdlib`, `kotlin-stdlib-common` 2.2.21 | Apache-2.0 |
| kotlinx.coroutines | `kotlinx-coroutines-android`, `kotlinx-coroutines-core`, `kotlinx-coroutines-core-jvm` 1.9.0 | Apache-2.0 (documented previously; license for the locked version not re-verified) |
| kotlinx.serialization | `kotlinx-serialization-core`, `kotlinx-serialization-core-jvm` 1.7.3 | To verify |
| kotpass (vendored source) | KDBX engine, version 0.13.0; includes Kotlin XML Builder 1.9.3, parts of Apache Commons Lang 3.17.0 and cryptographic source ported from Bouncy Castle | MIT; bundled XML Builder and Commons Lang Apache-2.0; Bouncy Castle License (MIT text) |
| Okio | `okio`, `okio-jvm` 3.15.0 | Apache-2.0 |
| ZXing core (QR decoding, module `core/qr`) | `com.google.zxing:core` 3.5.4 | Apache-2.0 (the `zxing-parent` 3.5.4 POM and the repository `LICENSE`; its `NOTICE` mentions Barcode4J, also Apache-2.0). Only JUnit as a test dependency. JAR SHA-256 checked against Maven Central on 2026-11-02. Added in 1.17.2; used by the apps from 1.18.0 (desktop) and 1.19.0 (Android) |
| CameraX (Android camera, for scanning QR codes) | `androidx.camera`: camera-core, camera-camera2, camera-lifecycle, camera-view 1.5.3, and pulled in by them camera-video and featurecombinationquery 1.5.3, plus `androidx.concurrent:concurrent-futures-ktx` 1.1.0, `androidx.exifinterface:exifinterface` 1.4.2, `androidx.tracing:tracing-ktx` 1.2.0 and `com.google.auto.value:auto-value-annotations` 1.6.3 | Apache-2.0 (the POM of each module; auto-value through its parent POM). `camera-core` also bundles native code from **libyuv, BSD-3-Clause** (its POM names it; checked in the libyuv repository: `README.chromium` and `LICENSE`), which asks for its notice in binary distributions. Every JAR/AAR/POM SHA-256 was checked against Google's Maven repository and Maven Central on 2026-11-02. Used by the Android editor from 1.19.0, in both builds; the camera is used only when you press *Scan* |
| Guava | `listenablefuture` 1.0 | To verify |
| JetBrains | `annotations` 23.0.0 | To verify |
| JSpecify | `jspecify` 1.0.0 | To verify |
| Manrope (bundled font, not a Gradle module) | `ui/shared/src/commonRes/font/manrope.ttf`, variable font from google/fonts commit `b31870a` | SIL OFL 1.1 (verified in the upstream `OFL.txt`, kept in `third_party/manrope/`; compatible with distribution inside a GPL-3.0 app) |

JUnit 4 is test-only and does not appear in the release configurations. Build tools are listed separately below. The lockfile also contains androidx.compose:compose-bom 2025.09.00, kotlinx-coroutines-bom 1.9.0 and kotlinx-serialization-bom 1.7.3; these are alignment metadata, not APK payloads.

The desktop target of `ui/shared` (`desktopRuntimeClasspath` in [ui/shared/gradle.lockfile](../ui/shared/gradle.lockfile)) uses the same Compose Multiplatform 1.8.2 modules in their desktop form, with Skiko as the graphics layer (Apache-2.0); they will ship with the desktop client and are listed in full when it is packaged. The Windows platform module `platform/windows` adds **JNA 5.19.1** (`net.java.dev.jna:jna` and `jna-platform`, for DPAPI): dual-licensed LGPL-2.1-or-later or Apache-2.0 according to its 5.19.1 POMs; KeyNexa uses it under **Apache-2.0**, compatible with GPL-3.0.

### What the Windows package adds

The MSI and the portable ZIP bundle the Java runtime (built with `jlink` from the JDK that runs the build; the list of modules is in `runtime/release` inside the package) and the desktop runtime classpath above. Checked on 2026-10-19 in the package built from 1.6.0:

| Component | Version | License | Verified in |
| --- | --- | --- | --- |
| Java runtime (Eclipse Temurin JDK 17, OpenJDK) | 17.0.18 | **GPL-2.0 with the Classpath Exception**, plus the notices of the third-party code inside the JDK (`aes`, `asm`, `cldr`, `icu`, `siphash`, `unicode`, `zlib`…) | `runtime/legal/java.base/LICENSE` and the `*.md` notices next to it, shipped intact in the package |
| Skiko (Skia for Kotlin), with its native library `skiko-windows-x64.dll` and `icudtl.dat` | 0.9.4.2 | Apache-2.0 | The Maven POMs of `skiko`, `skiko-awt` and `skiko-awt-runtime-windows-x64` in Gradle's cache. The native library is built from Skia (BSD-3-Clause, "Copyright (c) 2011 Google Inc.", verified in Skia's `LICENSE` on 2026-10-19) and `icudtl.dat` is ICU data (current ICU is under the Unicode License v3, verified in its `LICENSE`; the ICU version inside this file is *not verified*). Skiko's `NOTICE` lists only code from the Android Open Source Project (Apache-2.0) and does not list the libraries Skia itself bundles (FreeType, HarfBuzz, zlib, libpng, Expat…): their licenses and notices are *not verified* and must be checked before the first desktop release |
| Compose Multiplatform desktop modules, Material 3, lifecycle, `okio`, `kotlinx-datetime`, `atomicfu`, Kotlin standard library | as in the lock file | Apache-2.0 | Same as the Android entries above |
| JNA and JNA Platform | 5.19.1 | Apache-2.0 (chosen from the dual license) | See above |
| ZXing core | 3.5.4 | Apache-2.0 | See the Android entry above |

The Java runtime is GPL-2.0 *with the Classpath Exception*, which lets software under any license run on it and be distributed with it; it is shipped as a separate, unmodified runtime with its license text and notices, not merged into KeyNexa's code. This is a technical reading for the owner to confirm, not legal advice. The rule above ("not compatible: GPL-2.0-only") is about code linked into KeyNexa, and does not apply to the runtime.

The installers are not code-signed yet: Windows SmartScreen warns on install, and the SHA-256 of every published file is shown next to it.

### Explicitly avoided

| Component | Reason |
| --- | --- |
| `androidx.security:security-crypto` | Deprecated by Google in favour of the Android Keystore directly |
| `signalapp/argon2` | GPL-3.0 and archived since 2022 |
| UniFFI | Only needed for a Rust core, which is not chosen ([ADR-0005](decisions/0005-reinforced-kotpass.md)); its MPL-2.0 license is GPL-3.0-compatible |
| Any analytics, crash-reporting or ad SDK | Privacy: KeyNexa has no telemetry |

## Build tools

These run only during the build and are not distributed with the app.

| Tool | License (verified) | Source | Notes |
| --- | --- | --- | --- |
| ktlint | MIT | [pinterest/ktlint](https://github.com/pinterest/ktlint) | Kotlin formatting and style, through the ktlint-gradle plugin |
| detekt | Apache-2.0 | [detekt/detekt](https://github.com/detekt/detekt) | Kotlin static analysis |
| Gradle License Report | Apache-2.0 (`LICENSE.txt`) | [jk1/Gradle-License-Report](https://github.com/jk1/Gradle-License-Report) | 3.1.4; the `generateLicenseReport` task |
| Jazzer | Apache-2.0 | [CodeIntelligenceTesting/jazzer](https://github.com/CodeIntelligenceTesting/jazzer) | 0.30.0; coverage-guided fuzzing of the KDBX decoder in the `fuzz` workflow, downloaded as a CLI with a fixed SHA-256; not a Gradle dependency and not distributed with the app |
| keepass-rs and the Rust tool | keepass 0.15.2 MIT; serde, serde_json and sha2 MIT OR Apache-2.0 | [sseemayer/keepass-rs](https://github.com/sseemayer/keepass-rs), [serde-rs/serde](https://github.com/serde-rs/serde), [RustCrypto/hashes](https://github.com/RustCrypto/hashes) | The `tools/kdbx-dump-rs` tool of the `differential` CI job; its Rust dependencies (keepass-rs and theirs) are pinned in `tools/kdbx-dump-rs/Cargo.lock`, and neither the tool nor they are distributed with the app |

## Process for adding a dependency

1. Justify the need in the pull request or commit message.
2. Read its `LICENSE` file at the exact version and check its transitive dependencies.
3. Add it to this document (both languages) and to [CREDITS.md](../CREDITS.md) in the same commit.
4. CI runs a license report and a vulnerability scan on every push and pull request.

## Pending legal questions

- Confirm whether KeePassXC-style merge semantics re-implemented from public documentation raise any concern (expected: no, behaviour is not copyrightable; no code is copied).
- Keep the exact Bouncy Castle and Apache notices from kotpass in the app's "About" screen and in CREDITS when the dependency is added.
