# Agents

[CONTRIBUTING.md](CONTRIBUTING.md) owns architecture, constraints, testing and releases. Read it before changing code.

- Memory: a starved Gradle run hangs without output. On a 2 GB orb, stop stray Chrome or agent-browser processes, check `free -m`, and pass `-Dorg.gradle.jvmargs=-Xmx512m` to `./check`. The Kotlin compiler runs inside that heap. Run `assembleDebug compileDebugUnitTestJavaWithJavac`, `testDebugUnitTest verifyCoverage` and `lintDebug` as three `./check` calls; one run with all three can exhaust 2 GB.
- Hidden APIs: read the AOSP source for the supported release before changing `AudioServiceBackend`:
  `curl -s "https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android16-release/<path>?format=TEXT" | base64 -d`

## Agent skills

### Issue tracker

GitHub Issues on meatcar/split-voice. See `docs/agents/issue-tracker.md`.

### Triage labels

The five defaults. See `docs/agents/triage-labels.md`.

### Domain docs

Single-context. See `docs/agents/domain.md`.

### Delivery

Done when pushed to main; ask before pushing (public repo; non-docs pushes release). See `docs/agents/delivery.md`.
