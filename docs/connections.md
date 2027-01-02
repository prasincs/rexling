# Connecting Rexling

The default uses your phone’s network, including an existing Tailscale VPN. Existing saved HTTPS servers keep working.

## Scan a Rex server QR code

On the server, run `rex server tailscale pair` to show its Tailscale address as a QR code. In Rexling, tap **Pair via QR Code** on the welcome screen or in **Remote Hosts → Add Remote Host**. Rexling tries to connect as soon as it reads the address.

For a tailnet address, Rexling uses its built-in Tailscale node when it is already signed in. Otherwise it uses the phone’s network or VPN. To configure built-in Tailscale before connecting or to retry with another network, use the form under **or**.

Rexling scans address QR codes. Rex’s one-time `rex://pair` links require a separate pairing transport.

## SSH

In Remote Hosts, add `ssh://user@host`, optionally with a port (`ssh://user@host:2222`). The host needs Rex installed and an SSH server that permits Unix socket forwarding. Rexling discovers and starts that user’s Rex server. Linux and macOS hosts are supported; Windows named-pipe hosts are not yet supported over SSH.

Import your private key in the server editor. Rexling accepts OpenSSH keys with or without a passphrase (RSA, ECDSA, Ed25519 and `ssh-mldsa44-ed25519`). For conventional keys, it also accepts unencrypted PKCS#8 PEM files and traditional RSA or EC PEM files. EC keys in PEM files must use named curves.

For encrypted keys, enter the passphrase during import. Rexling encrypts the saved key using Android Keystore and does not retain the passphrase. Password authentication and SSH agent forwarding are not supported.

For hybrid post-quantum authentication (ML-DSA-44 and Ed25519), run `ssh-keygen -t mldsa44-ed25519` with OpenSSH 10.6 or later. Authorize the public key from the `.pub` file on a server that accepts `ssh-mldsa44-ed25519`. Rexling can also verify host keys of this type.

SSH negotiates key exchange separately from user and host authentication. The hybrid `mlkem768x25519-sha256` key exchange also works with conventional authentication keys.

For Tailscale SSH, leave the key unset. This works when the host accepts keyless authentication under its Tailscale SSH policy. Browser approval messages appear automatically, with Copy Message and Open Browser actions.

Before first connection, verify the displayed host fingerprint against the host. A changed key requires a new explicit trust decision. Removing a server unlinks its private key but keeps it in the key library. Rexling forgets the host fingerprint unless another saved server uses the same host and port on the same network profile.

An explicit remote Rex socket can be specified as a URL path, such as `ssh://user@host/tmp/rex.sock`. Otherwise Rexling uses Rex’s CLI to discover the socket. A missing Rex installation is reported rather than installed automatically.

## Built-in Tailscale and Headscale

Open Preferences → Network, enable Built-in Tailscale and tap Apply. Tap Sign in, then open the sign-in page. This creates a separate `rexling-android` tailnet device and does not require the Tailscale VPN app. Your tailnet’s access rules still apply.

Leave Control server blank for Tailscale, or enter your Headscale server’s HTTP(S) URL. Each control server retains its own private sign-in state when switching. HTTPS must use a certificate trusted by the phone; certificate checks are not bypassed.

With built-in Tailscale on, Rexling’s SSH and HTTPS connections use it. Use a tailnet short name, full DNS name, or IP address. Active peer routes are listed as direct, peer relay or Tailscale relay. Existing terminal connections reconnect after changing network settings; active uploads and forwards may need restarting.

Turn built-in Tailscale off to return to the phone’s existing network or VPN. No reverse forwarding or exit-node setup is included.

## Open terminal links through Rex

Tap a link such as `http://worker:8888/lab` and choose **Forward via [server name]**. The Rex server resolves and connects to `worker`, so the phone only needs to reach Rex. If the link names the Rex machine but the service listens only on that machine's loopback interface, choose **Server localhost**. **Open directly** sends the original link to the phone's browser.

Localhost links forward automatically. Links on a nonstandard port that match the saved Rex server hostname also use the server's localhost. To choose another route or forward a web link on a standard port, long-press it and choose **Forward via Rex**.

Use **Remember** to reuse the selected route for that host and port on the current Rex server. Long-press the link and choose **Forward via Rex** to change the route or uncheck **Remember**.

The browser opens a phone-local address. Sites that require their original hostname for HTTPS certificates or virtual hosting may fail through a TCP forward.
