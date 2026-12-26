# SPDX-License-Identifier: AGPL-3.0-or-later
"""Synthetic review against stock JNI, the RWKV JNI build and desktop callbacks."""

import os
import shutil
import subprocess
import time
from pathlib import Path
from types import SimpleNamespace as NS

import aqt
import pytest
from anki.collection import Collection
from anki.deck_config_pb2 import DeckConfig, UpdateDeckConfigsRequest
from anki.scheduler_pb2 import CardAnswer
from aqt import rwkv_scheduler as rw

OUT = Path(os.environ["RWKV_BUILD"]).resolve()
INSTANT = ("instant", "both", "ranked")


def seed(path, mode, now):
    col = Collection(str(path))
    try:
        opts = col.decks.get_deck_configs_for_update(1)
        p = opts.all_config[0].config
        cfg = p.config
        cfg.fsrs_version = DeckConfig.Config.FSRS_VERSION_SIX
        cfg.review_order = DeckConfig.Config.REVIEW_CARD_ORDER_INTERVALS_ASCENDING
        if mode == "ranked":
            cfg.review_order = (
                DeckConfig.Config.REVIEW_CARD_ORDER_RETRIEVABILITY_DESCENDING
            )
        cfg.rwkv_review_min_elapsed_secs = 180
        cfg.desired_retention = 0.99 if mode in INSTANT else 0.90
        cfg.rwkv_review_refresh_interval = 1
        req = UpdateDeckConfigsRequest(target_deck_id=1, configs=[p], fsrs=True)
        req.limits.CopyFrom(opts.current_deck.limits)
        col.decks.update_deck_configs(req)
        col.set_config("collapseTime", 0)
        ids = []
        for i in range(6):
            note = col.new_note(col.models.current())
            note.fields[0] = f"Synthetic {i + 1}"
            col.add_note(note, 1)
            ids.append(note.cards()[0].id)
        for i, cid in enumerate(ids):
            s = col.sched.get_scheduling_states(cid)
            ans = CardAnswer(
                card_id=cid,
                current_state=s.current,
                new_state=s.easy,
                rating=CardAnswer.EASY,
                answered_at_millis=now - (40 - i * 6) * 86400000,
                milliseconds_taken=1500 + i * 500,
            )
            col.sched.answer_card(ans)
            card = col.get_card(cid)
            card.due = col.sched.today + (7 if mode in INSTANT else 0)
            card.ivl = 3 + i * 2
            col.update_card(card)
        cfg.rwkv_review_enabled = mode in ("curve", "both")
        cfg.rwkv_review_instant_order_enabled = mode in INSTANT
        req.configs[0].CopyFrom(p)
        col.decks.update_deck_configs(req)
    finally:
        col.close()


def android(db, patched, models=OUT / "models"):
    loader = (
        OUT / "rsdroid-testing.jar"
        if patched
        else next(OUT.glob("anki-android-backend-testing-*.jar"))
    )
    classpath = os.pathsep.join(
        map(
            str,
            [
                OUT / "test",
                OUT / "test/*",
                loader,
                next(OUT.glob("anki-backend-core-*.jar")),
            ],
        )
    )
    run = subprocess.run(
        [
            "java",
            "--enable-native-access=ALL-UNNAMED",
            "-Djava.io.tmpdir=" + str(db.parent),
            "-cp",
            classpath,
            "Review",
            db,
        ],
        env={**os.environ, "ANKIDROID_RWKV_MODELS": str(models)},
        check=False,
        capture_output=True,
        text=True,
        timeout=60,
    )
    path = Path(str(db) + ".report")
    report = path.read_text() if path.exists() else ""
    assert run.returncode == 0, report + run.stderr
    return [
        line.split(" ", 10) for line in report.splitlines() if line.startswith("GRADE ")
    ]


def compare_desktop(d, mode, native, monkeypatch):
    col = Collection(str(d / "desktop.anki2"))
    mw = NS(col=col, pm=NS(profileFolder=lambda: str(d), profile={}), state="review")
    r = NS(mw=mw, _v3=NS())
    mw.reviewer = r
    monkeypatch.setattr(aqt, "mw", mw)
    try:
        if mode != "control":
            assert rw.warm_up_rwkv_state(mw, force_rebuild=True)
        for grade, row in zip([3, 2, 4, 1], native, strict=True):
            if mode in INSTANT:
                rw.prepare_reviewer_queue_order(r)
            q = col.sched.get_queued_cards()
            assert q.cards and q.review_count == int(row[3])
            entry = q.cards[0]
            card = col.get_card(entry.card.id)
            assert card.id == int(row[4])
            r.card = card
            card.start_timer()
            # Reuse the question and answer clocks, never prediction data.
            shown, answered = int(row[1]), int(row[2])
            card.timer_started = shown / 1000
            r._v3.states = entry.states
            states = (
                rw.update_reviewer_scheduling_states(entry.states, r, card)
                if mode != "control"
                else entry.states
            )
            assert states.current == entry.states.current
            r._v3.states = states
            assert list(col.sched.describe_next_states(states)) == row[10].split("|")
            ans = col.sched.build_answer(card=card, states=states, rating=grade - 1)
            ans.answered_at_millis = answered
            ans.milliseconds_taken = answered - shown
            if mode != "control":
                rw.set_answer_rwkv_metadata(ans, r, card, grade)
                assert ans.HasField("rwkv_retrievability")
            if mode in ("curve", "both"):
                assert ans.HasField("rwkv_s90")
            col.sched.answer_card(ans)
            if mode != "control":
                rw.record_reviewer_answer(r, card, grade)
            saved = col._backend.get_card(card.id)
            assert (saved.interval, saved.queue, saved.reps) == (
                int(row[5]),
                int(row[7]),
                int(row[8]),
            )
            if saved.queue == 2:
                assert saved.due == int(row[6])
            # Intraday due times depend on each client's wall clock. Compare
            # their displayed delays above. Allow clock skew in float predictions.
            assert saved.memory_state.stability == pytest.approx(
                float(row[9]), abs=0.0001, rel=0.001
            )
    finally:
        rw.set_reviewer_backend(None)
        col.close()


@pytest.mark.parametrize("mode", ["control", "curve", "instant", "both", "ranked"])
def test_review(mode, monkeypatch, tmp_path):
    seed(tmp_path / "seed.anki2", mode, int(time.time() * 1000))
    for name in ("desktop", "stock", "native"):
        shutil.copyfile(tmp_path / "seed.anki2", tmp_path / (name + ".anki2"))
    stock = android(tmp_path / "stock.anki2", False)
    native = android(tmp_path / "native.anki2", True)
    assert len(native) == 4
    if mode in INSTANT:
        assert not stock and int(native[0][3]) == 6
        assert len({row[4] for row in native}) == 4
    elif mode == "curve":
        assert len(stock) == 4 and stock[0][10] != native[0][10]
    else:
        assert len(stock) == 4
        for a, b in zip(stock, native, strict=True):
            assert a[3:6] + a[7:] == b[3:6] + b[7:]
    compare_desktop(tmp_path, mode, native, monkeypatch)


@pytest.mark.parametrize("missing", ["sm195th", "sm205sio"])
def test_incomplete_pair_uses_stock_queue(tmp_path, missing):
    models = tmp_path / "models"
    models.mkdir()
    for model in ("sm195th", "sm205sio"):
        name = f"{model}.bin"
        if model != missing:
            shutil.copyfile(OUT / "models" / name, models / name)
        elif missing == "sm195th":
            # A same-size impostor should be handled like a missing model.
            (models / name).write_bytes(bytes(1_354_625))
    db = tmp_path / "missing.anki2"
    seed(db, "both", int(time.time() * 1000))
    assert not android(db, True, models)


def test_mixed_presets_limit_instant_to_enabled_decks(tmp_path):
    seed_path = tmp_path / "mixed.anki2"
    seed(seed_path, "both", int(time.time() * 1000))
    col = Collection(str(seed_path))
    try:
        # Keep three future reviews on Instant. Give a standard child preset
        # two due reviews and one future review, which must stay out of the queue.
        child = col.decks.id(col.decks.get(1)["name"] + "::Standard")
        preset = col.decks.add_config_returning_id("Standard")
        col.decks.set_config_id_for_deck_dict(col.decks.get(child), preset)
        ids = sorted(col.find_cards(""))
        for index, cid in enumerate(ids[:3]):
            card = col.get_card(cid)
            card.did = child
            if index < 2:
                card.due = col.sched.today
            col.update_card(card)
        col.decks.select(1)
    finally:
        col.close()

    stock_db = tmp_path / "stock.anki2"
    shutil.copyfile(seed_path, stock_db)
    stock = android(stock_db, False)
    native = android(seed_path, True)
    assert [int(row[3]) for row in stock] == [2, 1]
    assert [int(row[3]) for row in native] == [5, 4, 3, 2]
    assert [int(row[4]) for row in native] == ids[:2] + ids[3:5]
    assert [row[10] for row in native[:2]] == [row[10] for row in stock]
