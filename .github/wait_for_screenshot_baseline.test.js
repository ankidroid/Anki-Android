// SPDX-License-Identifier: GPL-3.0-or-later

const assert = require("node:assert/strict");
const { test } = require("node:test");
const waitForScreenshotBaseline = require("./wait_for_screenshot_baseline.js");

const SHA = "5f32ccef51497473c874dda90a63f6e2c601c4f6";
const RUN_URL = "https://github.com/ankidroid/Anki-Android/actions/runs/1";

const storeRun = (status, conclusion, run_attempt) => ({
    id: 1,
    html_url: RUN_URL,
    status,
    conclusion,
    run_attempt,
});
const recording = attempt => storeRun("in_progress", null, attempt);
const failed = attempt => storeRun("completed", "failure", attempt);
const succeeded = attempt => storeRun("completed", "success", attempt);

/** Waits for the baseline, given the store runs listed at each poll. The last poll repeats. */
async function waitFor(...polls) {
    let sleeps = 0;
    const listWorkflowRuns = async ({ status }) => {
        const runs = polls[Math.min(sleeps, polls.length - 1)];
        // GitHub's `status` filter matches a run's status or its conclusion
        const listed = runs.filter(run => !status || [run.status, run.conclusion].includes(status));
        return { data: { workflow_runs: listed } };
    };
    const outcome = {};
    try {
        outcome.runId = await waitForScreenshotBaseline({
            github: { rest: { actions: { listWorkflowRuns } } },
            context: {
                repo: { owner: "ankidroid", repo: "Anki-Android" },
                payload: { pull_request: { base: { sha: SHA, ref: "main" } } },
            },
            core: { info: () => {} },
            sleep: async () => {
                sleeps++;
            },
        });
    } catch (error) {
        outcome.error = error.message;
    }
    return { ...outcome, sleeps };
}

test("returns the baseline once it is recorded", async () => {
    const { runId, sleeps } = await waitFor([recording(1)], [succeeded(1)]);

    assert.equal(runId, 1);
    assert.equal(sleeps, 1);
});

test("waits for the re-run of a failed baseline", async () => {
    const { runId } = await waitFor([failed(1)], [recording(2)], [succeeded(2)]);

    assert.equal(runId, 1);
});

test("stops at once when the baseline is out of attempts", async () => {
    const { error, sleeps } = await waitFor([failed(3)]);

    assert.equal(sleeps, 0);
    assert.match(error, /failed 3 times/);
    assert.match(error, /not caused by the pull request/);
    assert.ok(error.endsWith(RUN_URL), error);
});

test("names the failed run when the wait runs out", async () => {
    const { error, sleeps } = await waitFor([failed(1)]);

    assert.equal(sleeps, 40);
    assert.match(error, /after twenty minutes \(latest run: failure\)/);
    assert.ok(error.endsWith(RUN_URL), error);
});

test("says when the commit has no baseline run", async () => {
    const { error } = await waitFor([]);

    assert.match(error, /no baseline run was found on main/);
});
