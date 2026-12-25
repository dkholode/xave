# Xave agent notes

- `ANDROID_HOME`, `JAVA_HOME` and `adb` come from `.claude/toolchain.sh`. Claude Code loads it by itself. In any other harness, start each shell command with `. .claude/toolchain.sh &&`.
- Tests: `./gradlew testDebugUnitTest` from `android/` for Java, and the "Capture tests" step of `.github/workflows/ci.yml` for `capture.js`.
