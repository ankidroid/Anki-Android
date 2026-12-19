// SPDX-License-Identifier: GPL-3.0-or-later

// Keep in sync with MAX_ATTEMPTS in screenshot_store_retry.yml
const MAX_BASELINE_ATTEMPTS = 3;

module.exports = async function waitForScreenshotBaseline({
    github,
    context,
    core,
    sleep = delay => new Promise(resolve => setTimeout(resolve, delay)),
}) {
    const base = context.payload.pull_request?.base || {
        sha: context.sha,
        ref: context.ref.replace(/^refs\/heads\//, ""),
    };
    const blame = context.payload.pull_request ? " This is not caused by the pull request." : "";

    // The comparison checkout includes this base commit. A previous successful
    // baseline can incorrectly attribute changes on main to an unrelated PR.
    // The matching store run may still be recording, so wait up to twenty minutes.
    let latest;
    for (let attempt = 0; attempt < 40; attempt++) {
        const {
            data: { workflow_runs: runs },
        } = await github.rest.actions.listWorkflowRuns({
            ...context.repo,
            workflow_id: "screenshot_store.yml",
            branch: base.ref,
            head_sha: base.sha,
            event: "push",
            per_page: 10,
        });
        const baseline = runs.find(run => run.conclusion === "success");
        if (baseline) {
            core.info(`Using screenshot baseline from ${base.sha}: run ${baseline.id}`);
            return baseline.id;
        }
        latest = runs[0];
        // screenshot_store_retry.yml has given up: waiting cannot help
        if (latest?.status === "completed" && latest.run_attempt >= MAX_BASELINE_ATTEMPTS) {
            throw new Error(
                `Screenshot baseline for ${base.sha} failed ${latest.run_attempt} times.${blame}` +
                    ` Re-run the baseline, then this job: ${latest.html_url}`,
            );
        }
        core.info(`Waiting for a successful screenshot baseline for ${base.sha}`);
        await sleep(30_000);
    }
    const waited = `No successful screenshot baseline for ${base.sha} after twenty minutes`;
    if (!latest) {
        throw new Error(`${waited}: no baseline run was found on ${base.ref}.${blame}`);
    }
    throw new Error(
        `${waited} (latest run: ${latest.conclusion ?? latest.status}).${blame}` +
            ` Re-run this job once the baseline succeeds: ${latest.html_url}`,
    );
};
