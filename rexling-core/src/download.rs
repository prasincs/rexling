//! Stream a file from the tapped terminal to a private staging file.
use crate::{
    control::{Control, RpcError},
    transport::Endpoint,
    upload::{BYTES, Phase, bytes_handshake},
};
use anyhow::{Context, Result, bail};
use futures_util::{SinkExt, StreamExt};
use serde_json::json;
use std::{
    fs::OpenOptions,
    io::{BufWriter, Write},
    path::Path,
    time::Duration,
};
use tokio::sync::oneshot;
use tokio_tungstenite::tungstenite::{Message, protocol::frame::coding::CloseCode};

async fn browser_shell(control: &mut Control, session: &str, browser: &str) -> Result<String> {
        let attached = control.attach(session).await?;
        let windows = attached["view"]["windows"].as_array().context("Session is unavailable")?;
        let all_blocks = || windows.iter().flat_map(|w| w["layers"].as_array().into_iter().flatten())
            .flat_map(|l| l["blocks"].as_array().into_iter().flatten());
        let host = all_blocks().find(|b| b["block_id"] == browser && b["flavor"] == "com.superlogical.fs.browser")
            .and_then(|b| b["host_id"].as_str()).context("The file browser is no longer available.")?;
        let shell = all_blocks().find(|b| b["host_id"] == host && b["flavor"] == "com.superlogical.terminal.shell")
            .and_then(|b| b["block_id"].as_str()).context("Open a terminal on this host in this session to browse files.")?;
    Ok(shell.to_owned())
}

pub async fn browser_folder(endpoint: Endpoint, session: &str, browser: &str, destination: &str, prefix: &str) -> Result<serde_json::Value> {
    let mut control = Control::connect_file_browser(endpoint).await?;
    let result = async {
        let shell = browser_shell(&mut control, session, browser).await?;
        let args = |args| json!({"session_id":session,"block_id":browser,"args":args});
        let mut pwd = control.call("com.superlogical.fs.pwd", args(json!({}))).await?;
        if pwd["pwd"].as_str().is_none_or(str::is_empty) {
            control.call("com.superlogical.fs.resize", args(json!({"columns":80,"rows":24}))).await?;
            for _ in 0..20 {
                tokio::time::sleep(Duration::from_millis(50)).await;
                pwd = control.call("com.superlogical.fs.pwd", args(json!({}))).await?;
                if pwd["pwd"].as_str().is_some_and(|s| !s.is_empty()) { break; }
            }
        }
        let current = pwd["pwd"].as_str().unwrap_or("");
        let decoded;
        let current = if current.starts_with("file://") {
            let url = url::Url::parse(current)?;
            decoded = percent_encoding::percent_decode_str(url.path()).decode_utf8()?.into_owned();
            decoded.as_str()
        } else { current };
        let path = if destination.is_empty() {current} else {destination};
        let mut listing = control.terminal(session, &shell, "list_dir",
            json!({"path":path,"files":true,"prefix":prefix})).await?;
        match listing["status"].as_str() {
            Some("ok") => {},
            Some("denied") => bail!("You don't have access to this folder."),
            _ => bail!("This folder is no longer available."),
        }
        if !destination.is_empty() && destination != current {
            control.call("com.superlogical.fs.go_to", args(json!({"path":destination}))).await?;
        }
        // Reading the existing selection preserves the cursor in other Rex clients.
        // A go_to may still be loading, so require an exact absolute path match.
        if let Ok(selected) = control.call("com.superlogical.fs.selected", args(json!({}))).await {
            let item = &selected["items"][0];
            if let (Some(name), Some(selected_path), Some(directory)) =
                (item["name"].as_str(), item["path"].as_str(), listing["path"].as_str()) {
                if Path::new(directory).join(name) == Path::new(selected_path) {
                    if let Some(row) = listing["entries"].as_array_mut().and_then(|rows|
                        rows.iter_mut().find(|row| row["name"].as_str() == Some(name))) {
                        for field in ["size", "modified_at"] {
                            if !item[field].is_null() { row[field] = item[field].clone(); }
                        }
                    }
                }
            }
        }
        listing["block"] = json!(shell);
        Ok(listing)
    }.await;
    let _ = tokio::time::timeout(Duration::from_secs(2), control.close()).await;
    result
}

/// Resolve the browser selection once, before showing the Android save picker.
/// Only a shell on the browser's host can safely interpret its absolute path.
pub async fn selected_file(endpoint: Endpoint, session: &str, browser: &str) -> Result<(String, String)> {
    let mut control = Control::connect_file_browser(endpoint).await?;
    let result = async {
        let shell = browser_shell(&mut control, session, browser).await?;
        let selected = control.call("com.superlogical.fs.selected",
            json!({"session_id":session,"block_id":browser,"args":{}})).await?;
        let items = selected["items"].as_array().map(Vec::as_slice).unwrap_or_default();
        let [item] = items else { bail!("Select one file in the Rex file browser.") };
        anyhow::ensure!(item["kind"] == "file", "Select a regular file to download.");
        let path = item["path"].as_str().filter(|s| !s.is_empty()).context("The selected file has no path.")?;
        Ok((shell.to_owned(), path.to_owned()))
    }.await;
    let _ = tokio::time::timeout(Duration::from_secs(2), control.close()).await;
    result
}

pub struct Request<'a> {
    pub endpoint: Endpoint,
    pub session: &'a str,
    pub block: &'a str,
    pub source: &'a str,
    pub destination: &'a Path,
    pub byte_limit: Option<u64>,
    pub reference: &'a str,
}

pub async fn download(
    request: Request<'_>,
    mut cancel: oneshot::Receiver<()>,
    progress: impl Fn(Phase, u64, u64),
) -> (Phase, String) {
    let mut connection = None;
    let operation = async {
        let control = connection.insert(Control::connect_download(request.endpoint.clone()).await?);
        control.attach(request.session).await?;
        let result = control
            .terminal(
                request.session,
                request.block,
                "download_begin",
                json!({"ref":request.reference,"path":request.source}),
            )
            .await;
        let ticket = match result {
            Ok(ticket) => ticket,
            Err(error)
                if error.downcast_ref::<RpcError>().is_some_and(|e| {
                    matches!(e.code.as_str(), "method_not_found" | "revision_too_low")
                }) =>
            {
                return Ok::<_, anyhow::Error>(Phase::Unsupported);
            }
            Err(error) => return Err(error),
        };
        // The advertised size is for progress only. A remote file can change while being read.
        let total = ticket["size"].as_u64().unwrap_or(0);
        if request.byte_limit.is_some_and(|limit| total > limit) { bail!("preview_size:{total}"); }
        let mut stream = request.endpoint.open("/api/data", BYTES).await?;
        bytes_handshake(&mut stream, &ticket, request.endpoint.timeout).await?;
        let mut file = BufWriter::new(
            OpenOptions::new()
                .write(true)
                .truncate(true)
                .open(request.destination)
                .context("Could not stage the download")?,
        );
        progress(Phase::Receiving, 0, total);
        let mut received = 0_u64;
        let mut eof = false;
        loop {
            let message = tokio::time::timeout(Duration::from_secs(30), stream.next())
                .await
                .context("Download stalled")?
                .context("Download connection ended before the file was complete")??;
            match message {
                Message::Binary(bytes) if !eof => {
                    if bytes.is_empty() {
                        eof = true;
                    } else {
                        let next = received.checked_add(bytes.len() as u64).context("Download size overflow")?;
                        if request.byte_limit.is_some_and(|limit| next > limit) { bail!("preview_size:{next}"); }
                        file.write_all(&bytes)
                            .context("Could not stage the download")?;
                        received = next;
                        progress(Phase::Receiving, received, total);
                    }
                }
                Message::Close(Some(close)) if eof && close.code == CloseCode::Normal => {
                    file.flush().context("Could not finish the download")?;
                    let _ = tokio::time::timeout(Duration::from_secs(2), stream.flush()).await;
                    progress(Phase::Done, received, received);
                    return Ok(Phase::Done);
                }
                Message::Close(_) => bail!("Rex closed the stream before the download finished"),
                Message::Ping(_) | Message::Pong(_) => stream.flush().await?,
                _ => bail!("Unexpected download response"),
            }
        }
    };
    let result: Option<Result<Phase>> = tokio::select! {
        biased;
        _ = &mut cancel => None,
        result = operation => Some(result),
    };
    if let Some(mut control) = connection {
        let _ = tokio::time::timeout(Duration::from_secs(2), control.close()).await;
    }
    match result {
        Some(Ok(phase)) => (phase, String::new()),
        Some(Err(error)) => (Phase::Failed, error.to_string()),
        None => (Phase::Canceled, String::new()),
    }
}
