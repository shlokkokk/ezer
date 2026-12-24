# app/libs

Libraries not published on Maven, pinned to a fixed version in the repo. When bumping a version, update the checksum here and `licenses/THIRD_PARTY_NOTICES.md`.

| File | Source | SHA-256 | Size |
|---|---|---|---|
| `sherpa-onnx-2.0.3-static.aar` | https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-static-link-onnxruntime-2.0.3.aar (original name `sherpa-onnx-static-link-onnxruntime-2.0.3.aar`, unmodified) | `7744a3a8f08f017d59c2d8ed8d9b700345561f5abe9f4e06dc6eaef3a0b977b4` | 39,999,115 B |
| `tesseract4android-4.9.0.aar` | https://jitpack.io/cz/adaptech/tesseract4android/tesseract4android/4.9.0/tesseract4android-4.9.0.aar (unmodified) | `bce5d6413a1a5ae3d7240033fbbc851ba3217d0a08d9769400e17a077f42cb2a` | 12,848,454 B |

The sherpa-onnx AAR ships native libraries for four ABIs; `packaging.jniLibs.excludes` in `app/build.gradle.kts` keeps only `arm64-v8a`.

Verify: `shasum -a 256 app/libs/sherpa-onnx-2.0.3-static.aar`

`:device` compiles against the Tesseract AAR and `:voice` against the sherpa-onnx AAR, but neither packs it. `:app` packs both files, so each is in the APK once.
