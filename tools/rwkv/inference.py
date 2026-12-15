# SPDX-License-Identifier: AGPL-3.0-or-later
"""Import only the Small inference engine from a pinned Anki desktop commit."""

import re
import subprocess
from pathlib import Path

DESKTOP = "bf527905c4cbbcbebebe832659f7501b20915845"


def import_engine(desktop: Path, destination: Path) -> None:
    def read(path: str) -> bytes:
        return subprocess.check_output(
            ["git", "-C", desktop, "show", f"{DESKTOP}:{path}"]
        )

    def source(name: str) -> str:
        return read(f"rslib/src/rwkv/{name}.rs").decode()

    def save(name: str, code: str) -> None:
        (destination / f"{name}.rs").write_text(code)

    destination.mkdir(exist_ok=True)
    for name in (
        "answer_time",
        "answer_time_recal",
        "architecture",
        "bulk",
        "lowrank",
        "matmul",
        "paired",
        "precision",
        "query_kernels",
        "replay_memory",
        "session_inputs",
    ):
        save(name, source(name))

    # Keep weights local to this research build. Never check them into the app.
    for model in ("sm195th", "sm205sio"):
        weights = read(f"qt/aqt/rwkv_inference/{model}/weights.f32.bin")
        (destination / f"{model}.bin").write_bytes(weights)

    save(
        "mod",
        """// SPDX-License-Identifier: AGPL-3.0-or-later
#![allow(dead_code, unused_imports)]
const SMALL_MODEL: bool = true;
mod answer_time;
mod answer_time_recal;
mod api;
mod paired;
mod replay_memory;
mod session_inputs;
pub use answer_time_recal::AnswerTimeRecalibration;
include!("engine.rs");
""",
    )
    api = source("api")
    save(
        "api",
        api[: api.index("use anki_proto")]
        + api[
            api.index("#[derive(Debug, Clone)]") : api.index(
                "pub struct RwkvWorkloadSimulationPoint"
            )
        ],
    )

    # Desktop's engine.rs includes forecasting and simulation in the same file.
    # Exclude their Anki-specific dependencies. Keep the actual inference kernels
    # untouched. Named boundaries must match the pinned source.
    code = source("engine")
    code = code[: code.index("#[cfg(test)]\nmod tests {")]
    code = re.sub(
        r'#\[cfg\([^\n]*test[^\n]*\)\]\n#\[path = "[^"]+"\]\nmod \w+;\n', "", code
    )
    for start, end in (
        ("use anki_proto::deck_config", "use answer_time_items::"),
        ("use crate::card::CardType;", "use crate::rwkv::answer_time"),
        (
            "use crate::scheduler::rwkv::relative_overdueness;",
            '#[path = "architecture.rs"]',
        ),
        ('#[path = "instant_forecast_queue.rs"]', '#[path = "lowrank.rs"]'),
        ('#[path = "workload_comparison.rs"]', "pub use lowrank::RankSchedule;"),
        ("#[derive(Clone)]\nstruct RwkvSimulationCard", "impl RwkvInference {"),
        (
            "    pub fn predict_retrievability_many_after_review(",
            "    pub fn predict_retrievability_many_after_reviews(",
        ),
        ("    pub fn simulate_workload(", "    fn workload_worker("),
        ("    fn simulate_workload_for_target(", "    fn apply_simulation_answer("),
        ("    fn simulation_memorized_for_inputs(", "}\n\nfn same_feature_identity("),
        (
            "fn check_workload_dr_range(",
            "fn predict_retrievability_many_after_reviews_for_identity(",
        ),
        ("fn target_drs(", "fn input_elapsed_days("),
        ("fn memorized_from_workload_predictions(", "fn valid_probability("),
        ("trait WorkloadReviewProbabilities {", "fn fallback_grade_probabilities("),
        ("fn simulation_grade(", "trait DeserializeReviewState {"),
    ):
        first = code.index(start)
        code = code[:first] + code[code.index(end, first) :]

    # Android assets have no filesystem path. Read the selected pair straight
    # from read-only library data without writing the weights to the collection.
    loader = "let data = fs::read(path)?;"
    if code.count(loader) != 1:
        raise ValueError("unexpected RWKV weight loader")
    save(
        "engine",
        code.replace(
            loader,
            """let data: &[u8] = match path.to_str() {
            Some("sm195th") => include_bytes!("sm195th.bin"),
            Some("sm205sio") => include_bytes!("sm205sio.bin"),
            _ => return Err(io::Error::other("unknown RWKV weights")),
        };""",
        ),
    )
