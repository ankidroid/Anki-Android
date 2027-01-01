# AGENT.md — Anki-Android

This file provides guidance for AI coding agents working on the Anki-Android repository.

## Repository Overview

AnkiDroid is an open-source Android flashcard app. It is written primarily in Kotlin and Java, built with Gradle, and targets Java 21.

**Path:** `/home/am_fasih/GSOC/Anki-Android/`

## Build & Test System

| Item | Details |
|------|---------|
| Languages | Kotlin, Java |
| Build tool | Gradle (`./gradlew`) |
| Java version | 21 |
| Unit test framework | JUnit 4 + Robolectric + MockK + kotlin.test |
| Instrumented test framework | AndroidJUnit4 + Espresso |
| Test categories | `EmptyApplicationCategory` (tests that run without a full app) |

## Voice/Audio Tests

All voice/audio tests are written in **Kotlin**, not Python. There is **no `tests/test_voice.py`** in this repository.

| Test File | Path | Hardware Required? |
|-----------|------|-------------------|
| `VoiceRecorderTest.kt` | `AnkiDroid/src/test/java/com/ichi2/anki/recorder/VoiceRecorderTest.kt` | No (uses `MediaRecorderStub`) |
| `VoicePlayerTest.kt` | `AnkiDroid/src/test/java/com/ichi2/anki/recorder/VoicePlayerTest.kt` | No (uses `PlayerStub`, Robolectric) |
| `AudioRecorderTest.kt` | `AnkiDroid/src/test/java/com/ichi2/anki/recorder/AudioRecorderTest.kt` | No (uses MockK) |
| `AudioTimerTest.kt` | `AnkiDroid/src/test/java/com/ichi2/anki/recorder/AudioTimerTest.kt` | No |
| `AudioRecordingViewModelTest.kt` | `AnkiDroid/src/test/java/com/ichi2/anki/noteeditor/AudioRecordingViewModelTest.kt` | No (uses stubs) |
| `TtsVoicesCacheTest.kt` | `AnkiDroid/src/test/java/com/ichi2/anki/TtsVoicesCacheTest.kt` | No (mocked TTS) |
| `TtsVoicesMultiEngineTest.kt` | `AnkiDroid/src/test/java/com/ichi2/anki/TtsVoicesMultiEngineTest.kt` | No (Robolectric `ShadowTextToSpeech`) |
| `TtsVoicesCancellationTest.kt` | `AnkiDroid/src/test/java/com/ichi2/anki/TtsVoicesCancellationTest.kt` | No |
| `AudioRecordingControllerTest.kt` | `AnkiDroid/src/test/java/com/ichi2/audio/AudioRecordingControllerTest.kt` | No |
| `TtsVoicesTest.kt` | `AnkiDroid/src/androidTest/java/com/ichi2/anki/TtsVoicesTest.kt` | Yes (instrumented, runs on emulator) |

### Mocks/Stubs
- `MediaRecorderStub` — `AnkiDroid/src/test/java/com/ichi2/anki/recorder/MediaRecorderStub.kt`
- `PlayerStub` — `AnkiDroid/src/test/java/com/ichi2/anki/recorder/PlayerStub.kt`

**Key point:** All unit-level voice/audio tests use mocks/stubs and **do not depend on local mic/speaker hardware**. Only `TtsVoicesTest.kt` (instrumented) requires an emulator.

## Python CI Scripts

| Script | Path | Shebang | CI reference |
|--------|------|---------|--------------|
| Report test failures | `.github/report_test_failures.py` | `#!/usr/bin/env python3` | `python3 .github/report_test_failures.py ...` |
| Run emulator tests | `.github/run_emulator_tests.py` | `#!/usr/bin/env python3` | `python3 .github/run_emulator_tests.py` |
| Run release smoke test | `.github/run_release_smoke_test.py` | `#!/usr/bin/env python3` | `python3 .github/run_release_smoke_test.py` |

**Note:** All scripts and CI references use `python3` explicitly. No bare `python` references exist. No `python` vs `python3` resolution issues.

## GitHub Actions Workflows

| Workflow | Path | Triggers | Key Local Command |
|----------|------|----------|-------------------|
| Unit Tests | `.github/workflows/tests_unit.yml` | PR, push, merge_group, schedule | `./gradlew :AnkiDroid:jacocoCiUnitTestReports --daemon` |
| Lint | `.github/workflows/lint.yml` | PR, push, merge_group, workflow_dispatch | `./gradlew lintAll ktlintCheck lint-rules:test --daemon` |
| Emulator Tests | `.github/workflows/tests_emulator.yml` | PR, push, merge_group, schedule | Emulator + connected instrumented tests |

## Local Commands

```bash
# Lint (runs on every PR)
./gradlew lintAll ktlintCheck lint-rules:test --daemon

# Unit tests (runs on every PR)
./gradlew :AnkiDroid:jacocoCiUnitTestReports --daemon

# Format Kotlin code
./gradlew ktlintFormat --daemon

# Run a single test class
./gradlew :AnkiDroid:testFullDebugUnitTest --tests "com.ichi2.anki.recorder.VoiceRecorderTest" --daemon
```

## AI Policy

New contributors (fewer than 3 merged PRs) may **not** use AI tools to produce contributions. See `AI_POLICY.md`.

## Contribution Process

1. Comment on the issue to ask for assignment
2. Branch off latest `main`: `git checkout main && git pull upstream main && git checkout -b my-branch`
3. Make changes, run lint + tests locally
4. Push to your fork: `git push origin HEAD`
5. Open a PR — fill out the pull request template (`.github/pull_request_template.md`)
6. PR must pass all GitHub Actions checks before review
7. Address review comments via `git rebase` + `git push --force` (no merge commits)

## Current Branch State

- Branch: `investigate/23934-crash-recovery-journal` (has untracked `INVESTIGATION_23934.md`)
- No code changes made yet on this branch