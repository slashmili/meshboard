//! Yjs-compatible board state and validated operations for native applications.
use serde_json::Value;
use yrs::types::ToJson;
use yrs::updates::{decoder::Decode, encoder::Encode};
use yrs::{Any, Doc, Map, MapRef, Observable, ReadTxn, StateVector, Transact, Update};

#[cfg(feature = "jvm")]
mod jvm;

#[cfg(any(feature = "jvm", feature = "c-api"))]
mod bridge;
#[cfg(feature = "c-api")]
mod c_api;

mod history;
mod images;
use history::History;

/// Shared protocol maximum number of atomic visible elements.
const MAX_ELEMENTS: usize = 2000;

#[derive(Clone, Copy)]
enum ChangeKind {
    Local,
    Remote,
    History,
}
#[derive(Clone, Copy)]
enum Direction {
    Undo,
    Redo,
}

mod error;
pub use error::BoardError;

/// An in-memory board replica. Use validated operations for application input.
#[derive(Debug)]
pub struct Board {
    doc: Doc,
    elements: MapRef,
    metadata: MapRef,
    history: History,
}

impl Board {
    fn staged(
        &mut self,
        kind: ChangeKind,
        change: impl FnOnce(&Board) -> Result<(), BoardError>,
    ) -> Result<(), BoardError> {
        let before = self.history_state()?;
        let candidate = Board::new(self.doc.client_id().get());
        candidate.apply(&self.update(&[0])?)?;
        let changed = std::sync::Arc::new(std::sync::Mutex::new(std::collections::HashSet::new()));
        let captured = changed.clone();
        let _subscription = candidate.elements.observe(move |txn, event| {
            captured
                .lock()
                .unwrap_or_else(std::sync::PoisonError::into_inner)
                .extend(event.keys(txn).keys().map(|id| id.to_string()));
        });
        let captured = changed.clone();
        let _metadata_subscription = candidate.metadata.observe(move |txn, event| {
            if event.keys(txn).contains_key("name") {
                captured
                    .lock()
                    .unwrap_or_else(std::sync::PoisonError::into_inner)
                    .insert("metadata:name".into());
            }
        });
        change(&candidate)?;
        candidate.validate()?;
        let after = candidate.history_state()?;
        let mut history = std::mem::take(&mut self.history);
        match kind {
            ChangeKind::Local => history.record(&before, &after),
            ChangeKind::Remote => history.invalidate(
                &changed
                    .lock()
                    .unwrap_or_else(std::sync::PoisonError::into_inner),
            ),
            ChangeKind::History => {}
        }
        *self = candidate;
        self.history = history;
        Ok(())
    }

    /// Applies a remote update atomically after validating the resulting board.
    ///
    /// # Errors
    /// Rejects malformed, oversized, or invalid board state without committing it.
    pub fn validated_apply(&mut self, update: &[u8]) -> Result<(), BoardError> {
        if update.len() > 2 * 1024 * 1024 {
            return Err("CRDT update exceeds preview limits".into());
        }
        self.staged(ChangeKind::Remote, |candidate| candidate.apply(update))
    }

    /// Inserts an element only if the resulting board passes validation.
    ///
    /// # Errors
    /// Rejects invalid elements or a board exceeding its size limits.
    pub fn validated_put(&mut self, id: &str, value: &Value) -> Result<(), BoardError> {
        self.staged(ChangeKind::Local, |candidate| candidate.put(id, value))
    }

    /// Removes an element atomically, retaining the board on validation failure.
    ///
    /// # Errors
    /// Returns an error if the resulting board fails validation.
    pub fn validated_remove(&mut self, id: &str) -> Result<(), BoardError> {
        self.staged(ChangeKind::Local, |candidate| {
            candidate.remove(id);
            Ok(())
        })
    }

    /// Removes a batch atomically, retaining the board on validation failure.
    ///
    /// # Errors
    /// Rejects oversized batches or a resulting board that fails validation.
    pub fn validated_remove_all(&mut self, ids: &[String]) -> Result<(), BoardError> {
        if ids.len() > 10000 {
            return Err("Too many removed IDs".into());
        }
        self.staged(ChangeKind::Local, |candidate| {
            for id in ids {
                candidate.remove(id);
            }
            Ok(())
        })
    }

    /// Moves selected existing elements atomically, preserving their other current fields.
    ///
    /// # Errors
    /// Rejects invalid deltas, too many IDs, or resulting state outside board limits.
    pub fn validated_move(&mut self, ids: &[String], dx: f64, dy: f64) -> Result<(), BoardError> {
        if ids.len() > 2000 || !dx.is_finite() || !dy.is_finite() {
            return Err("Invalid move".into());
        }
        let selected: std::collections::HashSet<&str> = ids.iter().map(String::as_str).collect();
        self.staged(ChangeKind::Local, |candidate| {
            let mut elements = candidate.try_elements()?;
            for (id, element) in elements.as_object_mut().ok_or("Invalid elements")? {
                if !selected.contains(id.as_str()) {
                    continue;
                }
                let attached = [
                    element.get("startAttachment").is_some(),
                    element.get("endAttachment").is_some(),
                ];
                if attached == [true, true] {
                    continue;
                }
                for (index, point) in element["points"]
                    .as_array_mut()
                    .ok_or("Invalid points")?
                    .iter_mut()
                    .enumerate()
                {
                    if attached.get(index) == Some(&true) {
                        continue;
                    }
                    point["x"] = Value::from(point["x"].as_f64().ok_or("Invalid x")? + dx);
                    point["y"] = Value::from(point["y"].as_f64().ok_or("Invalid y")? + dy);
                }
                candidate.put(id, element)?;
            }
            Ok(())
        })
    }

    /// Whether a local action can currently be undone.
    #[must_use]
    pub fn can_undo(&self) -> bool {
        !self.history.undo.is_empty()
    }
    /// Whether an undone local action can currently be reapplied.
    #[must_use]
    pub fn can_redo(&self) -> bool {
        !self.history.redo.is_empty()
    }
    /// Reverts the latest local action without restoring remotely changed objects.
    ///
    /// # Errors
    /// Leaves state and history intact if the inverse exceeds document limits.
    pub fn undo(&mut self) -> Result<(), BoardError> {
        self.apply_history(Direction::Undo)
    }
    /// Reapplies the latest undone local action.
    ///
    /// # Errors
    /// Leaves state and history intact if the change exceeds document limits.
    pub fn redo(&mut self) -> Result<(), BoardError> {
        self.apply_history(Direction::Redo)
    }
    fn apply_history(&mut self, direction: Direction) -> Result<(), BoardError> {
        loop {
            let source = match direction {
                Direction::Undo => &self.history.undo,
                Direction::Redo => &self.history.redo,
            };
            let Some(action) = source.last() else {
                return Ok(());
            };
            let current = self.history_state()?;
            let action: Vec<_> = action
                .iter()
                .filter(|c| {
                    current.get(&c.id)
                        == match direction {
                            Direction::Undo => c.after.as_ref(),
                            Direction::Redo => c.before.as_ref(),
                        }
                })
                .cloned()
                .collect();
            if !action.is_empty() {
                self.staged(ChangeKind::History, |candidate| {
                    for change in &action {
                        let value = match direction {
                            Direction::Undo => &change.before,
                            Direction::Redo => &change.after,
                        };
                        if change.id == "metadata:name" {
                            if let Some(value) = value {
                                candidate.metadata.insert(
                                    &mut candidate.doc.transact_mut(),
                                    "name",
                                    value.as_str().ok_or("Invalid board name")?,
                                );
                            } else {
                                candidate
                                    .metadata
                                    .remove(&mut candidate.doc.transact_mut(), "name");
                            }
                        } else if let Some(value) = value {
                            candidate.put(&change.id, value)?;
                        } else {
                            candidate.remove(&change.id);
                        }
                    }
                    Ok(())
                })?;
            }
            let (source, target) = match direction {
                Direction::Undo => (&mut self.history.undo, &mut self.history.redo),
                Direction::Redo => (&mut self.history.redo, &mut self.history.undo),
            };
            source.pop();
            if !action.is_empty() {
                target.push(action);
                return Ok(());
            }
        }
    }

    fn validate(&self) -> Result<(), BoardError> {
        #[derive(serde::Deserialize)]
        #[serde(deny_unknown_fields)]
        struct Point {
            x: f64,
            y: f64,
            #[serde(default)]
            pressure: Option<f64>,
        }
        #[derive(serde::Deserialize)]
        #[serde(deny_unknown_fields)]
        struct Element {
            id: String,
            r#type: String,
            color: String,
            width: f64,
            points: Vec<Point>,
            #[serde(default)]
            text: Option<String>,
            #[serde(default)]
            image: Option<String>,
            #[serde(default, rename = "startAttachment")]
            start_attachment: Option<Value>,
            #[serde(default, rename = "endAttachment")]
            end_attachment: Option<Value>,
        }
        let txn = self.doc.transact();
        if txn
            .root_refs()
            .any(|(name, _)| name != "elements" && name != "metadata")
            || self.elements.len(&txn) as usize > MAX_ELEMENTS
        {
            return Err("Invalid CRDT roots or element count".into());
        }
        if self
            .elements
            .iter(&txn)
            .any(|(_, value)| !matches!(value, yrs::Out::Any(_)))
        {
            return Err("Expected atomic board elements".into());
        }
        if self.metadata.len(&txn) > 1 || self.metadata.iter(&txn).any(|(key, value)| {
            key != "name"
                || !matches!(value, yrs::Out::Any(Any::String(ref name)) if valid_board_name(name))
        }) {
            return Err("Invalid board metadata".into());
        }
        drop(txn);
        let json = self.try_elements()?;
        if self.update(&[0])?.len() > 2 * 1024 * 1024
            || serde_json::to_vec(&json)?.len() > 2 * 1024 * 1024
        {
            return Err("CRDT state exceeds preview limits".into());
        }
        if json
            .as_object()
            .ok_or("Invalid elements")?
            .values()
            .filter(|v| v["type"] == "image")
            .count()
            > 8
        {
            return Err("Too many images".into());
        }
        for (id, value) in json.as_object().ok_or("Invalid elements map")? {
            let e: Element = serde_json::from_value(value.clone())?;
            let is_text = matches!(e.r#type.as_str(), "text" | "sticky");
            // Presence matters: null must not bypass the same strict schema as web/Kotlin.
            let valid_text = if is_text {
                e.text
                    .as_ref()
                    .is_some_and(|text| (1..=500).contains(&text.encode_utf16().count()))
            } else {
                value.get("text").is_none()
            };
            let valid_pressure = value["points"].as_array().is_some_and(|points| {
                points.iter().all(|p| match p.get("pressure") {
                    None => true,
                    Some(pressure) => {
                        e.r#type == "pen"
                            && pressure.as_f64().is_some_and(|v| (0.0..=1.0).contains(&v))
                    }
                })
            });
            let valid_image = if e.r#type == "image" {
                e.image.as_deref().is_some_and(images::valid)
            } else {
                value.get("image").is_none()
            };
            let valid_attachments = [
                ("startAttachment", &e.start_attachment),
                ("endAttachment", &e.end_attachment),
            ]
            .iter()
            .all(|(key, anchor)| {
                if value.get(key).is_none() {
                    return true;
                }
                e.r#type == "arrow"
                    && anchor.as_ref().and_then(Value::as_object).is_some_and(|a| {
                        a.len() == 3
                            && a.get("id").and_then(Value::as_str).is_some_and(|target| {
                                !target.is_empty()
                                    && target.len() <= 80
                                    && target != id
                                    && target
                                        .bytes()
                                        .all(|b| b.is_ascii_alphanumeric() || b == b'-')
                            })
                            && ["x", "y"].iter().all(|k| {
                                a.get(*k)
                                    .and_then(Value::as_f64)
                                    .is_some_and(|n| (0.0..=1.0).contains(&n))
                            })
                    })
            });
            if !valid_attachments
                || !valid_image
                || !valid_text
                || !valid_pressure
                || e.id != *id
                || id.is_empty()
                || id.len() > 80
                || !id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-')
                || ![
                    "pen",
                    "rectangle",
                    "ellipse",
                    "line",
                    "arrow",
                    "text",
                    "sticky",
                    "image",
                ]
                .contains(&e.r#type.as_str())
                || e.color.len() != 7
                || !e.color.starts_with('#')
                || !e.color.as_bytes()[1..].iter().all(u8::is_ascii_hexdigit)
                || !(1.0..=32.0).contains(&e.width)
                || e.points.is_empty()
                || e.points.len() > 12000
                || (e.r#type != "pen" && e.points.len() != 2)
                || e.points.iter().any(|p| {
                    !(-1e7..=1e7).contains(&p.x)
                        || !(-1e7..=1e7).contains(&p.y)
                        || p.pressure.is_some_and(|v| !(0.0..=1.0).contains(&v))
                })
            {
                return Err("Invalid board element".into());
            }
        }
        Ok(())
    }

    /// Creates an empty production replica with an independently generated client ID.
    #[must_use]
    pub fn random() -> Self {
        let doc = Doc::new();
        let elements = doc.get_or_insert_map("elements");
        let metadata = doc.get_or_insert_map("metadata");
        Self {
            doc,
            elements,
            metadata,
            history: History::default(),
        }
    }

    /// The harness supplies unique client IDs for deterministic test replicas.
    /// Production replicas must use independently generated IDs.
    #[must_use]
    pub fn new(client_id: u64) -> Self {
        let doc = Doc::with_client_id(client_id);
        let elements = doc.get_or_insert_map("elements");
        let metadata = doc.get_or_insert_map("metadata");
        Self {
            doc,
            elements,
            metadata,
            history: History::default(),
        }
    }

    /// Returns cosmetic metadata; legacy documents have no name.
    ///
    /// # Errors
    /// Returns an error if unchecked state is not representable as JSON.
    pub fn metadata(&self) -> Result<Value, BoardError> {
        let mut json = String::new();
        self.metadata
            .to_json(&self.doc.transact())
            .to_json(&mut json);
        Ok(serde_json::from_str(&json)?)
    }

    fn history_state(&self) -> Result<Value, BoardError> {
        let mut state = self.try_elements()?;
        if let Some(name) = self.metadata()?.get("name") {
            state
                .as_object_mut()
                .ok_or("Invalid elements")?
                .insert("metadata:name".into(), name.clone());
        }
        Ok(state)
    }

    /// Renames the board as one undoable local change.
    ///
    /// # Errors
    /// Rejects names outside the shared plain-text limits.
    pub fn rename(&mut self, name: &str) -> Result<(), BoardError> {
        let name = trim_board_name(name);
        if !valid_board_name(name) {
            return Err("Invalid board name".into());
        }
        self.staged(ChangeKind::Local, |candidate| {
            candidate
                .metadata
                .insert(&mut candidate.doc.transact_mut(), "name", name);
            Ok(())
        })
    }

    /// Sets an initial imported/generated name without creating undo history.
    ///
    /// # Errors
    /// Rejects invalid names or document limits. Existing names are preserved.
    pub fn initialize_name(&mut self, name: &str) -> Result<(), BoardError> {
        if self.metadata()?.get("name").is_some() {
            return Ok(());
        }
        if !valid_board_name(name) {
            return Err("Invalid board name".into());
        }
        self.staged(ChangeKind::History, |candidate| {
            candidate
                .metadata
                .insert(&mut candidate.doc.transact_mut(), "name", name);
            Ok(())
        })
    }

    /// Initializes an unused replica from visible snapshot content in one validation pass.
    ///
    /// No invitation, awareness, old CRDT history or undo entries are imported.
    ///
    /// # Errors
    /// Rejects used replicas, duplicate IDs, invalid names/elements and document limits.
    /// Every failure retains the original replica unchanged.
    pub fn initialize_snapshot(
        &mut self,
        name: &str,
        elements: &[Value],
    ) -> Result<(), BoardError> {
        if !self.doc.transact().state_vector().is_empty() {
            return Err("Snapshot initialization requires an unused document".into());
        }
        if !valid_board_name(name) || elements.len() > MAX_ELEMENTS {
            return Err("Invalid snapshot name or element count".into());
        }
        let candidate = Board::new(self.doc.client_id().get());
        candidate
            .metadata
            .insert(&mut candidate.doc.transact_mut(), "name", name);
        let mut ids = std::collections::HashSet::with_capacity(elements.len());
        for element in elements {
            let id = element
                .get("id")
                .and_then(Value::as_str)
                .ok_or("Missing element ID")?;
            if !ids.insert(id) {
                return Err("Duplicate board element IDs".into());
            }
            candidate.put(id, element)?;
        }
        candidate.validate()?;
        *self = candidate;
        Ok(())
    }

    /// Applies a binary update without board-schema validation.
    ///
    /// # Errors
    /// Rejects malformed encoding or updates Yrs cannot apply. Use
    /// [`Self::validated_apply`] for atomic validation of application input.
    pub fn apply(&self, update: &[u8]) -> Result<(), BoardError> {
        self.doc
            .transact_mut()
            .apply_update(Update::decode_v1(update)?)?;
        Ok(())
    }

    /// Inserts JSON without board-schema validation, for compatibility tooling.
    ///
    /// # Errors
    /// Returns an error if the value cannot be converted to Yrs JSON.
    pub fn put(&self, id: &str, value: &Value) -> Result<(), BoardError> {
        let value = Any::from_json(&serde_json::to_string(value)?)?;
        self.elements
            .insert(&mut self.doc.transact_mut(), id, value);
        Ok(())
    }

    /// Removes an element without validating the remaining board.
    pub fn remove(&self, id: &str) {
        self.elements.remove(&mut self.doc.transact_mut(), id);
    }

    /// Encodes the replica clocks used to request missing updates.
    #[must_use]
    pub fn state_vector(&self) -> Vec<u8> {
        self.doc.transact().state_vector().encode_v1()
    }

    /// Encodes changes missing from the supplied remote state vector.
    ///
    /// # Errors
    /// Rejects malformed binary state vectors.
    pub fn update(&self, target: &[u8]) -> Result<Vec<u8>, BoardError> {
        Ok(self
            .doc
            .transact()
            .encode_state_as_update_v1(&StateVector::decode_v1(target)?))
    }

    /// Serializes the board for compatibility callers using trusted input.
    ///
    /// # Panics
    /// Panics if unchecked operations introduced data that JSON cannot represent
    /// within its parsing limits. Use [`Self::try_elements`] for external data.
    #[must_use]
    pub fn elements(&self) -> Value {
        self.try_elements()
            .expect("board elements must be representable as JSON")
    }

    /// Serializes the board without panicking on JSON parsing limits.
    ///
    /// # Errors
    /// Returns an error if the serialized state cannot be parsed as JSON.
    pub fn try_elements(&self) -> Result<Value, BoardError> {
        let mut json = String::new();
        self.elements
            .to_json(&self.doc.transact())
            .to_json(&mut json);
        Ok(serde_json::from_str(&json)?)
    }
}

fn trim_board_name(name: &str) -> &str {
    name.trim_matches(|c| matches!(c as u32, 9..=13 | 0x20 | 0x85 | 0xa0 | 0x1680 | 0x2000..=0x200a | 0x2028 | 0x2029 | 0x202f | 0x205f | 0x3000 | 0xfeff))
}

fn valid_board_name(name: &str) -> bool {
    (1..=60).contains(&name.encode_utf16().count())
        && trim_board_name(name) == name
        && !name.chars().any(|c| matches!(c as u32, 0..=31 | 127..=159))
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn stroke(id: &str, x: i32) -> Value {
        json!({"id":id,"type":"pen","color":"#293b36","width":3,"points":[{"x":x,"y":0}]})
    }
    #[test]
    fn metadata_fixtures_are_strict_and_renames_converge_with_local_history() {
        let fixtures: Value = serde_json::from_str(include_str!(
            "../../shared-protocol/fixtures/board-metadata.json"
        ))
        .unwrap();
        for item in fixtures["valid"].as_array().unwrap() {
            let mut board = Board::new(1);
            if let Some(name) = item.get("name") {
                board.initialize_name(name.as_str().unwrap()).unwrap();
            }
            board.validate().unwrap();
            assert!(!board.can_undo());
        }
        for item in fixtures["invalid"].as_array().unwrap() {
            let remote = Board::new(2);
            for (key, value) in item.as_object().unwrap() {
                remote.metadata.insert(
                    &mut remote.doc.transact_mut(),
                    key.as_str(),
                    Any::from_json(&value.to_string()).unwrap(),
                );
            }
            let mut board = Board::new(1);
            board.initialize_name("Safe name").unwrap();
            assert!(board
                .validated_apply(&remote.update(&[0]).unwrap())
                .is_err());
            assert_eq!(board.metadata().unwrap()["name"], "Safe name");
        }
        let mut a = Board::new(1);
        let mut b = Board::new(2);
        a.initialize_name("Neon Kernel Riot").unwrap();
        b.validated_apply(&a.update(&[0]).unwrap()).unwrap();
        a.rename("  Local name  ").unwrap();
        a.validated_put("a", &stroke("a", 0)).unwrap();
        a.undo().unwrap();
        assert_eq!(a.metadata().unwrap()["name"], "Local name");
        a.undo().unwrap();
        assert_eq!(a.metadata().unwrap()["name"], "Neon Kernel Riot");
        a.redo().unwrap();
        b.validated_apply(&a.update(&[0]).unwrap()).unwrap();
        a.rename("Concurrent A").unwrap();
        b.rename("Concurrent B").unwrap();
        a.validated_apply(&b.update(&[0]).unwrap()).unwrap();
        b.validated_apply(&a.update(&[0]).unwrap()).unwrap();
        assert_eq!(a.metadata().unwrap(), b.metadata().unwrap());
    }

    #[test]
    fn history_preserves_remote_objects_and_invalidates_identical_remote_writes() {
        let mut a = Board::new(1);
        let mut b = Board::new(2);
        a.validated_put("a", &stroke("a", 0)).unwrap();
        b.validated_apply(&a.update(&[0]).unwrap()).unwrap();
        assert!(!b.can_undo());
        b.validated_put("b", &stroke("b", 0)).unwrap();
        a.validated_apply(&b.update(&a.state_vector()).unwrap())
            .unwrap();
        a.undo().unwrap();
        assert!(a.elements().get("a").is_none());
        assert!(a.elements().get("b").is_some());
        a.redo().unwrap();
        assert!(a.elements().get("a").is_some());
        b.validated_apply(&a.update(&b.state_vector()).unwrap())
            .unwrap();
        b.validated_put("a", &stroke("a", 0)).unwrap();
        a.validated_apply(&b.update(&a.state_vector()).unwrap())
            .unwrap();
        assert!(!a.can_undo());
    }
    #[test]
    fn group_moves_and_clears_are_single_history_actions() {
        let mut a = Board::new(1);
        a.validated_put("a", &stroke("a", 0)).unwrap();
        a.validated_put("b", &stroke("b", 10)).unwrap();
        let before = a.elements();
        a.validated_move(&["a".into(), "b".into()], 20.0, 30.0)
            .unwrap();
        let moved = a.elements();
        a.undo().unwrap();
        assert_eq!(a.elements(), before);
        a.redo().unwrap();
        assert_eq!(a.elements(), moved);
        a.validated_remove_all(&["a".into(), "b".into()]).unwrap();
        a.undo().unwrap();
        assert_eq!(a.elements(), moved);
        a.validated_put("c", &stroke("c", 0)).unwrap();
        assert!(!a.can_redo());
    }
    #[test]
    fn rejected_undo_retains_document_and_history() {
        let mut a = Board::new(1);
        let mut b = Board::new(2);
        for i in 0..2000 {
            let id = format!("e-{i}");
            a.put(&id, &stroke(&id, 0)).unwrap();
        }
        a.validated_remove("e-0").unwrap();
        b.validated_apply(&a.update(&[0]).unwrap()).unwrap();
        b.validated_put("new", &stroke("new", 0)).unwrap();
        a.validated_apply(&b.update(&a.state_vector()).unwrap())
            .unwrap();
        let before = a.elements();
        assert!(a.undo().is_err());
        assert_eq!(a.elements(), before);
        assert!(a.can_undo());
        assert!(!a.can_redo());
    }
    #[test]
    fn history_retains_only_one_hundred_actions() {
        let mut a = Board::new(1);
        for i in 0..101 {
            a.validated_put("a", &stroke("a", i)).unwrap();
        }
        for _ in 0..100 {
            a.undo().unwrap();
        }
        assert_eq!(a.elements()["a"], stroke("a", 0));
        assert!(!a.can_undo());
    }

    #[test]
    fn moves_are_atomic_skip_deleted_objects_and_preserve_pressure() {
        let mut board = Board::new(1);
        for id in ["a", "b"] {
            board
                .validated_put(
                    id,
                    &json!({"id":id,"type":"pen","color":"#293b36","width":3,
                "points":[{"x":if id == "b" { 1e7 } else { 1.0 },"y":2,"pressure":0.5}]}),
                )
                .unwrap();
        }
        let before = board.elements();
        assert!(board
            .validated_move(&["a".into(), "b".into()], 1.0, 0.0)
            .is_err());
        assert_eq!(board.elements(), before);
        board.validated_remove("b").unwrap();
        let vector = board.state_vector();
        let mut peer = Board::new(2);
        peer.validated_apply(&board.update(&[0]).unwrap()).unwrap();
        board
            .validated_move(&["a".into(), "b".into(), "a".into()], 10.0, -3.0)
            .unwrap();
        peer.validated_apply(&board.update(&vector).unwrap())
            .unwrap();
        assert_eq!(board.elements(), peer.elements());
        assert_eq!(
            board.elements()["a"]["points"][0],
            json!({"x":11,"y":-1,"pressure":0.5})
        );
        assert!(board.elements().get("b").is_none());
    }

    #[test]
    fn pressure_round_trips_and_invalid_samples_are_atomic() {
        let mut a = Board::new(1);
        let mut b = Board::new(2);
        let pen = json!({"id":"pressure","type":"pen","color":"#293b36","width":8,
            "points":[{"x":0,"y":0,"pressure":0},{"x":100,"y":0,"pressure":1}]});
        a.validated_put("pressure", &pen).unwrap();
        b.validated_apply(&a.update(&[0]).unwrap()).unwrap();
        assert_eq!(a.elements(), b.elements());
        for pressure in [json!(-0.1), json!(1.1), Value::Null, json!("0.5")] {
            let mut invalid = pen.clone();
            invalid["points"][0]["pressure"] = pressure;
            assert!(b.validated_put("pressure", &invalid).is_err());
            assert_eq!(a.elements(), b.elements());
        }
        let mut invalid = pen;
        invalid["type"] = json!("arrow");
        assert!(b.validated_put("pressure", &invalid).is_err());
    }

    #[test]
    fn arrow_updates_round_trip_and_reject_invalid_geometry() {
        let mut a = Board::new(1);
        let mut b = Board::new(2);
        let arrow = json!({"id":"arrow","type":"arrow","color":"#293b36","width":3,
            "points":[{"x":0,"y":0},{"x":100,"y":0}]});
        a.validated_put("arrow", &arrow).unwrap();
        b.validated_apply(&a.update(&[0]).unwrap()).unwrap();
        assert_eq!(a.elements(), b.elements());
        let mut invalid = arrow;
        invalid["points"] = json!([{"x":0,"y":0}]);
        assert!(b.validated_put("arrow", &invalid).is_err());
        assert_eq!(a.elements(), b.elements());
    }

    #[test]
    fn connector_fixtures_and_moves_preserve_attached_endpoints() {
        let fixtures: Value = serde_json::from_str(include_str!(
            "../../shared-protocol/fixtures/connectors.json"
        ))
        .unwrap();
        let mut board = Board::new(1001);
        for e in fixtures["valid"].as_array().unwrap() {
            board.validated_put("arrow", e).unwrap();
        }
        for e in fixtures["invalid"].as_array().unwrap() {
            assert!(board.validated_put("arrow", e).is_err());
        }
        let before = board.elements();
        board.validated_move(&["arrow".into()], 20.0, 10.0).unwrap();
        assert_eq!(board.elements(), before);
        board.validated_put("arrow", &fixtures["valid"][0]).unwrap();
        board.validated_move(&["arrow".into()], 20.0, 10.0).unwrap();
        assert_eq!(
            board.elements()["arrow"]["points"][0],
            fixtures["valid"][0]["points"][0]
        );
        assert_eq!(board.elements()["arrow"]["points"][1]["x"], 420.0);
        board.undo().unwrap();
        assert_eq!(board.elements()["arrow"], fixtures["valid"][0]);
    }

    #[test]
    fn image_fixtures_and_history_round_trip() {
        let fixtures: Value = serde_json::from_str(include_str!(
            "../../shared-protocol/fixtures/image-elements.json"
        ))
        .unwrap();
        let mut a = Board::new(901);
        let mut b = Board::new(902);
        for element in fixtures["valid"].as_array().unwrap() {
            a.validated_put(element["id"].as_str().unwrap(), element)
                .unwrap();
        }
        b.validated_apply(&a.update(&[0]).unwrap()).unwrap();
        assert_eq!(a.elements(), b.elements());
        for element in fixtures["invalid"].as_array().unwrap() {
            let before = a.elements();
            assert!(a.validated_put("image-png", element).is_err());
            assert_eq!(a.elements(), before);
        }
        let before = a.elements();
        a.undo().unwrap();
        a.redo().unwrap();
        assert_eq!(a.elements(), before);
        for i in 0..6 {
            let mut e = fixtures["valid"][0].clone();
            e["id"] = Value::from(format!("extra-{i}"));
            a.validated_put(e["id"].as_str().unwrap(), &e).unwrap();
        }
        let mut e = fixtures["valid"][0].clone();
        e["id"] = Value::from("too-many");
        assert!(a.validated_put("too-many", &e).is_err());
    }

    #[test]
    fn text_fixtures_validate_and_invalid_updates_leave_state_intact() {
        let fixtures: Value = serde_json::from_str(include_str!(
            "../../shared-protocol/fixtures/text-elements.json"
        ))
        .expect("valid fixture JSON");
        let mut board = Board::new(1);
        for element in fixtures["valid"].as_array().expect("valid fixtures") {
            let id = element["id"].as_str().expect("fixture id");
            board
                .validated_put(id, element)
                .expect("valid text element");
        }
        let before = board.try_elements().expect("valid board");
        for element in fixtures["invalid"].as_array().expect("invalid fixtures") {
            let id = element["id"].as_str().expect("fixture id");
            assert!(
                board.validated_put(id, element).is_err(),
                "accepted invalid text: {element}"
            );
            let remote = Board::new(2);
            remote.put(id, element).expect("raw fixture insertion");
            assert!(board
                .validated_apply(&remote.update(&[0]).expect("fixture update"))
                .is_err());
            assert_eq!(board.try_elements().expect("unchanged board"), before);
        }
    }

    #[test]
    fn deeply_nested_remote_values_are_rejected_without_mutation() {
        let mut board = Board::new(1);
        let previous = board.state_vector();
        let remote = Board::new(2);
        let mut value = Any::Null;
        for _ in 0..150 {
            value = Any::Array(vec![value].into());
        }
        remote
            .elements
            .insert(&mut remote.doc.transact_mut(), "deep", value);
        assert!(board
            .validated_apply(&remote.update(&[0]).unwrap())
            .is_err());
        assert_eq!(board.state_vector(), previous);
        let valid =
            json!({"id":"safe","type":"pen","color":"#123456","width":3,"points":[{"x":1,"y":2}]});
        board.validated_put("safe", &valid).unwrap();
        assert_eq!(board.elements(), json!({"safe": valid}));
    }

    #[test]
    fn board_errors_preserve_sources_and_are_thread_safe() {
        fn assert_error<T: std::error::Error + Send + Sync + 'static>() {}
        assert_error::<BoardError>();
        let error = Board::new(1).apply(&[255]).unwrap_err();
        assert!(std::error::Error::source(&error).is_some());
        assert_ne!(error.to_string(), "");
    }

    #[test]
    fn staged_updates_reject_bad_shapes_and_foreign_roots_without_mutation() {
        let valid =
            json!({"id":"safe","type":"pen","color":"#123456","width":3,"points":[{"x":1,"y":2}]});
        let mut board = Board::new(1);
        board.validated_put("safe", &valid).unwrap();
        let bad = Board::new(2);
        bad.put("broken", &json!({"id":"broken"})).unwrap();
        assert!(board.validated_apply(&bad.update(&[0]).unwrap()).is_err());
        assert_eq!(board.elements(), json!({"safe":valid}));
        let foreign = Doc::new();
        foreign
            .get_or_insert_map("foreign")
            .insert(&mut foreign.transact_mut(), "bad", 1);
        assert!(board
            .validated_apply(
                &foreign
                    .transact()
                    .encode_state_as_update_v1(&StateVector::default())
            )
            .is_err());
        assert!(board
            .validated_apply(&vec![0; 2 * 1024 * 1024 + 1])
            .is_err());
        assert_eq!(board.elements(), json!({"safe":valid}));
        board.validated_remove("safe").unwrap();
        assert_eq!(board.elements(), json!({}));
    }

    #[test]
    fn snapshot_initialization_is_atomic_history_free_and_compatible() {
        let fixtures: Value = serde_json::from_str(include_str!(
            "../../shared-protocol/fixtures/snapshots.json"
        ))
        .unwrap();
        for snapshot in fixtures["valid"].as_array().unwrap() {
            let mut board = Board::new(1);
            let name = snapshot["name"].as_str().unwrap();
            let elements = snapshot["elements"].as_array().unwrap();
            board.initialize_snapshot(name, elements).unwrap();
            assert_eq!(board.metadata().unwrap()["name"], name);
            assert!(!board.can_undo() && !board.can_redo());
            let mut peer = Board::new(2);
            peer.validated_apply(&board.update(&[0]).unwrap()).unwrap();
            assert_eq!(peer.try_elements().unwrap(), board.try_elements().unwrap());
            assert_eq!(peer.metadata().unwrap(), board.metadata().unwrap());
            let before = board.update(&[0]).unwrap();
            assert!(board
                .initialize_snapshot("Another board", elements)
                .is_err());
            assert_eq!(board.update(&[0]).unwrap(), before);
        }
        let element = fixtures["valid"][0]["elements"][0].clone();
        let mut invalid = element.clone();
        invalid["width"] = serde_json::json!(0);
        let mut board = Board::new(3);
        for elements in [
            vec![element.clone(), element.clone()],
            vec![invalid],
            vec![element.clone(); MAX_ELEMENTS + 1],
        ] {
            assert!(board.initialize_snapshot("Unchanged", &elements).is_err());
            assert_eq!(board.state_vector(), vec![0]);
            assert_eq!(board.metadata().unwrap(), serde_json::json!({}));
            assert!(!board.can_undo());
        }
        let elements: Vec<Value> = (0..MAX_ELEMENTS)
            .map(|index| {
                let mut next = element.clone();
                next["id"] = serde_json::json!(format!("element-{index}"));
                next
            })
            .collect();
        board.initialize_snapshot("Large Board", &elements).unwrap();
        assert_eq!(
            board.try_elements().unwrap().as_object().unwrap().len(),
            MAX_ELEMENTS
        );
        assert!(!board.can_undo());
    }

    #[test]
    fn snapshot_and_deletion_survive_duplicate_updates() {
        let a = Board::new(1);
        let b = Board::new(2);
        a.put(
            "stroke",
            &json!({"id": "stroke", "points": [{"x": 1.5, "y": 2}]}),
        )
        .unwrap();
        let snapshot = a.update(&[0]).unwrap();
        b.apply(&snapshot).unwrap();
        assert_eq!(a.elements(), b.elements());
        a.remove("stroke");
        b.apply(&a.update(&b.state_vector()).unwrap()).unwrap();
        b.apply(&snapshot).unwrap();
        assert_eq!(b.elements(), json!({}));
    }

    #[test]
    fn malformed_binary_is_rejected() {
        let board = Board::new(1);
        assert!(board.apply(&[255]).is_err());
        assert!(board.update(&[255]).is_err());
    }
}
