//! Native notification enrollment and UnifiedPush (Web Push) delivery.
//!
//! Android registers with a UnifiedPush distributor (LelloStore) using this engine's VAPID
//! public key and sends the endpoint plus its `p256dh`/`auth` keys through authenticated
//! `/native/notifications`. Delivery is standard RFC 8291/8292 Web Push; see
//! `talia_engine::notification_outbox`.
use crate::{deployment::Deployment, *};
use talia_engine::notification_outbox::{self as outbox, Config, Delivery, Subscription};
#[derive(Clone)]
pub struct Worker {
    engine: Engine,
    deployment: Deployment,
    config: Rc<Config>,
    client: reqwest::Client,
    renewed: Rc<Cell<i64>>,
}
impl Worker {
    pub async fn load(engine: Engine, deployment: Option<Deployment>) -> Result<Option<Self>> {
        if std::env::var_os("TALIA_STORE_NOTIFICATIONS_FILE").is_some() {
            eprintln!("TALIA_STORE_NOTIFICATIONS_FILE is obsolete and ignored: LelloStore's custom push API was replaced by UnifiedPush; configure TALIA_NATIVE_PUSH_FILE");
        }
        let Some(path) = std::env::var_os("TALIA_NATIVE_PUSH_FILE") else {
            return Ok(None);
        };
        let config = Config::parse(
            &std::fs::read(&path).map_err(|_| "native push configuration unavailable")?,
        )?;
        config.key().await?;
        Ok(Some(Self {
            engine,
            deployment: deployment.ok_or("notifications require OIDC")?,
            config: Rc::new(config),
            client: reqwest::Client::builder()
                .timeout(Duration::from_secs(10))
                .redirect(reqwest::redirect::Policy::none())
                .build()
                .map_err(|e| e.to_string())?,
            renewed: Rc::new(Cell::new(0)),
        }))
    }
    fn admin(&self, owner: &str) -> Result<()> {
        match self.engine.store.borrow().user_admin(owner) {
            Ok(true) => Ok(()),
            _ => Err("forbidden".into()),
        }
    }
    /// The VAPID public key devices register with, and whether a device's subscription is live.
    pub async fn config(&self, owner: &str, args: &Value) -> Result<Value> {
        self.admin(owner)?;
        let vapid = outbox::public_key(&self.config.key().await?);
        let active = match args["subscription_id"].as_str() {
            Some(id) => self
                .engine
                .store
                .borrow()
                .notification_subscription(id)?
                .is_some_and(|s| s.owner == owner && s.vapid == vapid),
            None => false,
        };
        Ok(json!({"vapid":vapid,"active":active}))
    }
    pub async fn enroll(&self, owner: &str, session: &str, args: &Value) -> Result<Value> {
        self.admin(owner)?;
        let identity = self
            .deployment
            .identity_id(session)
            .await
            .map_err(|_| "unauthenticated")?;
        if identity.subject != owner {
            return Err("forbidden".into());
        }
        let vapid = outbox::public_key(&self.config.key().await?);
        let subscription =
            Subscription::new(owner, session, args, &vapid, &self.config.allowed_origins)?;
        self.admin(owner)?;
        self.engine
            .store
            .borrow_mut()
            .notification_subscribe(&subscription, args["replaces"].as_str())?;
        Ok(json!({"subscription_id":subscription.id}))
    }
    pub async fn disable(&self, owner: &str, args: &Value) -> Result<Value> {
        let id = args["subscription_id"]
            .as_str()
            .ok_or("invalid subscription")?;
        let store = self.engine.store.borrow();
        match store.notification_subscription(id)? {
            Some(s) if s.owner != owner => return Err("forbidden".into()),
            Some(_) => store.notification_forget(id)?,
            None => {}
        }
        Ok(json!({"ok":true}))
    }
    pub async fn tick(&self) -> Result<()> {
        let now = self.engine.now();
        // Subscriptions live only as long as the enrolling session and administrator access.
        if now - self.renewed.get() >= 120000 {
            let subscriptions = self.engine.store.borrow().notification_subscriptions()?;
            for s in subscriptions {
                let identity = self.deployment.identity_id(&s.session).await;
                let permitted = self
                    .engine
                    .store
                    .borrow()
                    .user_admin(&s.owner)
                    .unwrap_or(false);
                match identity {
                    Ok(id) if permitted && id.subject == s.owner => {}
                    Err(axum::http::StatusCode::SERVICE_UNAVAILABLE) => {
                        return Err("recipient authorization unavailable".into())
                    }
                    _ => self.engine.store.borrow().notification_forget(&s.id)?,
                }
            }
            self.renewed.set(now);
        }
        let key = self.config.key().await?;
        let vapid = outbox::public_key(&key);
        let seconds = chrono::Utc::now().timestamp();
        let pending = self.engine.store.borrow().notification_pending(seconds)?;
        let mut forgotten = std::collections::HashSet::new();
        for item in pending {
            if forgotten.contains(&item.subscription.id) {
                continue;
            }
            // An endpoint is bound to the key it was registered with; the app registers again.
            if item.subscription.vapid != vapid {
                forgotten.insert(item.subscription.id.clone());
                self.engine
                    .store
                    .borrow()
                    .notification_forget(&item.subscription.id)?;
                continue;
            }
            let outcome = outbox::deliver(&self.client, &self.config, &key, &item, seconds).await;
            if outcome == Delivery::Gone {
                forgotten.insert(item.subscription.id.clone());
            }
            self.engine
                .store
                .borrow()
                .notification_finish(&item, outcome, seconds)?;
        }
        self.engine.store.borrow().notification_prune(seconds)?;
        Ok(())
    }
}
