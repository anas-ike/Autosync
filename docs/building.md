# Building

[← Docs](README.md) · [Main README](../README.md)

Plain Java + Android framework. No Gradle, AndroidX, Kotlin, Flutter or React Native.
Build = `javac + aapt2 + d8 + zipalign + apksigner` via `build.sh`
(dependencies: JSch, jcifs-ng, slf4j-api — downloaded by the script).

```bash
git clone https://github.com/anas-ike/Autosync.git
cd Autosync
./build.sh
```

- Min Android 8.0 (API 26), target API 37.
- CI: push to `main` builds an artifact; workflow dispatch with a tag (or `v*` tag) publishes a signed APK to Releases.
- Signing secrets live only in GitHub Actions secrets — never commit keys, tokens, or `google-services.json`.
- Every release uses the same signing key, so updates install over the top.
