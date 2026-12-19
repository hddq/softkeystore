//! Export and import of software keys, straight from keystore2's database.
//!
//! The file format (`softkeystore-keys`, version 1) is JSON:
//!
//! ```json
//! { "format": "softkeystore-keys", "version": 1,
//!   "packages": { "<package>": [ <key>, ... ] } }
//! ```
//!
//! A `<key>` is one keystore2 key entry with every column except ids, the
//! owning uid and the lifecycle state, which are assigned on import:
//! `alias`, `key_type`, `km_uuid`, `blobs` (`subcomponent_type`, `blob`,
//! `metadata`), `parameters` (`tag`, `data`, `security_level`) and
//! `metadata` (`tag`, `data`). Byte strings are base64. A column value is
//! `null`, `{"int": n}`, `{"real": x}`, `{"text": s}` or `{"blob": b64}`.
//!
//! Only software keys are exported: a key whose key blob does not carry the
//! software KeyMint's marker is a hardware key and cannot move to another
//! device. Keys are useless without the identity that encrypted them.

use std::collections::BTreeMap;

use base64::engine::general_purpose::STANDARD as B64;
use base64::Engine;
use rusqlite::types::Value;
use rusqlite::{params, Connection, OptionalExtension, TransactionBehavior};
use serde::{Deserialize, Serialize};

pub const DB_PATH: &str = "/data/misc/keystore/persistent.sqlite";
const FORMAT: &str = "softkeystore-keys";
const VERSION: u32 = 1;

/// Blob marker of the software KeyMint (see crates/sks-keystore/src/policy.rs).
const MARKER: &[u8] = b"SKSkey\x00\x01";
const DOMAIN_APP: i64 = 0;
const LIVE: i64 = 1;
const EXISTING: i64 = 0;
const UNREFERENCED: i64 = 2;
const BLOB_CURRENT: i64 = 0;
const KEY_BLOB: i64 = 0;
/// `BlobMetaData::EncryptedBy`: keystore2 super-encrypted the blob with a
/// key derived from the lock-screen credential, which never moves devices.
const META_ENCRYPTED_BY: i64 = 0;

#[derive(Serialize, Deserialize)]
pub struct KeysFile {
    pub format: String,
    pub version: u32,
    pub packages: BTreeMap<String, Vec<Key>>,
}

#[derive(Serialize, Deserialize, Clone)]
pub struct Key {
    pub alias: String,
    pub key_type: i64,
    pub km_uuid: Column,
    pub blobs: Vec<Blob>,
    pub parameters: Vec<Parameter>,
    pub metadata: Vec<Metadata>,
}

#[derive(Serialize, Deserialize, Clone)]
pub struct Blob {
    pub subcomponent_type: i64,
    pub blob: Column,
    pub metadata: Vec<Metadata>,
}

#[derive(Serialize, Deserialize, Clone)]
pub struct Parameter {
    pub tag: i64,
    pub data: Column,
    pub security_level: i64,
}

#[derive(Serialize, Deserialize, Clone)]
pub struct Metadata {
    pub tag: i64,
    pub data: Column,
}

/// An SQLite value of keystore2's `ANY`-typed columns.
#[derive(Serialize, Deserialize, Clone)]
#[serde(rename_all = "lowercase")]
pub enum Column {
    Int(i64),
    Real(f64),
    Text(String),
    #[serde(with = "b64")]
    Blob(Vec<u8>),
    #[serde(untagged)]
    Null,
}

mod b64 {
    use super::*;
    pub fn serialize<S: serde::Serializer>(v: &[u8], s: S) -> Result<S::Ok, S::Error> {
        s.serialize_str(&B64.encode(v))
    }
    pub fn deserialize<'d, D: serde::Deserializer<'d>>(d: D) -> Result<Vec<u8>, D::Error> {
        let s = String::deserialize(d)?;
        B64.decode(s).map_err(serde::de::Error::custom)
    }
}

impl From<Value> for Column {
    fn from(v: Value) -> Self {
        match v {
            Value::Null => Column::Null,
            Value::Integer(i) => Column::Int(i),
            Value::Real(r) => Column::Real(r),
            Value::Text(t) => Column::Text(t),
            Value::Blob(b) => Column::Blob(b),
        }
    }
}

impl From<&Column> for Value {
    fn from(c: &Column) -> Self {
        match c {
            Column::Null => Value::Null,
            Column::Int(i) => Value::Integer(*i),
            Column::Real(r) => Value::Real(*r),
            Column::Text(t) => Value::Text(t.clone()),
            Column::Blob(b) => Value::Blob(b.clone()),
        }
    }
}

pub fn open() -> Result<Connection, String> {
    let db = Connection::open(DB_PATH).map_err(|e| format!("{DB_PATH}: {e}"))?;
    // keystore2 holds the database open; wait for its transactions.
    db.busy_timeout(std::time::Duration::from_secs(10)).map_err(|e| e.to_string())?;
    Ok(db)
}

/// Live app-domain key entries of `uid`: (id, alias, key_type, km_uuid).
fn entries(db: &Connection, uid: u32) -> rusqlite::Result<Vec<(i64, String, i64, Value)>> {
    let mut st = db.prepare(
        "SELECT id, CAST(alias AS TEXT), key_type, km_uuid FROM keyentry
         WHERE domain = ?1 AND namespace = ?2 AND state = ?3 AND alias IS NOT NULL ORDER BY alias",
    )?;
    let rows = st.query_map(params![DOMAIN_APP, uid as i64, LIVE], |r| {
        Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?))
    })?;
    rows.collect()
}

fn metadata(db: &Connection, sql: &str, id: i64) -> rusqlite::Result<Vec<Metadata>> {
    let mut st = db.prepare(sql)?;
    let rows = st.query_map([id], |r| Ok(Metadata { tag: r.get(0)?, data: r.get::<_, Value>(1)?.into() }))?;
    rows.collect()
}

/// What a key entry is, for export and status.
pub enum Kind {
    Software(Key),
    Hardware,
}

fn load(db: &Connection, id: i64, alias: String, key_type: i64, km_uuid: Value) -> rusqlite::Result<Kind> {
    let mut st = db.prepare(
        "SELECT id, subcomponent_type, blob FROM blobentry WHERE keyentryid = ?1 AND state = ?2
         ORDER BY subcomponent_type",
    )?;
    let raw: Vec<(i64, i64, Value)> = st
        .query_map(params![id, BLOB_CURRENT], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))?
        .collect::<rusqlite::Result<_>>()?;
    let mut blobs = Vec::new();
    let mut software = false;
    for (blob_id, sub, value) in raw {
        let meta = metadata(db, "SELECT tag, data FROM blobmetadata WHERE blobentryid = ?1 ORDER BY tag", blob_id)?;
        if sub == KEY_BLOB {
            let ours = matches!(&value, Value::Blob(b) if b.starts_with(MARKER));
            let super_encrypted = meta.iter().any(|m| m.tag == META_ENCRYPTED_BY);
            software = ours && !super_encrypted;
        }
        blobs.push(Blob { subcomponent_type: sub, blob: value.into(), metadata: meta });
    }
    if !software {
        return Ok(Kind::Hardware);
    }
    let mut st = db.prepare(
        "SELECT tag, data, security_level FROM keyparameter WHERE keyentryid = ?1 ORDER BY tag, security_level",
    )?;
    let parameters = st
        .query_map([id], |r| {
            Ok(Parameter { tag: r.get(0)?, data: r.get::<_, Value>(1)?.into(), security_level: r.get(2)? })
        })?
        .collect::<rusqlite::Result<_>>()?;
    let metadata = metadata(db, "SELECT tag, data FROM keymetadata WHERE keyentryid = ?1 ORDER BY tag", id)?;
    Ok(Kind::Software(Key { alias, key_type, km_uuid: km_uuid.into(), blobs, parameters, metadata }))
}

/// Every key of `uid`, classified.
pub fn keys_of(db: &Connection, uid: u32) -> Result<Vec<(String, Kind)>, String> {
    let mut out = Vec::new();
    for (id, alias, key_type, km_uuid) in entries(db, uid).map_err(|e| e.to_string())? {
        let kind = load(db, id, alias.clone(), key_type, km_uuid).map_err(|e| e.to_string())?;
        out.push((alias, kind));
    }
    Ok(out)
}

pub fn new_file() -> KeysFile {
    KeysFile { format: FORMAT.into(), version: VERSION, packages: BTreeMap::new() }
}

pub fn parse_file(text: &str) -> Result<KeysFile, String> {
    let f: KeysFile = serde_json::from_str(text).map_err(|e| format!("not a keys file: {e}"))?;
    if f.format != FORMAT {
        return Err(format!("not a keys file (format {:?})", f.format));
    }
    if f.version != VERSION {
        return Err(format!("unsupported keys file version {}", f.version));
    }
    Ok(f)
}

/// Stores `keys` for `uid` the way keystore2's `store_new_key` does: insert
/// the entry as Existing, then rebind its alias, which marks any key already
/// bound to the alias Unreferenced for keystore2's own garbage collector.
/// Returns the number of keys replaced.
pub fn import(db: &mut Connection, uid: u32, keys: &[Key]) -> Result<usize, String> {
    let tx = db.transaction_with_behavior(TransactionBehavior::Immediate).map_err(|e| e.to_string())?;
    let mut replaced = 0;
    for k in keys {
        let id = new_key_id(&tx).map_err(|e| e.to_string())?;
        tx.execute(
            "INSERT INTO keyentry (id, key_type, domain, namespace, alias, state, km_uuid)
             VALUES (?1, ?2, ?3, ?4, NULL, ?5, ?6)",
            params![id, k.key_type, DOMAIN_APP, uid as i64, EXISTING, Value::from(&k.km_uuid)],
        )
        .map_err(|e| format!("{}: {e}", k.alias))?;
        for b in &k.blobs {
            tx.execute(
                "INSERT INTO blobentry (subcomponent_type, keyentryid, blob, state) VALUES (?1, ?2, ?3, ?4)",
                params![b.subcomponent_type, id, Value::from(&b.blob), BLOB_CURRENT],
            )
            .map_err(|e| format!("{}: {e}", k.alias))?;
            let blob_id = tx.last_insert_rowid();
            for m in &b.metadata {
                tx.execute(
                    "INSERT INTO blobmetadata (blobentryid, tag, data) VALUES (?1, ?2, ?3)",
                    params![blob_id, m.tag, Value::from(&m.data)],
                )
                .map_err(|e| format!("{}: {e}", k.alias))?;
            }
        }
        for p in &k.parameters {
            tx.execute(
                "INSERT INTO keyparameter (keyentryid, tag, data, security_level) VALUES (?1, ?2, ?3, ?4)",
                params![id, p.tag, Value::from(&p.data), p.security_level],
            )
            .map_err(|e| format!("{}: {e}", k.alias))?;
        }
        for m in &k.metadata {
            tx.execute(
                "INSERT INTO keymetadata (keyentryid, tag, data) VALUES (?1, ?2, ?3)",
                params![id, m.tag, Value::from(&m.data)],
            )
            .map_err(|e| format!("{}: {e}", k.alias))?;
        }
        replaced += tx
            .execute(
                "UPDATE keyentry SET alias = NULL, domain = NULL, namespace = NULL, state = ?1
                 WHERE alias = ?2 AND domain = ?3 AND namespace = ?4 AND key_type = ?5",
                params![UNREFERENCED, k.alias, DOMAIN_APP, uid as i64, k.key_type],
            )
            .map_err(|e| format!("{}: {e}", k.alias))?;
        tx.execute(
            "UPDATE keyentry SET alias = ?1, state = ?2 WHERE id = ?3",
            params![k.alias, LIVE, id],
        )
        .map_err(|e| format!("{}: {e}", k.alias))?;
    }
    tx.commit().map_err(|e| e.to_string())?;
    Ok(replaced)
}

/// A random, unused key id (keystore2 also uses random 64-bit ids).
fn new_key_id(db: &Connection) -> rusqlite::Result<i64> {
    loop {
        let mut b = [0u8; 8];
        // Safety: fills the 8-byte buffer.
        unsafe { libc::getrandom(b.as_mut_ptr().cast(), 8, 0) };
        let id = i64::from_ne_bytes(b);
        if id == 0 || id == i64::MIN {
            continue;
        }
        let taken: Option<i64> =
            db.query_row("SELECT id FROM keyentry WHERE id = ?1", [id], |r| r.get(0)).optional()?;
        if taken.is_none() {
            return Ok(id);
        }
    }
}

/// Whether any live key in the database is a software key.
pub fn any_software_key(db: &Connection) -> Result<bool, String> {
    let n: i64 = db
        .query_row(
            "SELECT COUNT(*) FROM blobentry b JOIN keyentry k ON k.id = b.keyentryid
             WHERE k.state = ?1 AND b.state = ?2 AND b.subcomponent_type = ?3 AND substr(b.blob, 1, ?4) = ?5",
            params![LIVE, BLOB_CURRENT, KEY_BLOB, MARKER.len() as i64, MARKER],
            |r| r.get(0),
        )
        .map_err(|e| e.to_string())?;
    Ok(n > 0)
}
