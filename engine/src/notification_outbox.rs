//! Native notifications through UnifiedPush (LelloStore is the expected distributor).
//!
//! SQLite triggers (migration 024) capture report/incident changes in the source transaction
//! into `store_push_outbox`, one row per subscription. The worker sends each row as a standard
//! RFC 8291 aes128gcm Web Push request signed with RFC 8292 VAPID to the subscription's endpoint.
use crate::alerts::web_push::{endpoint_allowed, signing_key};
use crate::store::{Result, Store};
use ::web_push::{
    ContentEncoding, PartialVapidSignatureBuilder, SubscriptionInfo, Urgency, WebPushMessageBuilder,
};
use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine as _};
use ring::digest;
use rusqlite::{params, OptionalExtension};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

/// Largest plaintext sent. The encrypted body adds 103 bytes (aes128gcm header, padding
/// delimiter and tag), well inside LelloStore's 4096-byte limit and web-push's 3052-byte cap.
pub const MAX_PAYLOAD: usize = 3000;
/// Retries before an undeliverable message is marked failed.
const MAX_ATTEMPTS: i64 = 12;
/// Subscriptions one account may hold (one per device and endpoint).
const MAX_SUBSCRIPTIONS: i64 = 32;

/// Private operator configuration, named by `TALIA_NATIVE_PUSH_FILE`.
#[derive(Clone, Debug, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Config {
    /// PEM P-256 VAPID private key. Its public key must be approved in LelloStore.
    pub private_key: String,
    /// VAPID `sub` claim: `mailto:` or an `https:` URL.
    pub subject: String,
    /// Exact HTTPS origins accepted for endpoints, such as `https://store.lelloman.com`.
    pub allowed_origins: Vec<String>,
}
impl Config {
    pub fn parse(bytes: &[u8]) -> Result<Self> {
        let c: Config =
            serde_json::from_slice(bytes).map_err(|_| "invalid native push configuration")?;
        if !(c.subject.starts_with("mailto:")
            || url::Url::parse(&c.subject).is_ok_and(|u| u.scheme() == "https"))
            || c.subject.len() > 512
        {
            return Err("invalid VAPID subject".into());
        }
        if c.allowed_origins.is_empty()
            || c.allowed_origins.len() > 32
            || c.allowed_origins.iter().any(|o| {
                !url::Url::parse(o).is_ok_and(|u| {
                    (u.scheme() == "https" || loopback(&u))
                        && u.origin().ascii_serialization() == *o
                })
            })
        {
            return Err("allowed_origins must list exact HTTPS origins".into());
        }
        Ok(c)
    }
    pub async fn key(&self) -> Result<PartialVapidSignatureBuilder> {
        signing_key(&self.private_key).await
    }
}
fn loopback(u: &url::Url) -> bool {
    u.scheme() == "http"
        && u.host_str().is_some_and(|h| {
            h.parse::<std::net::IpAddr>()
                .is_ok_and(|ip| ip.is_loopback())
        })
}
pub fn public_key(key: &PartialVapidSignatureBuilder) -> String {
    URL_SAFE_NO_PAD.encode(key.get_public_key())
}

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
pub struct Subscription {
    pub id: String,
    pub owner: String,
    /// Hash of the native session that enrolled it; delivery stops when the session ends.
    pub session: String,
    pub endpoint: String,
    pub p256dh: String,
    pub auth: String,
    /// VAPID public key the endpoint was registered with.
    pub vapid: String,
}
impl Subscription {
    /// Validates a device's UnifiedPush endpoint and Web Push keys.
    pub fn new(
        owner: &str,
        session: &str,
        args: &Value,
        vapid: &str,
        allowed: &[String],
    ) -> Result<Self> {
        let field = |name: &str| {
            args[name]
                .as_str()
                .filter(|v| !v.is_empty() && v.len() <= 2048)
                .ok_or_else(|| format!("invalid {name}"))
        };
        let endpoint = field("endpoint")?;
        let u = url::Url::parse(endpoint).map_err(|_| "invalid push endpoint")?;
        if !u.username().is_empty()
            || u.password().is_some()
            || u.fragment().is_some()
            || !(u.scheme() == "https" || loopback(&u))
        {
            return Err("invalid push endpoint".into());
        }
        if !endpoint_allowed(endpoint, allowed) {
            return Err("invalid push endpoint origin".into());
        }
        let (p256dh, auth) = (field("p256dh")?, field("auth")?);
        for (text, len) in [(p256dh, 65), (auth, 16)] {
            let bytes = URL_SAFE_NO_PAD
                .decode(text.trim_end_matches('='))
                .map_err(|_| "invalid push key")?;
            if bytes.len() != len || len == 65 && bytes[0] != 4 {
                return Err("invalid push key".into());
            }
        }
        Ok(Self {
            id: subscription_id(endpoint),
            owner: owner.into(),
            session: session.into(),
            endpoint: endpoint.into(),
            p256dh: p256dh.trim_end_matches('=').into(),
            auth: auth.trim_end_matches('=').into(),
            vapid: vapid.into(),
        })
    }
}
pub fn subscription_id(endpoint: &str) -> String {
    hex(digest::digest(&digest::SHA256, endpoint.as_bytes()).as_ref())
}
fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

/// One queued message, joined with its subscription.
#[derive(Clone, Debug)]
pub struct Pending {
    pub id: String,
    pub subscription: Subscription,
    pub body: Value,
    pub topic: Option<String>,
    pub urgency: String,
    pub ttl: i64,
    /// Creation time, Unix seconds.
    pub at: i64,
    pub attempts: i64,
}

impl Store {
    pub fn notification_subscriptions(&self) -> Result<Vec<Subscription>> {
        let mut q = self
            .conn
            .prepare(
                "SELECT id,owner,session,endpoint,p256dh,auth,vapid FROM store_push_subscriptions",
            )
            .map_err(|e| e.to_string())?;
        let rows = q
            .query_map([], subscription_row)
            .map_err(|e| e.to_string())?;
        rows.map(|r| r.map_err(|e| e.to_string())).collect()
    }
    pub fn notification_subscription(&self, id: &str) -> Result<Option<Subscription>> {
        self.conn
            .query_row(
                "SELECT id,owner,session,endpoint,p256dh,auth,vapid FROM store_push_subscriptions WHERE id=?",
                [id],
                subscription_row,
            )
            .optional()
            .map_err(|e| e.to_string())
    }
    /// Stores a subscription, replacing an earlier one of the same owner (endpoint change).
    pub fn notification_subscribe(
        &mut self,
        s: &Subscription,
        replaces: Option<&str>,
    ) -> Result<()> {
        let tx = self.conn.transaction().map_err(|e| e.to_string())?;
        let existing: Option<String> = tx
            .query_row(
                "SELECT owner FROM store_push_subscriptions WHERE id=?",
                [&s.id],
                |r| r.get(0),
            )
            .optional()
            .map_err(|e| e.to_string())?;
        if existing.is_some_and(|o| o != s.owner) {
            return Err("forbidden".into());
        }
        if let Some(old) = replaces.filter(|old| *old != s.id) {
            tx.execute(
                "DELETE FROM store_push_subscriptions WHERE id=? AND owner=?",
                params![old, s.owner],
            )
            .map_err(|e| e.to_string())?;
        }
        let count: i64 = tx
            .query_row(
                "SELECT count(*) FROM store_push_subscriptions WHERE owner=? AND id<>?",
                params![s.owner, s.id],
                |r| r.get(0),
            )
            .map_err(|e| e.to_string())?;
        if count >= MAX_SUBSCRIPTIONS {
            return Err("too many notification devices".into());
        }
        tx.execute(
            "INSERT INTO store_push_subscriptions(id,owner,session,endpoint,p256dh,auth,vapid,created) VALUES(?,?,?,?,?,?,?,unixepoch())
             ON CONFLICT(id) DO UPDATE SET session=excluded.session,p256dh=excluded.p256dh,auth=excluded.auth,vapid=excluded.vapid",
            params![s.id, s.owner, s.session, s.endpoint, s.p256dh, s.auth, s.vapid],
        )
        .map_err(|e| e.to_string())?;
        tx.commit().map_err(|e| e.to_string())
    }
    /// Removes a subscription and, through the foreign key, its queued messages.
    pub fn notification_forget(&self, id: &str) -> Result<()> {
        self.conn
            .execute("DELETE FROM store_push_subscriptions WHERE id=?", [id])
            .map_err(|e| e.to_string())?;
        Ok(())
    }
    /// Due messages, oldest first. `now` is Unix seconds.
    pub fn notification_pending(&self, now: i64) -> Result<Vec<Pending>> {
        let mut q = self
            .conn
            .prepare(
                "SELECT o.id,o.body,o.topic,o.urgency,o.ttl,o.at,o.attempts,
                        s.id,s.owner,s.session,s.endpoint,s.p256dh,s.auth,s.vapid
                 FROM store_push_outbox o JOIN store_push_subscriptions s ON s.id=o.subscription_id
                 WHERE o.status='pending' AND o.next_at<=? ORDER BY o.next_at,o.at,o.id LIMIT 32",
            )
            .map_err(|e| e.to_string())?;
        let rows = q
            .query_map([now], |r| {
                Ok((
                    r.get::<_, String>(0)?,
                    r.get::<_, String>(1)?,
                    r.get(2)?,
                    r.get(3)?,
                    r.get(4)?,
                    r.get(5)?,
                    r.get(6)?,
                    Subscription {
                        id: r.get(7)?,
                        owner: r.get(8)?,
                        session: r.get(9)?,
                        endpoint: r.get(10)?,
                        p256dh: r.get(11)?,
                        auth: r.get(12)?,
                        vapid: r.get(13)?,
                    },
                ))
            })
            .map_err(|e| e.to_string())?;
        rows.map(|r| {
            let (id, body, topic, urgency, ttl, at, attempts, subscription) =
                r.map_err(|e| e.to_string())?;
            Ok(Pending {
                id,
                subscription,
                body: serde_json::from_str(&body).map_err(|e| e.to_string())?,
                topic,
                urgency,
                ttl,
                at,
                attempts,
            })
        })
        .collect()
    }
    /// Records a final outcome and erases the message content.
    pub fn notification_result(&self, id: &str, status: &str) -> Result<()> {
        self.conn
            .execute(
                "UPDATE store_push_outbox SET status=?,body='{}' WHERE id=?",
                params![status, id],
            )
            .map_err(|e| e.to_string())?;
        Ok(())
    }
    /// Schedules another attempt, or fails the message once retries are exhausted.
    pub fn notification_retry(&self, id: &str, now: i64, after: Option<i64>) -> Result<()> {
        let Some(attempts): Option<i64> = self
            .conn
            .query_row(
                "UPDATE store_push_outbox SET attempts=attempts+1 WHERE id=? RETURNING attempts",
                [id],
                |r| r.get(0),
            )
            .optional()
            .map_err(|e| e.to_string())?
        else {
            return Ok(());
        };
        if attempts >= MAX_ATTEMPTS {
            return self.notification_result(id, "failed");
        }
        let backoff = after.unwrap_or(5 << attempts.min(10)).clamp(1, 3600);
        self.conn
            .execute(
                "UPDATE store_push_outbox SET next_at=? WHERE id=?",
                params![now + backoff, id],
            )
            .map_err(|e| e.to_string())?;
        Ok(())
    }
    /// Applies a delivery outcome: 404/410 forget the subscription with its queue.
    pub fn notification_finish(&self, item: &Pending, outcome: Delivery, now: i64) -> Result<()> {
        match outcome {
            Delivery::Sent => self.notification_result(&item.id, "sent"),
            Delivery::Gone => self.notification_forget(&item.subscription.id),
            Delivery::Retry(after) => self.notification_retry(&item.id, now, after),
            Delivery::Failed(error) if error == "expired" => {
                self.notification_result(&item.id, "expired")
            }
            Delivery::Failed(error) => {
                // Never log endpoints: they are delivery capabilities.
                eprintln!("Native notification failed: {error}");
                self.notification_result(&item.id, "failed")
            }
        }
    }
    pub fn notification_prune(&self, now: i64) -> Result<()> {
        self.conn
            .execute(
                "DELETE FROM store_push_outbox WHERE status<>'pending' AND at<?",
                [now - 2_592_000],
            )
            .map_err(|e| e.to_string())?;
        Ok(())
    }
}
fn subscription_row(r: &rusqlite::Row) -> rusqlite::Result<Subscription> {
    Ok(Subscription {
        id: r.get(0)?,
        owner: r.get(1)?,
        session: r.get(2)?,
        endpoint: r.get(3)?,
        p256dh: r.get(4)?,
        auth: r.get(5)?,
        vapid: r.get(6)?,
    })
}

/// Serializes a message for the device, shortening the summary to stay within [MAX_PAYLOAD].
pub fn payload(body: &Value) -> Vec<u8> {
    let mut body = body.clone();
    let mut bytes = body.to_string().into_bytes();
    while bytes.len() > MAX_PAYLOAD {
        let Some(summary) = body["payload"]["summary"]
            .as_str()
            .filter(|s| !s.is_empty())
        else {
            // Nothing left to shorten: send the identity only; the app opens the details.
            body["payload"]["title"] = json!("Talìa");
            body["payload"]["summary"] = json!("");
            return body.to_string().into_bytes();
        };
        let excess = bytes.len() - MAX_PAYLOAD;
        let mut keep = summary.len().saturating_sub(excess + 3);
        while !summary.is_char_boundary(keep) {
            keep -= 1;
        }
        body["payload"]["summary"] = json!(format!("{}…", &summary[..keep]));
        bytes = body.to_string().into_bytes();
    }
    bytes
}
/// RFC 8030 `Topic`: at most 32 base64url characters, derived from the replacement key.
pub fn topic(key: &str) -> String {
    URL_SAFE_NO_PAD.encode(digest::digest(&digest::SHA256, key.as_bytes()).as_ref())[..32].into()
}

#[derive(Debug, PartialEq)]
pub enum Delivery {
    Sent,
    /// 404/410: the endpoint no longer exists; forget the subscription.
    Gone,
    /// Temporary rejection or transport failure; retry after the given seconds, if any.
    Retry(Option<i64>),
    Failed(String),
}

/// Encrypts, signs and posts one message. Never follows redirects.
pub async fn deliver(
    client: &reqwest::Client,
    config: &Config,
    key: &PartialVapidSignatureBuilder,
    item: &Pending,
    now: i64,
) -> Delivery {
    let s = &item.subscription;
    if !endpoint_allowed(&s.endpoint, &config.allowed_origins) {
        return Delivery::Failed("push endpoint origin is not allowed".into());
    }
    let remaining = item.at + item.ttl - now;
    if remaining <= 0 {
        return Delivery::Failed("expired".into());
    }
    let info = SubscriptionInfo::new(s.endpoint.as_str(), s.p256dh.as_str(), s.auth.as_str());
    let mut signature = key.clone().add_sub_info(&info);
    signature.add_claim("sub", config.subject.as_str());
    let Ok(signature) = signature.build() else {
        return Delivery::Failed("VAPID signing failed".into());
    };
    let content = payload(&item.body);
    let mut builder = WebPushMessageBuilder::new(&info);
    builder.set_payload(ContentEncoding::Aes128Gcm, &content);
    builder.set_vapid_signature(signature);
    builder.set_ttl(remaining.min(u32::MAX as i64) as u32);
    builder.set_urgency(match item.urgency.as_str() {
        "high" => Urgency::High,
        "low" => Urgency::Low,
        "very-low" => Urgency::VeryLow,
        _ => Urgency::Normal,
    });
    if let Some(t) = &item.topic {
        builder.set_topic(topic(t));
    }
    let Ok(message) = builder.build() else {
        return Delivery::Failed("push encryption failed".into());
    };
    let request = ::web_push::request_builder::build_request::<Vec<u8>>(message);
    let mut send = client.post(request.uri().to_string());
    for (k, v) in request.headers() {
        send = send.header(k.as_str(), v.as_bytes());
    }
    let response = match send.body(request.into_body()).send().await {
        Ok(r) => r,
        Err(_) => return Delivery::Retry(None),
    };
    match response.status().as_u16() {
        200..=202 => Delivery::Sent,
        404 | 410 => Delivery::Gone,
        429 | 500..=599 => Delivery::Retry(
            response
                .headers()
                .get("retry-after")
                .and_then(|v| v.to_str().ok())
                .and_then(|v| v.parse::<i64>().ok()),
        ),
        status => Delivery::Failed(format!("push service status {status}")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use wiremock::matchers::{header, method, path as route};
    use wiremock::{Mock, MockServer, ResponseTemplate};

    fn subscription(owner: &str, endpoint: &str) -> Subscription {
        Subscription {
            id: subscription_id(endpoint),
            owner: owner.into(),
            session: "session".into(),
            endpoint: endpoint.into(),
            p256dh: URL_SAFE_NO_PAD.encode([4u8; 65]),
            auth: URL_SAFE_NO_PAD.encode([0u8; 16]),
            vapid: "key".into(),
        }
    }
    fn now() -> i64 {
        chrono::Utc::now().timestamp()
    }

    #[test]
    fn source_transaction_and_outbox_commit_together() {
        let mut store = Store::open(":memory:").unwrap();
        let sub = subscription("issuer#alice", "https://store.example/push/a");
        store.notification_subscribe(&sub, None).unwrap();
        let alert = json!({"key":"host","occurrence":1,"revision":1,"active":true,"severity":"critical","stage":"firing","message":"Host unavailable"});
        store.conn.execute_batch("SAVEPOINT test_change").unwrap();
        store
            .conn
            .execute(
                "INSERT INTO alert_entities VALUES('alert','host',?)",
                [alert.to_string()],
            )
            .unwrap();
        assert_eq!(store.notification_pending(now()).unwrap().len(), 1);
        store
            .conn
            .execute_batch("ROLLBACK TO test_change;RELEASE test_change")
            .unwrap();
        assert!(store.notification_pending(now()).unwrap().is_empty());
        store
            .conn
            .execute(
                "INSERT INTO alert_entities VALUES('alert','host',?)",
                [alert.to_string()],
            )
            .unwrap();
        let first = store.notification_pending(now()).unwrap().remove(0);
        assert_eq!(first.urgency, "high");
        assert_eq!(first.topic.as_deref(), Some("incident:host"));
        assert_eq!(first.body["type"], "incident.state");
        assert_eq!(first.body["payload"]["active"], true);
        let mut recovery = alert.clone();
        recovery["active"] = json!(false);
        recovery["revision"] = json!(2);
        store
            .conn
            .execute(
                "UPDATE alert_entities SET body=? WHERE id='host'",
                [recovery.to_string()],
            )
            .unwrap();
        // The newer incident state replaces the one still queued for the same subscription.
        let events = store.notification_pending(now()).unwrap();
        assert_eq!(events.len(), 1);
        assert_eq!(events[0].body["payload"]["revision"], 2);
        assert_eq!(events[0].body["payload"]["active"], false);
        // Repeating a source write cannot duplicate a notification.
        store
            .conn
            .execute(
                "UPDATE alert_entities SET body=? WHERE id='host'",
                [recovery.to_string()],
            )
            .unwrap();
        assert_eq!(store.notification_pending(now()).unwrap().len(), 1);
        store.notification_forget(&sub.id).unwrap();
        assert!(store.notification_pending(now()).unwrap().is_empty());
    }

    #[test]
    fn report_previews_do_not_publish_and_severity_is_not_execution_status() {
        let mut store = Store::open(":memory:").unwrap();
        store
            .notification_subscribe(
                &subscription("issuer#alice", "https://store.example/push/a"),
                None,
            )
            .unwrap();
        let mut report = json!({"send":false,"definition":{"id":"daily"},"content":{"severity":"warning","subject":"Daily report","summary":"One host needs attention"}});
        store
            .conn
            .execute(
                "INSERT INTO report_runs VALUES('preview','daily','completed',0,?)",
                [report.to_string()],
            )
            .unwrap();
        assert!(store.notification_pending(now()).unwrap().is_empty());
        report["send"] = json!(true);
        store
            .conn
            .execute(
                "INSERT INTO report_runs VALUES('real','daily','running',0,?)",
                [report.to_string()],
            )
            .unwrap();
        store
            .conn
            .execute(
                "UPDATE report_runs SET status='completed' WHERE id='real'",
                [],
            )
            .unwrap();
        let events = store.notification_pending(now()).unwrap();
        assert_eq!(events.len(), 1);
        assert_eq!(events[0].urgency, "normal");
        assert_eq!(events[0].topic, None);
        assert_eq!(events[0].body["payload"]["severity"], "warning");
        assert_eq!(events[0].body["payload"]["status"], "completed");
        assert_eq!(events[0].body["payload"]["run_id"], "real");
        store
            .conn
            .execute(
                "UPDATE report_runs SET status='completed' WHERE id='real'",
                [],
            )
            .unwrap();
        assert_eq!(store.notification_pending(now()).unwrap().len(), 1);
    }

    #[test]
    fn subscriptions_are_validated_owned_and_replaced() {
        let allowed = vec!["https://store.example".to_string()];
        let keys = json!({"p256dh":URL_SAFE_NO_PAD.encode([4u8;65]),"auth":URL_SAFE_NO_PAD.encode([1u8;16])});
        let args = |endpoint: &str| {
            let mut a = keys.clone();
            a["endpoint"] = json!(endpoint);
            a
        };
        let sub = Subscription::new(
            "alice",
            "s",
            &args("https://store.example/push/1"),
            "k",
            &allowed,
        )
        .unwrap();
        assert_eq!(sub.id, subscription_id("https://store.example/push/1"));
        // Only configured distributor origins, never a browser push service by default.
        for endpoint in [
            "https://fcm.googleapis.com/push/1",
            "http://store.example/push/1",
            "https://user@store.example/push/1",
            "not a url",
        ] {
            assert!(Subscription::new("alice", "s", &args(endpoint), "k", &allowed).is_err());
        }
        let mut bad = args("https://store.example/push/1");
        bad["auth"] = json!(URL_SAFE_NO_PAD.encode([1u8; 15]));
        assert!(Subscription::new("alice", "s", &bad, "k", &allowed).is_err());

        let mut store = Store::open(":memory:").unwrap();
        store.notification_subscribe(&sub, None).unwrap();
        let mut stolen = sub.clone();
        stolen.owner = "mallory".into();
        assert_eq!(
            store.notification_subscribe(&stolen, None),
            Err("forbidden".into())
        );
        let moved = Subscription::new(
            "alice",
            "s",
            &args("https://store.example/push/2"),
            "k",
            &allowed,
        )
        .unwrap();
        // Another owner cannot remove alice's subscription through `replaces`.
        let other = Subscription::new(
            "bob",
            "s",
            &args("https://store.example/push/3"),
            "k",
            &allowed,
        )
        .unwrap();
        store.notification_subscribe(&other, Some(&sub.id)).unwrap();
        assert!(store.notification_subscription(&sub.id).unwrap().is_some());
        store.notification_subscribe(&moved, Some(&sub.id)).unwrap();
        assert!(store.notification_subscription(&sub.id).unwrap().is_none());
        assert_eq!(
            store.notification_subscription(&moved.id).unwrap(),
            Some(moved)
        );
    }

    #[test]
    fn payloads_stay_within_the_limit_on_character_boundaries() {
        let body = json!({"v":1,"type":"report.completed","payload":{"run_id":"r","title":"T","summary":"è".repeat(4000)}});
        let bytes = payload(&body);
        assert!(bytes.len() <= MAX_PAYLOAD);
        let parsed: Value = serde_json::from_slice(&bytes).unwrap();
        assert!(parsed["payload"]["summary"]
            .as_str()
            .unwrap()
            .ends_with('…'));
        assert_eq!(parsed["payload"]["run_id"], "r");
        let small = json!({"payload":{"summary":"ok"}});
        assert_eq!(payload(&small), small.to_string().into_bytes());
        assert_eq!(topic("incident:host").len(), 32);
        assert!(topic("incident:a b/c")
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_'));
    }

    async fn vapid_key() -> (Config, PartialVapidSignatureBuilder, std::path::PathBuf) {
        let path = std::env::temp_dir().join(format!(
            "talia-native-vapid-{}-{}.pem",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let output = std::process::Command::new("openssl")
            .args(["ecparam", "-name", "prime256v1", "-genkey", "-noout"])
            .output()
            .unwrap();
        assert!(output.status.success());
        std::fs::write(&path, output.stdout).unwrap();
        let config = Config {
            private_key: path.to_str().unwrap().into(),
            subject: "mailto:operator@example.test".into(),
            allowed_origins: vec![],
        };
        let key = config.key().await.unwrap();
        (config, key, path)
    }

    #[tokio::test]
    async fn stored_subscription_gets_encrypted_vapid_signed_push_and_410_forgets_it() {
        let server = MockServer::start().await;
        let (mut config, key, key_path) = vapid_key().await;
        config.allowed_origins = vec![server.uri()];
        let (device, auth) = ece::generate_keypair_and_auth_secret().unwrap();
        let endpoint = format!("{}/api/push/v1/send/secret", server.uri());
        let args = json!({"endpoint":endpoint,"p256dh":URL_SAFE_NO_PAD.encode(device.pub_as_raw().unwrap()),"auth":URL_SAFE_NO_PAD.encode(auth)});
        let sub = Subscription::new(
            "alice",
            "s",
            &args,
            &public_key(&key),
            &config.allowed_origins,
        )
        .unwrap();
        let mut store = Store::open(":memory:").unwrap();
        store.notification_subscribe(&sub, None).unwrap();
        let alert = json!({"key":"host","occurrence":1,"revision":1,"active":true,"severity":"critical","stage":"firing","message":"Host unavailable"});
        store
            .conn
            .execute(
                "INSERT INTO alert_entities VALUES('alert','host',?)",
                [alert.to_string()],
            )
            .unwrap();
        let client = reqwest::Client::builder()
            .redirect(reqwest::redirect::Policy::none())
            .build()
            .unwrap();
        Mock::given(method("POST"))
            .and(route("/api/push/v1/send/secret"))
            .and(header("content-encoding", "aes128gcm"))
            .respond_with(ResponseTemplate::new(201))
            .expect(1)
            .mount(&server)
            .await;
        let item = store.notification_pending(now()).unwrap().remove(0);
        assert_eq!(
            deliver(&client, &config, &key, &item, now()).await,
            Delivery::Sent
        );
        let request = server.received_requests().await.unwrap().remove(0);
        let ttl: i64 = request.headers["ttl"].to_str().unwrap().parse().unwrap();
        assert!(ttl > 0 && ttl <= 86_400);
        assert_eq!(request.headers["urgency"], "high");
        assert_eq!(
            request.headers["topic"].to_str().unwrap(),
            topic("incident:host")
        );
        assert!(request.body.len() <= 4096);
        // VAPID: `vapid t=<JWT>, k=<public key>` with the endpoint origin as audience.
        let authorization = request.headers["authorization"].to_str().unwrap();
        let (token, k) = authorization
            .strip_prefix("vapid t=")
            .unwrap()
            .split_once(", k=")
            .unwrap();
        assert_eq!(k, public_key(&key));
        let claims: Value = serde_json::from_slice(
            &URL_SAFE_NO_PAD
                .decode(token.split('.').nth(1).unwrap())
                .unwrap(),
        )
        .unwrap();
        // web-push derives the audience from scheme and host; LelloStore uses the default port.
        let origin = url::Url::parse(&server.uri()).unwrap();
        assert_eq!(
            claims["aud"],
            format!("{}://{}", origin.scheme(), origin.host_str().unwrap())
        );
        assert_eq!(claims["sub"], "mailto:operator@example.test");
        let raw_key = URL_SAFE_NO_PAD.decode(k).unwrap();
        let signing = token.rsplitn(2, '.').collect::<Vec<_>>();
        ring::signature::UnparsedPublicKey::new(&ring::signature::ECDSA_P256_SHA256_FIXED, raw_key)
            .verify(
                signing[1].as_bytes(),
                &URL_SAFE_NO_PAD.decode(signing[0]).unwrap(),
            )
            .unwrap();
        let plaintext =
            ece::decrypt(&device.raw_components().unwrap(), &auth, &request.body).unwrap();
        let message: Value = serde_json::from_slice(&plaintext).unwrap();
        assert_eq!(message["type"], "incident.state");
        assert_eq!(message["payload"]["key"], "host");
        assert_eq!(message["payload"]["summary"], "Host unavailable");
        server.verify().await;

        for (status, expected) in [
            (429, Delivery::Retry(Some(7))),
            (503, Delivery::Retry(Some(7))),
            (404, Delivery::Gone),
            (410, Delivery::Gone),
            (403, Delivery::Failed("push service status 403".into())),
        ] {
            server.reset().await;
            Mock::given(method("POST"))
                .respond_with(ResponseTemplate::new(status).insert_header("retry-after", "7"))
                .mount(&server)
                .await;
            assert_eq!(
                deliver(&client, &config, &key, &item, now()).await,
                expected
            );
        }
        // An expired message is never sent; an endpoint outside the configured origins neither.
        assert_eq!(
            deliver(&client, &config, &key, &item, item.at + item.ttl).await,
            Delivery::Failed("expired".into())
        );
        let mut elsewhere = config.clone();
        elsewhere.allowed_origins = vec!["https://store.example".into()];
        assert!(matches!(
            deliver(&client, &elsewhere, &key, &item, now()).await,
            Delivery::Failed(_)
        ));
        // 410 forgets the subscription and its queued messages.
        server.reset().await;
        Mock::given(method("POST"))
            .respond_with(ResponseTemplate::new(410))
            .mount(&server)
            .await;
        let outcome = deliver(&client, &config, &key, &item, now()).await;
        store.notification_finish(&item, outcome, now()).unwrap();
        assert!(store.notification_subscription(&sub.id).unwrap().is_none());
        assert!(store.notification_pending(now()).unwrap().is_empty());
        std::fs::remove_file(key_path).unwrap();
    }

    #[test]
    fn migration_drops_the_old_broker_state() {
        let dir = std::env::temp_dir().join(format!(
            "talia-push-migration-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        std::fs::create_dir_all(&dir).unwrap();
        let db = dir.join("engine.db");
        let s = Store::open(&db).unwrap();
        s.conn
            .execute_batch(
                "DROP TRIGGER store_push_capacity; DROP TRIGGER store_push_report_insert; DROP TRIGGER store_push_report_update;
                 DROP TRIGGER store_push_incident_insert; DROP TRIGGER store_push_incident_update;
                 DROP TABLE store_push_outbox; DROP TABLE store_push_subscriptions;",
            )
            .unwrap();
        s.conn
            .execute_batch(include_str!("../migrations/019_store_notifications.sql"))
            .unwrap();
        s.conn
            .execute_batch(
                "INSERT INTO store_push_subscriptions VALUES('old','issuer#alice','alice','session','com.lelloman.talia');
                 INSERT INTO store_push_outbox(id,subscription_id,body,at) VALUES('m','old','{}',0);
                 PRAGMA user_version=23;",
            )
            .unwrap();
        drop(s);
        let mut s = Store::open(&db).unwrap();
        assert!(s.notification_subscriptions().unwrap().is_empty());
        assert!(s.notification_pending(now()).unwrap().is_empty());
        s.notification_subscribe(&subscription("alice", "https://store.example/push/a"), None)
            .unwrap();
        assert_eq!(s.notification_subscriptions().unwrap().len(), 1);
        drop(s);
        std::fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn retries_back_off_and_give_up() {
        let mut store = Store::open(":memory:").unwrap();
        store
            .notification_subscribe(&subscription("alice", "https://store.example/push/a"), None)
            .unwrap();
        let report = json!({"send":true,"definition":{"id":"daily"},"content":{"subject":"Daily"}});
        store
            .conn
            .execute(
                "INSERT INTO report_runs VALUES('r','daily','completed',0,?)",
                [report.to_string()],
            )
            .unwrap();
        let t = now();
        let id = store.notification_pending(t).unwrap().remove(0).id;
        store.notification_retry(&id, t, None).unwrap();
        assert!(store.notification_pending(t).unwrap().is_empty());
        assert_eq!(store.notification_pending(t + 10).unwrap().len(), 1);
        for _ in 0..MAX_ATTEMPTS {
            store.notification_retry(&id, t, Some(1)).unwrap();
        }
        assert!(store.notification_pending(t + 100_000).unwrap().is_empty());
        let status: String = store
            .conn
            .query_row(
                "SELECT status FROM store_push_outbox WHERE id=?",
                [&id],
                |r| r.get(0),
            )
            .unwrap();
        assert_eq!(status, "failed");
    }
}
