# Self-hosted remote CLI / MCP

First version scope: single user, single device, single gateway process. The gateway provides HTTPS CLI / MCP forwarding, and the phone connects out over WSS; no inbound public port on the phone and no extra VPN are needed. Deployment code and instructions are in [companions/relay/README.md](../../companions/relay/README.md).

## Deployment and pairing

You need a domain pointing at the server, Docker Compose, and inbound TCP 80/443. Never publish the gateway's HTTP port 8787 directly to the internet.

```sh
cd companions/relay
cp .env.example .env
# Edit .env and set EZER_DOMAIN to your own domain only, without scheme or path
docker compose build
docker build --target caddy-check .
docker compose run --rm relay -init-owner-key -owner-key-file /data/owner-key
docker compose up -d
docker compose cp relay:/data/owner-key ./owner-key
chmod 600 owner-key
```

View the owner-key file privately on your machine. It is the admin key, not the MCP token, and never goes into client configuration. Initialization never overwrites an existing key. Caddy obtains certificates automatically and proxies WebSocket; only Caddy publishes host ports. The domain and ports must be reachable, and the data and certificate volumes must be kept.

Open the gateway's HTTPS address in a browser, enter the admin key and click Create pairing code. The code is valid for five minutes and can be used once. On the phone, open Settings › Use Ezer from other AIs › Other ways to connect › Self-hosted gateway and tap "Use my own server (self-hosted gateway)" (sign out of Tailscale first if remote access currently uses it), then enter the address and pairing code. After pairing, "Allow remote access" still has to be turned on explicitly. Revoke the old pairing before switching phones.

### Servers that already run Nginx

When 80/443 are already used by Nginx, use the separate [compose.nginx.yaml](../../companions/relay/compose.nginx.yaml) instead, without merging it with the default Compose file. Use the same .env and a fixed project name:

```sh
docker compose -p ezer-relay -f compose.nginx.yaml build
docker compose -p ezer-relay -f compose.nginx.yaml run --rm relay -init-owner-key -owner-key-file /data/owner-key
docker compose -p ezer-relay -f compose.nginx.yaml up -d
docker compose -p ezer-relay -f compose.nginx.yaml cp relay:/data/owner-key ./owner-key
chmod 600 owner-key
```

The gateway is published only on the server's 127.0.0.1:18787, and Nginx must run on the same host. Replace the domain and certificate paths in [nginx.conf.example](../../companions/relay/nginx.conf.example) with real values and add it as a separate virtual host to the existing http configuration. The certificate must cover the domain and have renewal and graceful reload after renewal in place. First check that the domain, map name and port 18787 do not conflict, then run nginx -t and reload gracefully once it passes; on failure, roll back only the new configuration. The example keeps the WebSocket upgrade and disables buffering, proxy retries and access logging of forwarded requests.

All later Compose commands use the same project name and -f argument. To roll back, disable the new virtual host, validate and gracefully reload Nginx, then run docker compose -p ezer-relay -f compose.nginx.yaml down, keeping the data volume. Never bind the backend port publicly, and never start the default Compose file's Caddy in this deployment.

## Clients and the shared token

The phone's existing `McpSettings` access token is used for LAN, remote CLI and MCP alike. The gateway never generates, validates, stores a digest of or syncs this token; it only forwards `Authorization` transparently, and the phone's `RemoteAccess` validates every request. With the LAN switch off, an explicitly enabled remote connection can still use this token. The temporary USB token remains limited to the loopback entry and cannot be used remotely.

- MCP: on the phone's Use Ezer from other AIs › Other ways to connect › Self-hosted gateway page, tap "Copy MCP address" or "Copy MCP config" and give it to a client that supports a custom Authorization header; the address is `https://your-domain/mcp`.
- CLI: under Use Ezer from other AIs › Other ways to connect › Command line and Skill, copy the access token (each copy is a new token) into a private file on the computer and run the connection commands below (once remote access is ready, the setup message under "Connect a new AI › Send it a message" also includes the gateway address). Commands never carry the raw token.

```sh
chmod 600 /path/to/token
ezer connect --url https://ezer.example.com --token-file /path/to/token
ezer --url https://ezer.example.com --token-file /path/to/token doctor
ezer --url https://ezer.example.com --token-file /path/to/token task list --limit 5
```

Every remote call must pass `--url` and `--token-file`; `ezer connect` only verifies the connection and does not save remote configuration. The HTTP API through the gateway and LAN access use the same task service and behave the same. Through the gateway, as on the LAN, MCP has only four tools, `ezer_send`, `ezer_read`, `ezer_file` and `ezer_take_over`, and messages go to the conversation's front desk.

### Waking and unlocking through the gateway

Remote wake and unlock lets the token holder have the phone enter the lock screen PIN or password. Requests through the gateway or Tailscale can wake and unlock the screen just like LAN and USB (tell Ezer "unlock the phone" over MCP, or use `/api/v1/device` over HTTP). Whether the screen actually wakes and unlocks depends only on "Wake and unlock" under Settings › Phone control on the phone (on by default, shared by Ezer's own tasks, scheduled tasks, chat apps and computer-delegated tasks), with the lock screen credentials stored on the same row. The remote page has no separate wake and unlock switch per connection type; with "Wake and unlock" off, calls return `disabled`.

After the access token is changed on the phone, the old LAN and remote token stops working immediately, with no need to sync the gateway; clients must update their configuration. Task ownership follows the token slot (`RemoteOwnership.NETWORK`), not the token value, so after a change the new token can still query, download and export earlier tasks; the USB token, which changes on every boot, is handled the same way (`RemoteOwnership.USB`). Unpairing only revokes the device channel and does not change the access token; after pairing again, clients holding that token can still connect. To cut those clients off, change the token on the phone.

Web AIs that cannot set request headers (claude.ai, ChatGPT and others) use OAuth, with the authorization server on the phone (`RemoteOAuth`). The gateway only forwards `/.well-known/oauth-protected-resource[/mcp]`, `/.well-known/oauth-authorization-server` and `/oauth/*` and stores no OAuth state. It uses authorization code + PKCE S256 + dynamic registration. The authorization page asks for the 6-digit code from the "Just the URL, then a code on its sign-in page" card under Use Ezer from other AIs › Connect a new AI; the code changes after each successful match, and 5 wrong attempts globally lock it for a minute. Access tokens last an hour and refresh tokens 90 days, rotating on every refresh; only digests are stored, and ownership is the same as the access token (`RemoteOwnership.NETWORK`). Unpairing or signing out of Tailscale revokes everything. The authorization server address (issuer) is the Tailscale address or the gateway address depending on which one is in use. These paths need channel protocol `ezer-relay.v3`: the gateway accepts both v3 and v2 phones, forwards authorization paths and `Accept-Language` only to v3, while v2 phones keep using MCP/CLI and the authorization page asks for an upgrade. The gateway relaxes the CSP only for the authorization page (inline styles and redirecting back to the client callback after form submission). Requests carrying a browser Origin on `/mcp` and `/api/v1` are still rejected by the phone; the existing MCP uses stateless JSON without adding SSE.

## Architecture and credential responsibilities

| Credential | Purpose | Where it is kept |
| --- | --- | --- |
| Phone access token | Shared CLI / MCP request authentication | Encrypted on the phone, in user-configured clients |
| Device channel credential | The paired phone opens WSS, unpairing | Encrypted on the phone, digest on the gateway |
| Admin key | Creating pairing codes, managing unpairing | Private file on the gateway, digest in process |

`RemoteAccess.handle` handles authentication and protocol errors uniformly before `RemoteEndpoints`; the local listener and the remote channel share the task service. The LAN private address check stays. Remote requests use a non-loopback source and never get USB privileges. Failure cooldown is tracked per caller: the gateway passes the caller address it sees (an IPv4 address or the IPv6 /64 prefix) to the phone with each request, and the phone counts per "gateway + caller", separately from local listener addresses. A caller that keeps guessing wrong only cools down itself, and during cooldown even the correct token is refused, so a correct guess is never revealed. When the gateway sits behind a reverse proxy all connections come from the proxy, so `-trust-proxy` is required for the gateway to take the caller from the last X-Forwarded-For entry added by the proxy (read only when the direct peer is a loopback or private address); both Compose files already set it, and the Nginx example overwrites that header with `$remote_addr`. The gateway's own admin key, pairing and forwarding rate limits count by the same caller. `McpRuntime` provides the phone's shared token for the remote channel and refuses access while remote is off; pairing alone does not enable remote access.

`RelayGateway` validates the HTTPS address and pairing response and never follows redirects. `RelayClient` allows only GET/POST/DELETE on `/mcp`, `/api/v1` and `/api/v1/…`, keeping the query and the Authorization, Origin, X-Ezer-Client and protocol headers separately; endpoint methods, parameters and task permissions are still checked by the phone. The gateway never proxies arbitrary URLs or TCP.

`RelaySettings` encrypts device configuration with a separate Keystore key and saves it atomically; its state flow contains only non-secret fields. `RelayNetwork` follows network changes, and `McpService` keeps using the foreground service and the notification's close action. The in-app guidance uses existing components and string resources; switching guidance never changes permissions, and the token is read only when copying.

The gateway web UI uses Go templates with embedded local CSS/JS: no framework, Node build or CDN. Colors, type sizes, spacing, grouped cards and button sizes map to the app's semantic values and adapt to light/dark and narrow screens. UI text covers the interface, errors, form validation and confirmations; it follows the browser by default, the language can be chosen separately, and the cookie stores only the language. The admin key is never refilled, pairing management does not use browser credential storage, and forms can be submitted and confirmed without JS.

## Disconnects and revocation

Turning remote off closes the channel immediately and keeps the pairing. Unpairing first closes the channel and then asks the gateway to delete the device identity; when offline, the closed state is kept so it can be retried. "Unpair phone" in the web UI requires confirmation.

Connections rebuild with backoff, and operations are never replayed; every request has its own ID, and duplicate IDs on the same connection are not executed. At most eight concurrent requests, a 1 MiB body limit, 8 KiB limits for the query and for headers, and a 65-second timeout covering the phone's state waits of up to 50 seconds. An oversized phone result returns an error without revoking the channel.

`device_offline` means no channel is available, and `delivery_unknown` means the request may have run but the result was lost; check the task state instead of automatically resending tasks, interjections or unlocks. The CLI conservatively reports `outcome_unknown` for HTTP 5xx on write requests. Cancelling a wait cannot undo actions already taken. Commands are not queued while offline.

## Verification and operations

```sh
cd companions/relay
go test -race ./...
go vet ./...
cd ../..
./gradlew :core:test testDebugUnitTest :core:cliTest :core:relayTest
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest -PdevInstall
```

Cross-language tests start the real Go gateway and call the real Python CLI and MCP through the production Kotlin tunnel and phone authentication, verifying shared tasks, shared token rotation, USB token rejection and unpairing. Regular JVM tests do not need Go. UI tests are `RelaySectionTest` and `ConnectAiScreenTest`; the dev build is isolated from the release build through `devInstall`.

`/healthz` only proves the gateway process is up, not that the phone is online. Proxies must keep Host, WebSocket and protocol headers, overwrite X-Forwarded-For with the caller address, use a timeout above 65 seconds and disable automatic request retries. By default no bodies or credentials are logged, and reverse proxies must do the same. Backups include the device identity, so restoring an old backup may restore a revoked device; rotating the admin key means replacing the private file and restarting, without changing the phone token.

HTTPS terminates at the gateway or proxy, so the gateway can technically read request headers and task content and must be trusted. This design is transparent forwarding with phone-side authentication, not end-to-end encryption from client to phone. PINs and passwords are still handled only on the phone. Android background restrictions, force stop, network loss and reboots affect availability; certificates, standby, network switching and the first-unlock restriction need separate verification.

## Using Tailscale (no server)

This is the default option on the "Remote connection" page (the other is the self-hosted gateway above); the code is in [companions/tailscale](../../companions/tailscale/README.md). At build time `:app:tailscaleBinary` compiles it with Go into an arm64 `libezerts.so` inside the APK, and Ezer (`TailscaleNode`) runs it as a child process from nativeLibraryDir:

- The child process joins the user's own tailnet with tsnet and gets public HTTPS through `ListenFunnel(":443")` (the certificate is requested from Let's Encrypt on the phone). It forwards each request unchanged to Ezer's entry, which listens only on a random port on 127.0.0.1, adding the random key given at startup and the real caller address from the Funnel side; the entry returns 403 for any request without the key.
- The entry hands requests to the same gate as the gateway: `RemoteOAuth` → `RemoteAccess` (LAN access token or OAuth token, never the USB token) → `RemoteEndpoints`, with the same history and screen abilities as the LAN; waking and unlocking depend only on the "Wake and unlock" switch. The peer address is recorded as 0.0.0.0 with source `relay|caller`, so cooldowns and task records are kept per caller.
- Events go out on stdout as JSON lines (login / funnel / ready / error / loggedOut), and network and sign-out come in on stdin; when stdin closes the child exits, so it never outlives Ezer. From Android 11 the child process cannot read network interfaces and DNS, so `TailscaleNetwork` passes them from the default network's LinkProperties, again on every network change, and the child rebinds.
- If the child exits unexpectedly it restarts after 2 seconds, backing off up to a minute. Login state lives in `noBackupFilesDir/tailscale` and is excluded from backups. "Sign out of Tailscale" first has the child log this device out, then deletes the directory.
- Settings are in `settings/remote-tailscale.json`: Tailscale or self-hosted gateway, and the switch (turned on only after tapping "Sign in to Tailscale" and off on sign-out; opening the remote page never turns it on).
- Third-party license texts are generated by `companions/tailscale/notices.py` from the built program into `assets/licenses/Tailscale.txt`; rerun it after changing `go.mod`.
