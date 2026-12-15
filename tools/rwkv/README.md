# RWKV reviews in AnkiDroid

This is a local ARM64 research build for Desktop-configured presets. It keeps AnkiDroid's Kotlin, web assets, generated protobuf interfaces and database schema intact. The app accepts a locally built backend through `local_backend=true`. The only app checkout changes live here.

## Which parts run

Enable FSRS on Desktop and choose the preset there. The adapter reads the existing `jschoreels.rwkv` object in `DeckConfig.Config.other`. There are no new settings on the phone.

| Desktop preset | Which review cards appear | What sets the due date |
| --- | --- | --- |
| Both flags off | Stock AnkiDroid | Stock scheduler |
| Curve | Stock due queue | Small Curve, SM195TH |
| Instant | Small Instant, SM205SIO | Stock FSRS-6 |
| Instant with Curve fallback | Small Instant, SM205SIO | Small Curve, SM195TH |

The Android build uses compact low-rank state. Select the same Small models and FSRS-6 on Desktop for comparison. An Instant preset configured with FSRS-7 will use Android's built-in FSRS on this build. Desktop profile-only model choices do not travel with a deck.

## Why these hooks are needed

AnkiDroid pins [Anki 26.09.4](https://github.com/ankitects/anki/tree/c06370ff4d87cb48d825f90cc83e02b9a4e84ecd) through its [JNI bridge](https://github.com/ankidroid/Anki-Android-Backend/tree/32ff85901886565ec5921674a1465e5ebc765252). The desktop fork changes generated service indices and request shapes. Replacing the complete Anki submodule would bring those changes across along with unrelated features. The Android JavaScript scheduling hook runs after card selection, so it cannot make a future-due card appear in the deck picker.

| Desktop responsibility | Android integration and effect |
| --- | --- |
| Qt reviewer and Python bridge warm up the model | `rwkv_history.sql` reads retained answers in chronological order, respecting resets, learning restarts and filtered previews. `rwkv_android.rs` replays in batches, using the card, note, home deck, preset and user context. |
| Publish Instant scores before selecting a card | The Rust queue builder admits active review cards at or below target recall, including future-due cards. It applies spacing guards and ordering before stock limits and sibling burial. The deck tree uses the same scoring path for today's counts. |
| Calculate the four possible answers before display | The shared Rust state builder replaces unrounded intervals and stability before Anki derives the answer states. This covers queued cards and direct state queries. It leaves the current state intact for answer validation. |
| Carry S90, the interval at 90% recall, through grading | Stock relearning consumes the learning half of the Again state. Copying Desktop's displayed states alone lost S90 on that path. Supplying memory before the state split populates both halves. |
| Update inference only after successful grading | The normal Anki answer transaction writes the card and revlog. The next query consumes committed rows. Queue invalidation, undo and reopening discard the in-memory cache. No second write or new sync table is needed. |

The Android entry points are [Scheduler.kt](../../libanki/src/main/java/com/ichi2/anki/libanki/sched/Scheduler.kt) and [ReviewerViewModel.kt](../../AnkiDroid/src/main/java/com/ichi2/anki/ui/windows/reviewer/ReviewerViewModel.kt). [backend.patch](backend.patch) contains the Rust integration points and the lockfile changes for the inference engine. [inference.py](inference.py) imports the pinned kernels from the local Desktop Git object store. It omits Desktop's simulation, forecast and Python API code. When upgrading, check the named source boundaries and regenerate the patch against the backend version in the Android version catalog.

## Measured behavior

On Android 15 (ARM64 emulator), AnkiDroid `5f32ccef51` showed six synthetic review cards with stored due dates seven days ahead and a 99% target. The published backend returned zero. The test used the app's reviewer and replayed the four recorded answers and timings through the Desktop `77acb51ce` reviewer callbacks on a copy of the seed collection. The inference source at `bf527905c` is identical to that revision. The later Desktop revision also carries the presentation clock through the reviewer. On the earlier Desktop checkout at `bf527905c`, three of the five replay comparisons failed (Curve, paired and ranked). Use the newer reviewer as the reference when reproducing this test.

| Card | Grade | Buttons in both clients, Again through Easy | Result in both | Stability in days, Android / Desktop |
| --- | --- | --- | --- | --- |
| France | Good | 10m, 1d, 2d, 3d | 2 days | 25.9000 / 25.8999 |
| Belgium | Hard | 10m, 1d, 2d, 4d | 1 day | 13.3462 / 13.3431 |
| Japan | Easy | 10m, 1d, 2d, 4d | 4 days | 170.5829 / 170.5872 |
| Canada | Again | 10m, 1d, 2d, 4d | Relearning | 0.0050 / 0.0049 |

All four card IDs, 16 button labels, stored day intervals, queues and repetition counts matched. The actual Again timestamps were 22 seconds apart. Each scheduler uses its own clock for intraday scheduling. Android samples the question at state generation and Desktop's replay reconstructs it from the revlog. Exact floating-point and wall-clock equivalence is unverified.

The host suite additionally compares stock, Curve, Instant, both models, and descending recall order through the generated JVM API. Each run tests deck counts, both state lookup paths, four grades and undo with regrading. Only synthetic collections are used.

## Boundaries for this first port

- Use a disposable profile. Neither sync round trips nor editing a preset in Android Deck Options has been validated. Changing settings on Android could discard fork-specific configuration. The build does not provide Desktop's custom review metadata, add-on hooks, dynamic retention, FSRS-7, statistics or model training.
- Configured learning steps and filtered previews stay on the stock path. Desktop's optional step-free queues, per-deck daily minima, special ordering across mixed presets, dynamic preset routing, and the relaxation of intervening-review guards are outside this comparison. The first pass counts intervening answers across the collection on the same day. A deferred review is reconsidered on queue rebuild.
- Model state is in memory. The initial replay and Instant rescoring run synchronously. A large collection could stall the deck picker or exhaust memory. Benchmark on a disposable large collection before everyday use. If latency warrants it, reuse scores between the deck tree and the first queue, then add a revlog-validated checkpoint.
- The [Desktop weights notice](https://github.com/JSchoreels/anki/blob/bf527905c4cbbcbebebe832659f7501b20915845/qt/aqt/rwkv_inference/WEIGHTS-NOTICE.md) restricts the intended use to personal research pending redistribution permission. The native binaries embed the two models. Keep JARs, AARs and APKs private. No weights are checked in here.

## Rebuild on an Apple Silicon Mac

Use JDK 21, Python 3.12, Git, `protoc`, Rust 1.99.0, Android platform 37.1, build tools 37, and NDK 29.0.14206865. These commands start in an AnkiDroid checkout with backend version `0.1.77-anki26.09.4`. Set `DESKTOP` to a clone of the Desktop fork with its two translation submodules initialized. The pinned Desktop revision, Anki tag and translation commits must exist locally. Use a separate output directory outside any Git checkout.

```sh
export DESKTOP="$HOME/workspace/anki"
export APP="$PWD"
export RWKV_BUILD="$(mktemp -d)"
git clone https://github.com/ankidroid/Anki-Android-Backend.git "$RWKV_BUILD/bridge"
rustup target add aarch64-linux-android --toolchain 1.99.0
python3 tools/rwkv/build.py --desktop "$DESKTOP" --bridge "$RWKV_BUILD/bridge" --out "$RWKV_BUILD"
python3 tools/rwkv/build.py --desktop "$DESKTOP" --bridge "$RWKV_BUILD/bridge" --out "$RWKV_BUILD" --ndk "$ANDROID_HOME/ndk/29.0.14206865"
```

If the translation submodules are shallow and a pinned tree is missing, fetch the two translation commits for Anki 26.09.4 and rerun the build.

```sh
git -C "$DESKTOP/ftl/core-repo" fetch origin 49925703d0e1c2328cae2b7f7ade286ed147976d
git -C "$DESKTOP/ftl/qt-repo" fetch origin 8a58eb9663b6f78528198a1be9a72a4896ec2c83
```

The first invocation builds the Mac testing JAR and Java probe. The second packages an ARM64 AAR. Both verify Maven artifacts by SHA-256. To repeat the five comparisons, run this from the Desktop checkout with the question-clock change in `77acb51ce` and the variables above exported.

```sh
just test-py-target -q "$APP/tools/rwkv/test_review.py"
```

For a dedicated Android checkout, put these three generated files at the paths used by AnkiDroid's local backend switch. Use an unused sibling directory. Stop if that directory already exists so any existing build stays intact.

```sh
mkdir "$APP/../Anki-Android-Backend"
export LOCAL_BACKEND="$APP/../Anki-Android-Backend"
mkdir -p "$LOCAL_BACKEND/rsdroid/build/libs" "$LOCAL_BACKEND/rsdroid-testing/build/libs" "$LOCAL_BACKEND/rsdroid-android/build/outputs/aar"
cp "$RWKV_BUILD/anki-backend-core-0.1.77-anki26.09.4.jar" "$LOCAL_BACKEND/rsdroid/build/libs/rsdroid.jar"
cp "$RWKV_BUILD/rsdroid-testing.jar" "$LOCAL_BACKEND/rsdroid-testing/build/libs/"
cp "$RWKV_BUILD/rsdroid-android-release.aar" "$LOCAL_BACKEND/rsdroid-android/build/outputs/aar/"
```

Set `local_backend=true` in the Android checkout's untracked `local.properties`. From that checkout run the debug build. Remove the setting to return to the published backend.

```sh
./gradlew :AnkiDroid:assembleFullDebug -PabiFilter=arm64-v8a --max-workers=3 -x installGitHook
```
