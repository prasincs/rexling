//! A retained terminal owns its socket. The monitor can borrow only its inbound event stream.
use serde_json::Value;
use std::{
    collections::HashMap,
    sync::{Arc, Mutex, OnceLock, Weak},
};
use tokio::sync::{broadcast, watch};

type Events = broadcast::Sender<Value>;
type Slot = watch::Sender<Option<Events>>;
type Hosts = HashMap<(String, String), Weak<Slot>>;

fn slot(host: &str, endpoint: &str) -> Arc<Slot> {
    static HOSTS: OnceLock<Mutex<Hosts>> = OnceLock::new();
    let mut hosts = HOSTS.get_or_init(Mutex::default).lock().unwrap();
    hosts.retain(|_, slot| slot.strong_count() != 0);
    let key = (host.to_owned(), endpoint.to_owned());
    if let Some(slot) = hosts.get(&key).and_then(Weak::upgrade) {
        return slot;
    }
    let slot = Arc::new(watch::channel(None).0);
    hosts.insert(key, Arc::downgrade(&slot));
    slot
}

pub struct Publisher {
    slot: Arc<Slot>,
    events: Events,
}

impl Publisher {
    pub fn new(host: &str, endpoint: &str) -> Self {
        let slot = slot(host, endpoint);
        let events = broadcast::channel(256).0;
        slot.send_replace(Some(events.clone()));
        Self { slot, events }
    }

    pub fn forward(&self, event: Value) {
        if matches!(event["payload"]["type"].as_str(), Some("session_event" | "session_created" | "session_destroyed" | "session_changed")) {
            let _ = self.events.send(event);
        }
    }
}

impl Drop for Publisher {
    fn drop(&mut self) {
        self.slot.send_if_modified(|current| {
            if current.as_ref().is_some_and(|s| s.same_channel(&self.events)) {
                *current = None;
                true
            } else {
                false
            }
        });
    }
}

pub struct Subscription {
    _slot: Arc<Slot>,
    changes: watch::Receiver<Option<Events>>,
}

impl Subscription {
    pub fn new(host: &str, endpoint: &str) -> Self {
        let slot = slot(host, endpoint);
        let mut changes = slot.subscribe();
        if changes.borrow().is_some() { changes.mark_changed(); }
        Self { _slot: slot, changes }
    }

    pub async fn changed(&mut self) -> Option<broadcast::Receiver<Value>> {
        self.changes.changed().await.expect("subscription owns slot");
        self.changes.borrow_and_update().as_ref().map(Events::subscribe)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[tokio::test]
    async fn only_the_matching_host_and_endpoint_receive_retained_events() {
        let first = Publisher::new("host-a", "endpoint-a");
        let mut matching = Subscription::new("host-a", "endpoint-a");
        let mut other = Subscription::new("host-b", "endpoint-a");
        let mut moved = Subscription::new("host-a", "endpoint-b");
        let mut events = matching.changed().await.unwrap();
        let event = json!({"payload":{"type":"session_event"}});
        first.forward(event.clone());
        assert_eq!(events.recv().await.unwrap(), event);
        assert!(!other.changes.has_changed().unwrap());
        assert!(!moved.changes.has_changed().unwrap());

        let second = Publisher::new("host-a", "endpoint-a");
        let mut events = matching.changed().await.unwrap();
        drop(first);
        assert!(!matching.changes.has_changed().unwrap());
        second.forward(event.clone());
        assert_eq!(events.recv().await.unwrap(), event);
        drop(second);
        assert!(matching.changed().await.is_none());
        assert!(other.changes.borrow_and_update().is_none());
        assert!(moved.changes.borrow_and_update().is_none());
    }
}
