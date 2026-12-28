# RWKV in AnkiDroid

This draft lets an Android user choose the Small RWKV models per preset. Use a disposable collection while this is under review.

## Get the Small models

Read the [weights notice](https://github.com/JSchoreels/anki/blob/bf527905c4cbbcbebebe832659f7501b20915845/qt/aqt/rwkv_inference/WEIGHTS-NOTICE.md) first. If you have permission to use the models, download the files you need on your phone, or copy them to **Downloads** from a computer. No Desktop installation is required.

| Model | Download | SHA-256 |
| --- | --- | --- |
| Curve | [SM195TH](https://raw.githubusercontent.com/JSchoreels/anki/bf527905c4cbbcbebebe832659f7501b20915845/qt/aqt/rwkv_inference/sm195th/weights.f32.bin) | `7e832af0b20c6bc18cccd99076f401af4d46c09b0300eb34fb2878a1d1fe56bf` |
| Instant | [SM205SIO](https://raw.githubusercontent.com/JSchoreels/anki/bf527905c4cbbcbebebe832659f7501b20915845/qt/aqt/rwkv_inference/sm205sio/weights.f32.bin) | `0980d80fc5df4b29c60fe03c15bca6b99f0f234b89b2c399cff679313e1dfd0a` |

Both downloads are named `weights.f32.bin` and are 1,354,625 bytes each. Rename the first file before downloading the second if your browser would overwrite it. AnkiDroid checks the contents, so renaming is safe. Other releases such as SM113 use the same filename but will fail the size or checksum check.

## Try it on Android

1. Long-press a deck and open **Deck options**. Enable **FSRS**. The target is the usual desired retention, including the deck override when present.
2. Scroll down to **RWKV** under **Add-ons**.
3. Tap **Import Small models** and select one or both downloaded files. Check the installed models in the RWKV section. If one import fails, you can retry it separately.
4. Choose a mode and tap **Save**. Back and Discard cancel preset edits. Files you imported stay on the device.
5. Study normally. Choose **Off** and save to return to standard scheduling. This keeps intervals and review history already written.

| Mode | Which review cards appear | What sets the due date |
| --- | --- | --- |
| Off (default) | Standard queue | Standard scheduler |
| Curve | Standard queue | Small Curve |
| Instant with FSRS intervals | Small Instant | Built-in FSRS-6 |
| Instant with Curve intervals | Small Instant | Small Curve |

The picker streams at most the expected size plus one byte per file. The app identifies the model by SHA-256 and installs a verified file by renaming it in private, no-backup storage. Neither the APK nor this repository includes trained weights.

The [Deck Options extension](../../AnkiDroid/src/main/res/raw/rwkv_options.js) reads and writes the current preset's `jschoreels.rwkv` object through Anki's `auxData()` store. It preserves unrelated options and uses the page's normal save, discard and undo handling. Only preset settings travel with the collection. Models, file paths and Desktop profile settings stay local. When a preset arrives without all required models, the whole preset uses standard scheduling until the files are installed. The deck picker warns at startup and the options page shows which model is missing. Import it and save.

## Why these hooks are needed

AnkiDroid pins [Anki 26.09.4](https://github.com/ankitects/anki/tree/c06370ff4d87cb48d825f90cc83e02b9a4e84ecd) through its [JNI bridge](https://github.com/ankidroid/Anki-Android-Backend/tree/32ff85901886565ec5921674a1465e5ebc765252). The desktop fork changes generated service indices and request shapes. Replacing the complete Anki submodule would bring those changes across along with unrelated features. The Android JavaScript scheduling hook runs after card selection, so it cannot make a future-due card appear in the deck picker.

| Desktop responsibility | Android integration and effect |
| --- | --- |
| Qt reviewer and Python bridge warm up the model | `rwkv_history.sql` reads retained answers in chronological order, respecting resets, learning restarts and filtered previews. `rwkv_android.rs` replays in batches, using the card, note, home deck, preset and user context. |
| Publish Instant scores before selecting a card | The Rust queue builder admits active review cards at or below target recall, including future-due cards. It applies spacing guards and ordering before stock limits and sibling burial. The deck tree uses the same scoring path for today's counts. |
| Calculate the four possible answers before display | The shared Rust state builder replaces unrounded intervals and stability before Anki derives the answer states. This covers queued cards and direct state queries. It leaves the current state intact for answer validation. |
| Carry S90, the interval at 90% recall, through grading | Stock relearning consumes the learning half of the Again state. Copying Desktop's displayed states alone lost S90 on that path. Supplying memory before the state split populates both halves. |
| Update inference only after successful grading | The normal Anki answer transaction writes the card and revlog. The next query consumes committed rows. Queue invalidation, undo and reopening discard the in-memory cache. No second write or new sync table is needed. |

The Android entry points are [Scheduler.kt](../../libanki/src/main/java/com/ichi2/anki/libanki/sched/Scheduler.kt) and [ReviewerViewModel.kt](../../AnkiDroid/src/main/java/com/ichi2/anki/ui/windows/reviewer/ReviewerViewModel.kt). [backend.patch](backend.patch) contains the Rust integration points and the lockfile changes for the inference engine. [inference.py](inference.py) imports the pinned kernels from the pinned Desktop tree. It omits Desktop's simulation, forecast and Python API code. When upgrading, check the named source boundaries and regenerate the patch against the backend version in the Android version catalog.

## Build the app

Gradle's native library merge calls `:AnkiDroid:buildRwkvBackend`. A regular build on this branch needs Git, tar, JDK 21, Python 3.9+, rustup, SDK platform 37.1, Build Tools 36.0.0, and NDK 29.0.14206865. The staged Rust toolchain file requests Rust 1.99.0 with the selected targets. You can install them in advance for an offline build. The following commands were tested on Apple Silicon with Python 3.12.

On macOS, the Python 3.9 supplied with Xcode is sufficient. The build looks for Cargo on `PATH` first, then in `$CARGO_HOME/bin` (by default `~/.cargo/bin`). If Android Studio still cannot find your tools, launch it from a terminal where `python3 --version` and `cargo --version` work.

```sh
rustup target add --toolchain 1.99.0 aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android
./gradlew :AnkiDroid:assembleFullDebug
```

For just ARM64, install the `aarch64-linux-android` target and pass `-PabiFilter=arm64-v8a`. Leave `local_backend` unset. The existing `local_backend=true` developer override uses its own backend and hides these controls.

The first build fetches pinned bridge, core and translation revisions, and reads only the needed Rust files from [the Desktop fork](https://github.com/JSchoreels/anki/tree/bf527905c4cbbcbebebe832659f7501b20915845/rslib/src/rwkv) via a partial clone. It verifies a pinned protoc binary against SHA-256 and uses Cargo's lockfile. Gradle takes the classes and web resources from the published AAR and supplies native libraries from the Rust build only for APK packaging. Local JVM tests can use the web resources without invoking Cargo. The published Kotlin API, web assets and RPC method numbers stay paired. Build output goes in `AnkiDroid/build/rwkv`. No Desktop installation, sibling checkout, model files or manual AAR copying are required to build the APK.

### Compare with Desktop on macOS

[`tests/Review.java`](tests/Review.java) is the test driver for the generated JVM API. Its `main()` runs only in the comparison process. The Android app loads its scheduler through the existing JNI bridge.

Set `APP` to this Android checkout and `DESKTOP` to a built checkout of the Desktop fork with the question-clock change in `77acb51ce`. The comparison uses a private, disposable directory and locally supplied models.

```sh
export RWKV_BUILD="$(mktemp -d)"
mkdir "$RWKV_BUILD/models"
cp "$DESKTOP/qt/aqt/rwkv_inference/sm195th/weights.f32.bin" "$RWKV_BUILD/models/sm195th.bin"
cp "$DESKTOP/qt/aqt/rwkv_inference/sm205sio/weights.f32.bin" "$RWKV_BUILD/models/sm205sio.bin"
python3 "$APP/tools/rwkv/build.py" --out "$RWKV_BUILD"
cd "$DESKTOP"
just test-py-target -q "$APP/tools/rwkv/tests/test_review.py"
```

The JVM suite checks standard scheduling, Curve, Instant, both models, descending recall order, two incomplete pairs, and a standard child deck under an Instant parent. With the mixed presets the two standard reviews kept their button intervals and the child deck's future card stayed out of the queue. It exercises deck counts, both state lookup paths, all four grades, undo and regrading. The app tests cover model input bounds, invalid files, preset requirements and Deck Options.

## Emulator comparison

On an Android 15 ARM64 emulator, six synthetic review cards with due dates seven days ahead and a 99% retention target gave zero reviews with RWKV off. Importing both files in Android and saving Instant with Curve intervals gave six. The selection survived restart and discarding an edit. The Desktop fork at `20ae69693` replayed the same grades and recorded times through its reviewer callbacks on a copy of the seed collection.

| Card | Grade | Again, Hard, Good, Easy in both clients | Result in both | Stability in days, Android / Desktop |
| --- | --- | --- | --- | --- |
| France | Good | 10m, 1d, 2d, 4d | 2 days | 25.8786 / 25.8786 |
| Belgium | Hard | 10m, 1d, 2d, 3d | 1 day | 12.4455 / 12.4414 |
| Japan | Easy | 10m, 1d, 2d, 3d | 3 days | 198.7328 / 198.7703 |
| Canada | Again | 10m, 1d, 2d, 3d | Relearning | 0.0067 / 0.0066 |

Card IDs, labels, day intervals, queues and repetition counts matched. The two ten-minute relearning timestamps were 31 seconds apart. Each scheduler uses its own clock for intraday scheduling. Android samples the question at state generation and the Desktop replay reconstructs it from the revlog.

With 1,000 synthetic cards and one prior answer per card, both clients respected the exhausted daily limit. Raising that limit to 5,000 exposed 1,000 reviews in both. Android showed 999 after Good. Removing Curve on the test device caused the paired preset to fall back to zero standard reviews, and reimporting Curve and saving restored 999.

## Before release

- Move the pinned patch and source extraction into a maintained backend release. The draft adds native build prerequisites to AnkiDroid and relies on matching the pinned Rust source layout. Verify CI, release builds and additional host platforms.
- Profile larger histories on physical phones. Replay and Instant scoring run synchronously in memory. A cold collection must replay retained history, and a queue rebuild scores candidates again. Long pauses and memory pressure remain possible.
- Exercise sync in both directions, additional mixed-preset orderings, transitions between learning and review, filtered decks and day rollover. The default steps and filtered previews use standard scheduling. Spacing here counts intervening answers across the collection. A deferred review is reconsidered on queue rebuild.
- Compare additional Desktop options separately. This scope omits FSRS-7, Tiny and Big models, step-free queues, per-deck daily minima, Dynamic replay, custom review metadata, statistics, training and add-on callbacks. Profile-only model selections do not sync.
