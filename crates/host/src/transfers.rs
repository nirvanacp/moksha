use crate::{documents::next_op_id, host::Host, imports::base64_decode};
use hacklet_contracts::{ErrorBody, ErrorCode, ShellCommand};
use serde_json::{Value, json};
use std::{fs, io::Write, path::PathBuf};

pub struct Transfer {
    pub id: u64,
    pub token: Option<u64>,
    pub path: PathBuf,
    pub mime: String,
    pub expires: u64,
    seq: usize,
    remaining: usize,
}

impl Transfer {
    pub fn ready(&self, id: u64, now: u64) -> bool {
        self.id == id && self.token.is_none() && self.remaining == 0 && now < self.expires
    }
}

impl Drop for Transfer {
    fn drop(&mut self) {
        let _ = fs::remove_file(&self.path);
        if let Some(dir) = self.path.parent() { let _ = fs::remove_dir(dir); }
    }
}

fn unavailable() -> ErrorBody { ErrorBody::new(ErrorCode::FileUnavailable, "Transfer unavailable") }

impl Host {
    pub fn begin_transfer(&mut self, applet: &str, name: String, mime: String, size: usize, now: u64) -> Result<Value, ErrorBody> {
        self.transfers.retain(|_, file| file.token.is_some() || file.expires > now);
        if self.transfers.contains_key(applet) { return Err(ErrorBody::new(ErrorCode::Conflict, "Transfer already open")); }
        if size > 16 * 1024 * 1024 || name.trim().is_empty() || name.len() > 180 || name.starts_with('.')
            || name.chars().any(|c| c.is_control() || matches!(c, '/' | '\\'))
            || !matches!(mime.as_str(), "application/json" | "text/plain" | "text/markdown" | "text/csv" | "image/png")
        {
            return Err(ErrorBody::new(ErrorCode::InvalidArgument, "Invalid file name, size or MIME type"));
        }
        let id = next_op_id();
        let dir = self.cache_dir.as_ref().ok_or_else(unavailable)?.join("generated-files").join(id.to_string());
        fs::create_dir_all(&dir).map_err(|_| unavailable())?;
        let file = Transfer { id, token: None, path: dir.join(name), mime, seq: 0, remaining: size, expires: now + 300_000 };
        fs::File::create_new(&file.path).map_err(|_| unavailable())?;
        self.transfers.insert(applet.into(), file);
        self.out.push(ShellCommand::Wake { delay_ms: 300_000 });
        Ok(json!({ "transferId": id }))
    }

    pub fn append_transfer(&mut self, applet: &str, id: u64, seq: usize, data: &str, now: u64) -> Result<Value, ErrorBody> {
        let file = self.transfers.get_mut(applet).filter(|f| f.id == id && f.token.is_none() && f.expires > now).ok_or_else(unavailable)?;
        let bytes = base64_decode(data).filter(|b| !b.is_empty() && b.len() < 192 * 1024 && b.len() <= file.remaining && seq == file.seq)
            .ok_or_else(|| ErrorBody::new(ErrorCode::InvalidArgument, "Invalid chunk or sequence"))?;
        if fs::OpenOptions::new().append(true).open(&file.path).and_then(|mut f| f.write_all(&bytes)).is_err() {
            self.transfers.remove(applet);
            return Err(unavailable());
        }
        file.remaining -= bytes.len();
        file.seq += 1;
        Ok(json!({}))
    }
}
