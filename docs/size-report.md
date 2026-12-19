# Vajra app size report (Dec 19 2026)

Measured on the published APK `vajra-86.apk` (build 86, before these changes): **114.7 MB** download, 130 MB unpacked,
537 files. 85% of it was native libraries, not Vajra's own code.

## What was inside (unpacked size)

| Part | Size | What it is |
|---|---|---|
| `lib/x86_64` | 41.1 MB | PC/emulator copies of the native libraries |
| `lib/arm64-v8a` | 34.2 MB | Modern phones (64-bit ARM) |
| `lib/armeabi-v7a` | 15.8 MB | Older and cheaper phones (32-bit ARM) |
| `lib/x86` | 11.6 MB | Old 32-bit emulators |
| `classes*.dex` | 19.3 MB (7.4 MB packed) | All Java/Kotlin code, mostly libraries; not shrunk |
| `assets/mermaid.min.js` | 3.6 MB | Diagram tool (DiagramActivity) |
| `assets/mlkit-google-ocr-models` | 2.5 MB | Text recognition models (Latin, Devanagari, Bengali) |
| `res` | 1.5 MB | Icons, fonts (Rajdhani Bold and SemiBold, 0.4 MB each) |

Per ABI, the big native libraries are the on-phone AI runtime (LiteRT-LM: `libLiteRt`, `liblitertlm_jni`,
`libLiteRtClGlAccelerator`, about 23 MB on arm64) and ML Kit text recognition (`libmlkit_google_ocr_pipeline`,
about 11 MB on arm64).

## Done (Harshad chose these, Dec 19 2026)

1. **ARM-only phone app** (`ndk.abiFilters` arm64-v8a + armeabi-v7a): -52.7 MB. Nothing changes on any phone. The emulator
   tests get their own x86_64 build (`-Pvajra.abis=x86_64`), published by android.yml to the `latest-emulator` release.
2. **Unused font** `rajdhani_semibold.ttf` removed (only Bold is used, for the wordmark): -0.4 MB. It stays in git history.
3. **Code shrinking (R8)**: tried and switched OFF the same day, because that build lost screen access on Harshad's phone. It was on with keep rules for Vajra's own classes, LiteRT-LM and ML Kit (`proguard-rules.pro`),
   no obfuscation: a few MB. Watch on the phone: text recognition (tap by text seen on screen, "read the screen" on an
   image) and the on-phone model (offline mode). If either breaks, widen the keep rules or set `isMinifyEnabled = false`.

## Possible later, not done

| Option | Saves | Cost |
|---|---|---|
| Text recognition from Google Play services (unbundled ML Kit) | ~20 MB | Phones without Google Play (e.g. newer Huawei) lose screen reading |
| Drop the on-phone AI (LiteRT-LM) | ~23 MB arm64 + ~9 MB v7a | No offline model; conflicts with the local-model plan |
| Drop 32-bit phones (armeabi-v7a) | ~16 MB | Older/cheaper phones can't install it |
| Load the diagram tool's script from the web | 1.2 MB packed | Diagrams need the internet |
| Split APKs per ABI (Play Store App Bundle) | the other ABI's libs | Only once the app is on Play |

The Kotlin code itself is small (about 15k lines) and every file is in use: removing features saves kilobytes, not megabytes.
