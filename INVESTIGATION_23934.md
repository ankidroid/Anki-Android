# Investigation Findings: Issue #23934 - Crash Recovery Journal for Acknowledged Reviews

## Question

> After a force-stop mid-review, does AnkiDroid keep any record of which answers were acknowledged?
> Is there an app-side journal or log of acknowledged reviews that a recovery step could read?

## Answer: No — there is no separate app-side crash recovery journal

### What exists

1. **SQLite WAL (Write-Ahead Log)** — The collection database uses WAL mode. Reviews are written as part of a normal SQLite transaction. If a force-stop occurs before the transaction commits, SQLite rolls back the uncommitted WAL frames on the next open, and the review is lost.

2. **Undo/Redo system** — AnkiDroid has `undoLabel()`, `redoLabel()`, `tryUndo()`, `tryRedo()`, and `undoableOp()` (see `AnkiDroid/src/main/java/com/ichi2/anki/Undo.kt`, `libanki/src/main/java/com/ichi2/anki/libanki/BackendUndo.kt`, `anki-common/src/main/kotlin/com/ichi2/anki/observability/`). Undo entries are stored in the database's `col` table **as part of the same transaction** as the changes. They are not crash-proof — if the transaction doesn't commit, the undo entry is also lost.

3. **Review log (`revlog` table)** — `Collection.getReviewLogs(cardId)` (libanki/Collection.kt:1216) returns `StatsRevlogEntry` records from the `revlog` table. But this is the same main database, subject to the same transaction commit/rollback behavior.

4. **No dedicated crash journal file** — There is no separate write-ahead log, journal, or append-only file that records acknowledged reviews independently of the main SQLite transaction.

### Key code paths

- `ReviewerViewModel.answerCardInternal()` (AnkiDroid/src/main/java/com/ichi2/anki/ui/windows/reviewer/ReviewerViewModel.kt)
  - Calls `sched.answerCard(card, states, rating)` to compute the answer
  - Then `undoableOp { sched.answerCard(answer) }` to apply it
- `Scheduler.answerCard(input)` (libanki/src/main/java/com/ichi2/anki/libanki/sched/Scheduler.kt:174)
  - Delegates to `col.backend.answerCard(input)` — the Rust backend
- Rust backend (`net.ankiweb.rsdroid`) — not in this repo; the actual Rust source is in ankitects/anki

### Implications for crash recovery

Based on the reporter's synthetic test:
- SQLite held the grade in an uncommitted WAL transaction
- The WAL ended with a frame header but no page body and no commit
- After force-stop, SQLite rolls back → review is gone
- There is no separate journal to consult to determine whether a review was acknowledged but lost

## GitHub Actions workflows relevant to a PR

If you submit a PR related to this investigation (or any follow-up feature), these workflows will run:

| Workflow | Triggers | Local equivalent |
|----------|----------|------------------|
| `.github/workflows/lint.yml` | PR, push, merge_group | `./gradlew lintAll ktlintCheck lint-rules:test --daemon` |
| `.github/workflows/tests_unit.yml` | PR, push, merge_group | `./gradlew :AnkiDroid:jacocoCiUnitTestReports --daemon` |
| `.github/workflows/tests_emulator.yml` | PR, push, merge_group | `TEST_RELEASE_BUILD=true ./gradlew jacocoAndroidTestReport --daemon` |

Before submitting, run: `./gradlew lintAll ktlintCheck lint-rules:test --daemon`

## Contribution process (from CONTRIBUTING.md)

1. Comment on the issue to ask for assignment
2. Branch off latest `main`: `git checkout main && git pull upstream main && git checkout -b my-branch`
3. Make changes, run lint + tests locally
4. Push to your fork: `git push origin HEAD`
5. Open a PR — fill out the pull request template (`.github/pull_request_template.md`)
6. PR must pass all GitHub Actions checks before review
7. Address review comments via `git rebase` + `git push --force` (no merge commits)

## ⚠️ AI Policy warning

From `AI_POLICY.md` and `CONTRIBUTING.md`:

> New contributors (fewer than 3 merged PRs) may **not** use any AI tools to produce contributions for AnkiDroid. This includes code, documentation, and GitHub comments (including spelling and grammar corrections).

If you are a new contributor, you should:
- Write your own response to issue #23934 based on your understanding
- Not copy-paste AI-generated text into GitHub comments or PRs
- Disclose any AI tool use with `Assisted-by:` trailer once you have 3+ merged PRs

## Current state

- Branch created: `investigate/23934-crash-recovery-journal` (local only)
- No code changes made — this is a fact-finding investigation
- The issue is a question for maintainers, not a bug report with a clear fix

## Next steps (you do these)

1. Push your branch: `git push origin investigate/23934-crash-recovery-journal`
2. Write your own response on issue #23934 (do not use AI-generated text if you're a new contributor)
3. If maintainers want a crash recovery journal feature, that would be a separate implementation task
4. Create a PR from your branch when you have something to submit
