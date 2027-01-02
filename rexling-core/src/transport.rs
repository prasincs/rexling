use anyhow::{Context, Result, bail, ensure};
use futures_util::{Sink, Stream};
use percent_encoding::percent_decode_str;
use std::time::Duration;
use tokio_tungstenite::{
    client_async_with_config, connect_async_with_config,
    tungstenite::{self, Message, client::IntoClientRequest, protocol::WebSocketConfig},
};
use url::Url;

pub const CONTROL: &str = "rex.control.v1";
pub const TERMINAL: &str = "rex.data.terminal.v1";
pub const MAX_MESSAGE: usize = 1_048_576;

pub trait Socket:
    Stream<Item = Result<Message, tungstenite::Error>>
    + Sink<Message, Error = tungstenite::Error>
    + Unpin
    + Send
{
}
impl<T> Socket for T where
    T: Stream<Item = Result<Message, tungstenite::Error>>
        + Sink<Message, Error = tungstenite::Error>
        + Unpin
        + Send
{
}
pub type Ws = Box<dyn Socket>;

#[derive(Clone)]
pub struct Endpoint {
    url: Url,
    pub timeout: Duration,
    /// Where opening connections spent its time since the last [OpenTimes::reset]; shared by clones.
    pub times: std::sync::Arc<OpenTimes>,
    #[cfg(target_os = "android")]
    probe_options: Option<String>,
}

/// Milliseconds spent dialing the transport (TCP, or the built-in Tailscale/SSH stream) and
/// upgrading it (TLS and the WebSocket handshake), summed over the opens since [reset](Self::reset).
#[derive(Default)]
pub struct OpenTimes {
    dial_ms: std::sync::atomic::AtomicU64,
    upgrade_ms: std::sync::atomic::AtomicU64,
    opens: std::sync::atomic::AtomicU64,
}
impl OpenTimes {
    pub fn reset(&self) {
        use std::sync::atomic::Ordering::Relaxed;
        self.dial_ms.store(0, Relaxed);self.upgrade_ms.store(0, Relaxed);self.opens.store(0, Relaxed);
    }
    /// (dial_ms, upgrade_ms, opens)
    pub fn snapshot(&self) -> (u64, u64, u64) {
        use std::sync::atomic::Ordering::Relaxed;
        (self.dial_ms.load(Relaxed), self.upgrade_ms.load(Relaxed), self.opens.load(Relaxed))
    }
    fn add(&self, dial: Duration, upgrade: Duration) {
        use std::sync::atomic::Ordering::Relaxed;
        self.dial_ms.fetch_add(dial.as_millis() as u64, Relaxed);
        self.upgrade_ms.fetch_add(upgrade.as_millis() as u64, Relaxed);
        self.opens.fetch_add(1, Relaxed);
    }
}

impl Endpoint {
    pub fn is_unix(&self) -> bool { self.url.scheme() == "unix" }

    pub fn new(server: &str, timeout: Duration) -> Result<Self> {
        let url = Url::parse(server).context("use an explicit unix://, https://, http://, wss://, or ws:// URL (host labels are CLI-only)")?;
        ensure!(
            matches!(url.scheme(), "unix" | "https" | "http" | "wss" | "ws" | "ssh" | "pair"),
            "unsupported server scheme"
        );
        ensure!(
            (url.username().is_empty() || url.scheme() == "ssh") && url.password().is_none(),
            "login-server account selection is not implemented; URL credentials are not accepted"
        );
        ensure!(
            url.query().is_none() && url.fragment().is_none(),
            "server URL must not contain a query or fragment"
        );
        if url.scheme() == "unix" {
            ensure!(
                url.host_str().is_none() && !url.path().is_empty(),
                "use unix:///absolute/socket/path"
            );
        } else if url.scheme() == "ssh" {
            ensure!(url.host_str().is_some() && !url.username().is_empty(), "SSH requires a host and username");
        } else {
            ensure!(
                url.host_str().is_some() && matches!(url.path(), "" | "/"),
                "network URL must name a server root"
            );
        }
        ensure!(!timeout.is_zero(), "timeout must be positive");
        Ok(Self { url, timeout, times: Default::default(),
            #[cfg(target_os = "android")]
            probe_options: None,
        })
    }

    #[cfg(target_os = "android")]
    pub fn with_probe_options(mut self, built_in: bool, key: &str, tailnet: &str) -> Self {
        self.probe_options =
            Some(serde_json::json!({"builtin":built_in,"key":key,"tailnet":tailnet}).to_string());
        self
    }

    pub async fn wait_for_network(&self) -> Result<()> {
        #[cfg(target_os = "android")]
        if self.url.scheme() != "unix" && crate::network::enabled() {
            crate::network::wait_until_ready(self.url.as_str()).await?;
        }
        Ok(())
    }

    pub async fn open(&self, path: &str, protocol: &str) -> Result<Ws> {
        let unix = self.url.scheme() == "unix";
        let tunnel = matches!(self.url.scheme(), "ssh" | "pair");
        let mut url = if unix || tunnel {
            Url::parse("ws://localhost")?
        } else {
            self.url.clone()
        };
        if !unix && !tunnel {
            let scheme = match url.scheme() {
                "https" => "wss",
                "http" => "ws",
                s => s,
            };
            let scheme = scheme.to_owned();
            url.set_scheme(&scheme)
                .map_err(|_| anyhow::anyhow!("invalid WebSocket scheme"))?;
        }
        url.set_path(path);
        let mut request = url.as_str().into_client_request()?;
        request
            .headers_mut()
            .insert("Sec-WebSocket-Protocol", protocol.parse()?);
        // No identity headers, compression, cookies, redirects, or TLS bypasses.
        let config = WebSocketConfig::default()
            .max_message_size(Some(MAX_MESSAGE))
            .max_frame_size(Some(MAX_MESSAGE));
        let operation = async {
            let started = std::time::Instant::now();
            let (socket, response): (Ws, _) = if unix {
                #[cfg(unix)]
                {
                    let path = percent_decode_str(self.url.path())
                        .decode_utf8()
                        .context("socket path isn't UTF-8")?;
                    let stream = tokio::net::UnixStream::connect(path.as_ref())
                        .await
                        .context("connect Unix socket")?;
                    let (ws, response) =
                        client_async_with_config(request, stream, Some(config)).await?;
                    (Box::new(ws), response)
                }
                #[cfg(not(unix))]
                {
                    bail!("Unix sockets are unsupported on this platform");
                }
            } else {
                #[cfg(target_os = "android")]
                if tunnel || crate::network::enabled() || self.probe_options.is_some() {
                    let stream = crate::network::connect(self.url.to_string(), self.timeout, self.probe_options.clone()).await?;
                    let dialed = std::time::Instant::now();
                    let (ws, response) = tokio_tungstenite::client_async_tls_with_config(request, stream, Some(config), None).await?;
                    self.times.add(dialed - started, dialed.elapsed());
                    ensure!(response.headers().get("Sec-WebSocket-Protocol").and_then(|h|h.to_str().ok()) == Some(protocol), "server did not negotiate {protocol}");
                    return Ok(Box::new(ws) as Ws);
                }
                ensure!(!tunnel, "Tunnel transport is available in the Android app");
                let (ws, response) = connect_async_with_config(request, Some(config), true)
                    .await
                    .context(
                        "direct WebSocket connection (check Tailscale and the existing listener)",
                    )?;
                // tungstenite dials and upgrades in one call: all of it counts as dial here.
                self.times.add(started.elapsed(), Duration::ZERO);
                (Box::new(ws), response)
            };
            ensure!(
                response
                    .headers()
                    .get("Sec-WebSocket-Protocol")
                    .and_then(|h| h.to_str().ok())
                    == Some(protocol),
                "server did not negotiate {protocol}"
            );
            Ok(socket)
        };
        tokio::time::timeout(self.timeout, operation)
            .await
            .context("connection timeout")?
    }
}

/// Read application frames while servicing automatic WebSocket pong/close replies.
pub async fn receive(ws: &mut Ws) -> Result<Message> {
    use futures_util::{SinkExt, StreamExt};
    loop {
        let frame = ws.next().await.context("WebSocket ended")??;
        match frame {
            Message::Ping(_) | Message::Pong(_) => ws.flush().await?,
            Message::Close(close) => {
                let _ = ws.flush().await;
                bail!("WebSocket closed: {close:?}");
            }
            Message::Frame(_) => continue,
            frame => return Ok(frame),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn explicit_endpoints_only() {
        for url in [
            "unix:///tmp/a%20b.sock",
            "https://rex.example.ts.net",
            "http://100.100.1.2:7297",
        ] {
            assert!(Endpoint::new(url, Duration::from_secs(3)).is_ok());
        }
        for url in [
            "host-label",
            "https://user@rex",
            "https://rex/path",
            "https://rex/?token=secret",
            "ftp://rex",
        ] {
            assert!(Endpoint::new(url, Duration::from_secs(3)).is_err());
        }
    }
}
