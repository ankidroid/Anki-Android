// License: GNU AGPL, version 3 or later; http://www.gnu.org/licenses/agpl.html
//! Android's bridge from stock scheduler events to the desktop RWKV engine.
use crate::deckconfig::ReviewCardOrder;
use crate::prelude::*;
use crate::rwkv::{ReviewInput, ReviewPredictionRequest, RwkvInference, StatePrecision};
use crate::scheduler::queue::DueCard;
use crate::scheduler::timing::SchedTimingToday;
use std::collections::HashMap;
use std::fmt;
use std::path::PathBuf;

// Only the app supplies this directory. Presets never contain paths or model data.
fn model_path(name: &str, digest: &str) -> Option<PathBuf> {
    use sha2::{Digest, Sha256};

    let path =
        PathBuf::from(std::env::var_os("ANKIDROID_RWKV_MODELS")?).join(format!("{name}.bin"));
    if std::fs::metadata(&path).ok()?.len() != 1_354_625 {
        return None;
    }
    let bytes = std::fs::read(&path).ok()?;
    (hex::encode(Sha256::digest(bytes)) == digest).then_some(path)
}

const CURVE_SHA256: &str = "7e832af0b20c6bc18cccd99076f401af4d46c09b0300eb34fb2878a1d1fe56bf";
const INSTANT_SHA256: &str = "0980d80fc5df4b29c60fe03c15bca6b99f0f234b89b2c399cff679313e1dfd0a";

#[derive(Clone, Copy, Debug)]
struct Options {
    curve: bool,
    instant: bool,
    from_creation: bool,
    grade_order: bool,
    min_secs: i64,
    min_reviews: usize,
}

impl Options {
    fn from_config(config: &DeckConfig) -> Self {
        let other: serde_json::Value =
            serde_json::from_slice(&config.inner.other).unwrap_or_default();
        let data = &other["jschoreels.rwkv"];
        Self {
            curve: data["rwkv_review_enabled"].as_bool().unwrap_or(false),
            instant: data["rwkv_review_instant_order_enabled"]
                .as_bool()
                .unwrap_or(false),
            from_creation: data["rwkv_review_first_review_elapsed_from_card_creation"]
                .as_bool()
                .unwrap_or(true),
            grade_order: data["rwkv_review_enforce_grade_order"]
                .as_bool()
                .unwrap_or(true),
            min_secs: data["rwkv_review_min_elapsed_secs"].as_i64().unwrap_or(30),
            min_reviews: data["rwkv_review_min_intervening_reviews"]
                .as_u64()
                .unwrap_or(5) as usize,
        }
    }
}

#[derive(Clone, Copy)]
struct Route {
    preset: i64,
    target: f32,
    options: Options,
}

pub(crate) struct Session {
    curve: Option<RwkvInference>,
    instant: Option<RwkvInference>,
    routes: HashMap<i64, Route>,
    last: HashMap<i64, (i64, usize)>,
    reviews: usize,
    last_id: i64,
    day: u32,
    pub(crate) changed: bool,
}

impl fmt::Debug for Session {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("RwkvSession")
            .field("reviews", &self.reviews)
            .finish_non_exhaustive()
    }
}

fn day_at(at: i64, timing: SchedTimingToday) -> i64 {
    let days_ago = (timing.next_day_at.0 - 1 - at / 1000).max(0) / 86400;
    (i64::from(timing.days_elapsed) - days_ago).max(0)
}

impl Session {
    fn new(
        col: &Collection,
        timing: SchedTimingToday,
        configs: HashMap<DeckConfigId, DeckConfig>,
        require_instant: bool,
    ) -> Result<Option<Self>> {
        let mut routes = HashMap::new();
        let (mut curve, mut instant) = (false, false);
        for (did, deck) in col.storage.get_decks_map()? {
            if let Some(config) = deck.config_id().and_then(|id| configs.get(&id)) {
                let options = Options::from_config(config);
                curve |= options.curve;
                instant |= options.instant;
                routes.insert(
                    did.0,
                    Route {
                        preset: config.id.0,
                        target: deck.effective_desired_retention(config),
                        options,
                    },
                );
            }
        }
        if !instant && (require_instant || !curve) {
            return Ok(None);
        }
        // A synced preset may arrive before its models. Fall back per preset,
        // never run half of a requested pair or fail opening the collection.
        let curve_path = curve.then(|| model_path("sm195th", CURVE_SHA256)).flatten();
        let instant_path = instant
            .then(|| model_path("sm205sio", INSTANT_SHA256))
            .flatten();
        curve = false;
        instant = false;
        for route in routes.values_mut() {
            let options = &mut route.options;
            if (options.curve && curve_path.is_none())
                || (options.instant && instant_path.is_none())
            {
                options.curve = false;
                options.instant = false;
            }
            curve |= options.curve;
            instant |= options.instant;
        }
        if !instant && (require_instant || !curve) {
            return Ok(None);
        }
        let precision = StatePrecision::parse("compact_lowrank")?;
        // The two Small models share the layout and the leak-free input transform.
        // Unlike the Tiny models, the Small pair has no score ensemble.
        let load = |model: PathBuf| {
            RwkvInference::load_with_precision(model, 0.9, 36500, precision)?
                .with_leak_free_inputs()
        };
        let curve = curve_path.filter(|_| curve).map(load).transpose()?;
        let instant = instant_path.filter(|_| instant).map(load).transpose()?;
        Ok(Some(Self {
            curve,
            instant,
            routes,
            last: HashMap::new(),
            reviews: 0,
            last_id: 0,
            day: timing.days_elapsed,
            changed: true,
        }))
    }

    pub(crate) fn instant_enabled(&self) -> bool {
        self.instant.is_some()
    }

    fn advance(&mut self, inputs: Vec<ReviewInput>) -> Result<()> {
        match (&mut self.curve, &mut self.instant) {
            (Some(curve), Some(instant)) => {
                let copy = inputs.clone();
                let (a, b) = rayon::join(
                    || curve.warm_up_reviews(copy, false),
                    || instant.warm_up_reviews(inputs, false),
                );
                a?;
                b?;
            }
            (Some(engine), None) | (None, Some(engine)) => {
                engine.warm_up_reviews(inputs, false)?;
            }
            _ => unreachable!(),
        }
        Ok(())
    }

    fn input(
        &self,
        cid: i64,
        nid: i64,
        did: i64,
        kind: i64,
        at: i64,
        timing: SchedTimingToday,
        query: bool,
    ) -> ReviewInput {
        let route = self.routes[&did];
        let day = day_at(at, timing);
        let (days, secs) = if let Some(&(last, _)) = self.last.get(&cid) {
            if query {
                (
                    (timing.next_day_at.0 - last / 1000).max(0) / 86400,
                    (at / 1000 - last / 1000).max(0),
                )
            } else {
                (
                    (day - day_at(last, timing)).max(0),
                    ((at - last) / 1000).max(0),
                )
            }
        } else if kind == 0 && route.options.from_creation {
            let secs = if query {
                (at / 1000 - cid / 1000).max(0)
            } else {
                ((at - cid) / 1000).max(0)
            };
            (secs / 86400, secs)
        } else {
            (-1, -1)
        };
        ReviewInput {
            card_id: cid,
            note_id: Some(nid),
            deck_id: Some(did),
            preset_id: Some(route.preset),
            is_query: query,
            ease: None,
            duration_millis: None,
            card_type: Some(kind),
            day_offset: Some(day),
            current_elapsed_days: (!query || days >= 0).then_some(days),
            current_elapsed_seconds: (!query || secs >= 0).then_some(secs),
            target_retentions: [Some(route.target); 4],
            enforce_grade_order: route.options.grade_order,
            show_millis: Some(at),
        }
    }

    // Consume only committed rows. Undo, sync and edits discard the session.
    fn replay(&mut self, db: &rusqlite::Connection, timing: SchedTimingToday) -> Result<()> {
        let sql = if self.last_id == 0 {
            include_str!("rwkv_history.sql")
        } else {
            "select r.id,r.cid,c.nid,case when c.odid!=0 then c.odid else c.did end,
                    r.ease,r.time,r.type from revlog r join cards c on c.id=r.cid
             where r.id>?1 and r.ease between 1 and 4 and r.type between 0 and 5
             and not (r.type=3 and r.factor=0) and c.type!=0 order by r.id"
        };
        let mut stmt = db.prepare(sql)?;
        let mut rows = stmt.query([self.last_id])?;
        let mut inputs = Vec::new();
        while let Some(row) = rows.next()? {
            let (id, cid, nid, did) = (row.get(0)?, row.get(1)?, row.get(2)?, row.get(3)?);
            if !self.routes.contains_key(&did) {
                continue;
            }
            let duration: i64 = row.get(5)?;
            let rev_kind: i64 = row.get(6)?;
            let kind = if rev_kind == 0 && !self.last.contains_key(&cid) {
                0
            } else {
                rev_kind + 1
            };
            let mut input = self.input(cid, nid, did, kind, id, timing, false);
            input.ease = Some(row.get(4)?);
            input.duration_millis = Some(duration);
            input.show_millis = Some(id - duration);
            input.target_retentions = [None; 4];
            input.enforce_grade_order = true;
            self.reviews += 1;
            self.last.insert(cid, (id, self.reviews));
            self.last_id = id;
            inputs.push(input);
            if inputs.len() == 1024 {
                self.advance(std::mem::take(&mut inputs))?;
            }
        }
        if !inputs.is_empty() {
            self.advance(inputs)?;
        }
        self.changed = false;
        Ok(())
    }
}

impl Collection {
    fn rwkv_session(
        &mut self,
        timing: SchedTimingToday,
        require_instant: bool,
    ) -> Result<Option<&mut Session>> {
        if !self.fsrs_enabled() {
            return Ok(None);
        }
        let mut session = match self.state.rwkv.take() {
            Some(s) if s.day == timing.days_elapsed => s,
            _ => {
                let configs = self.storage.get_deck_config_map()?;
                if !configs.values().any(|c| {
                    let o = Options::from_config(c);
                    o.instant || (!require_instant && o.curve)
                }) {
                    return Ok(None);
                }
                let Some(session) = Session::new(self, timing, configs, require_instant)? else {
                    return Ok(None);
                };
                session
            }
        };
        if session.changed {
            session.replay(&self.storage.db, timing)?;
        }
        self.state.rwkv = Some(session);
        Ok(self
            .state
            .rwkv
            .as_mut()
            .filter(|s| !require_instant || s.instant_enabled()))
    }

    pub(crate) fn apply_rwkv_curve(
        &mut self,
        card: &Card,
        config: &DeckConfig,
        timing: SchedTimingToday,
        states: &mut fsrs::NextStates,
    ) -> Result<()> {
        if !Options::from_config(config).curve {
            return Ok(());
        }
        let Some(s) = self.rwkv_session(timing, false)? else {
            return Ok(());
        };
        let did = if card.original_deck_id.0 == 0 {
            card.deck_id
        } else {
            card.original_deck_id
        };
        if !s.routes.get(&did.0).is_some_and(|r| r.options.curve) {
            return Ok(());
        }
        let kind = if card.original_deck_id.0 == 0 {
            card.ctype as i64
        } else {
            4
        };
        let input = s.input(
            card.id.0,
            card.note_id.0,
            did.0,
            kind,
            TimestampMillis::now().0,
            timing,
            true,
        );
        let curve = s.curve.as_mut().or_invalid("missing RWKV curve model")?;
        let state = curve.warm_up_state(&input);
        let output = curve
            .predict_many(vec![ReviewPredictionRequest { input, state }])?
            .pop()
            .or_invalid("missing RWKV prediction")?;
        for (i, item) in [
            &mut states.again,
            &mut states.hard,
            &mut states.good,
            &mut states.easy,
        ]
        .into_iter()
        .enumerate()
        {
            if let Some(days) = output.intervals[i].filter(|d| d.is_finite() && *d > 0.0) {
                item.interval = days;
            }
            // Set memory before Anki derives both halves of a relearning state.
            if let Some(s90) = output.s90s[i].filter(|v| v.is_finite() && *v > 0.0) {
                item.memory.stability = s90;
            }
        }
        Ok(())
    }

    pub(crate) fn rwkv_due(
        &mut self,
        timing: SchedTimingToday,
        active: bool,
    ) -> Result<Option<InstantDue>> {
        let Some(s) = self.rwkv_session(timing, true)? else {
            return Ok(None);
        };
        let mut due = InstantDue::default();
        for (&did, r) in &s.routes {
            if r.options.instant {
                due.counts.insert(DeckId(did), 0);
            }
        }
        let s = self.state.rwkv.as_mut().unwrap();
        let now = TimestampMillis::now().0;
        let mut stmt=self.storage.db.prepare(if active {
            "select id,nid,did from cards where queue=2 and odid=0 and did in (select id from active_decks)"
        } else {
            "select id,nid,did from cards where queue=2 and odid=0"
        })?;
        let mut rows = stmt.query([])?;
        let mut inputs = Vec::new();
        while let Some(row) = rows.next()? {
            let (cid, nid, did) = (row.get(0)?, row.get(1)?, row.get(2)?);
            let Some(r) = s.routes.get(&did).filter(|r| r.options.instant) else {
                continue;
            };
            if let Some(&(last, index)) = s.last.get(&cid) {
                if (now - last) / 1000 < r.options.min_secs
                    || (day_at(last, timing) == timing.days_elapsed as i64
                        && now - last < 86400000
                        && s.reviews - index < r.options.min_reviews)
                {
                    continue;
                }
            }
            inputs.push(s.input(cid, nid, did, 2, now, timing, true));
            if inputs.len() == 512 {
                due.score(s, std::mem::take(&mut inputs))?;
            }
        }
        if !inputs.is_empty() {
            due.score(s, inputs)?;
        }
        Ok(Some(due))
    }
}

#[derive(Default)]
pub(crate) struct InstantDue {
    pub counts: HashMap<DeckId, u32>,
    scores: HashMap<CardId, (f32, f32)>,
}
impl InstantDue {
    fn score(&mut self, s: &mut Session, inputs: Vec<ReviewInput>) -> Result<()> {
        let ids: Vec<_> = inputs
            .iter()
            .map(|x| (x.card_id, x.deck_id.unwrap()))
            .collect();
        let scores = s
            .instant
            .as_mut()
            .or_invalid("missing RWKV instant model")?
            .predict_retrievability_many_from_warm_up(inputs)?;
        for ((cid, did), score) in ids.into_iter().zip(scores) {
            let target = s.routes[&did].target;
            if score.is_finite() && score <= target {
                self.scores.insert(CardId(cid), (score, target));
                *self.counts.entry(DeckId(did)).or_default() += 1;
            }
        }
        Ok(())
    }

    pub(crate) fn includes(&self, card: &DueCard, today: u32) -> bool {
        if self.counts.contains_key(&card.current_deck_id) {
            self.scores.contains_key(&card.id)
        } else {
            card.due <= today as i32
        }
    }

    pub(crate) fn sort(&self, cards: &mut [DueCard], order: ReviewCardOrder) {
        use ReviewCardOrder::*;
        if !matches!(
            order,
            RetrievabilityAscending | RetrievabilityDescending | RelativeOverdueness
        ) {
            return;
        }
        let key = |card: &DueCard| {
            self.scores
                .get(&card.id)
                .map(|&(score, target)| match order {
                    RelativeOverdueness => score / target.max(0.0001),
                    RetrievabilityDescending => -score,
                    _ => score,
                })
                .unwrap_or(f32::INFINITY)
        };
        cards.sort_by(|a, b| key(a).total_cmp(&key(b)));
    }
}
