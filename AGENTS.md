# Agents

[CONTRIBUTING.md](CONTRIBUTING.md) owns architecture, constraints, testing and releases. Read it before changing code.

- Memory: a starved Gradle run hangs without output. On a 2 GB orb, stop stray Chrome or agent-browser processes, check `free -m`, and pass `-Dorg.gradle.jvmargs=-Xmx768m` to `./check`. The Kotlin compiler runs inside that heap.
- Hidden APIs: read the AOSP source for the supported release before changing `AudioServiceBackend`:
  `curl -s "https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android16-release/<path>?format=TEXT" | base64 -d`
