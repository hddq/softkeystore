//! Package name <-> uid, from the package manager's packages.list.

use std::collections::{BTreeMap, BTreeSet};

use rusqlite::Connection;

const PACKAGES_LIST: &str = "/data/system/packages.list";
const PER_USER_RANGE: u32 = 100_000;

pub struct Packages {
    /// package -> app id
    by_name: BTreeMap<String, u32>,
}

pub fn load() -> Result<Packages, String> {
    let text = std::fs::read_to_string(PACKAGES_LIST).map_err(|e| format!("{PACKAGES_LIST}: {e}"))?;
    let mut by_name = BTreeMap::new();
    for line in text.lines() {
        let mut f = line.split_whitespace();
        if let (Some(name), Some(uid)) = (f.next(), f.next().and_then(|u| u.parse::<u32>().ok())) {
            by_name.insert(name.to_string(), uid % PER_USER_RANGE);
        }
    }
    Ok(Packages { by_name })
}

impl Packages {
    pub fn uid(&self, package: &str, user: u32) -> Result<u32, String> {
        let app_id = self.by_name.get(package).ok_or_else(|| format!("{package}: not installed"))?;
        Ok(user * PER_USER_RANGE + app_id)
    }

    /// Installed packages that have keys of the given user, sorted. Packages
    /// sharing a uid are listed by their first name.
    pub fn with_keys(&self, db: &Connection, user: u32) -> Result<Vec<String>, String> {
        let mut st = db
            .prepare("SELECT DISTINCT namespace FROM keyentry WHERE domain = 0 AND state = 1")
            .map_err(|e| e.to_string())?;
        let uids: BTreeSet<u32> = st
            .query_map([], |r| r.get::<_, i64>(0))
            .map_err(|e| e.to_string())?
            .filter_map(|r| r.ok())
            .filter_map(|n| u32::try_from(n).ok())
            .collect();
        let mut seen = BTreeSet::new();
        let mut out = Vec::new();
        for (name, app_id) in &self.by_name {
            let uid = user * PER_USER_RANGE + app_id;
            // App uids only: system uids never hold software keys.
            let is_app = (10_000..20_000).contains(app_id);
            if is_app && uids.contains(&uid) && seen.insert(uid) {
                out.push(name.clone());
            }
        }
        Ok(out)
    }
}
