# Signing in with an account

"Sign in with an account", above the "Add provider" directory, opens a small sheet listing three providers: ChatGPT, xAI / Grok and OpenRouter. Tapping one first shows an explanation sheet (what will happen and what to watch out for), and sign-in starts only after confirming. After a successful sign-in the provider's detail page opens: account, status, available models (refreshable), set as main model, and sign out (clears this phone only).

"Sign in with ChatGPT" is unchanged (`core/model/chatgpt/`, authorization code + PKCE, loopback callback). This page covers the other account sign-ins and what is deliberately left out. The loopback callback (`core/model/oauth/LoopbackCallback.kt`) and PKCE (`core/model/oauth/Pkce.kt`) are shared by ChatGPT and OpenRouter.

Signing in, encrypted storage, refresh, and calling each provider's own API are four separate steps. Access tokens, refresh tokens and device codes never go into logs, diagnostics, or any UI text other than the user code. The session JSON is stored next to API keys (`provider-keys.json`) with the same encryption.

## xAI / Grok (device code)

- Read `https://auth.x.ai/.well-known/openid-configuration`. The issuer must be `https://auth.x.ai`, and the device code and token endpoints must be https on host `auth.x.ai`. On any mismatch, stop; no request goes to another host.
- The device code flow (RFC 8628) uses scope `openid profile email offline_access grok-cli:access api:access`. The user opens the verification page in a browser and checks the short code while the app polls for the token. If the verification page host is not on the allow list (`auth.x.ai`, `accounts.x.ai`), the fixed official page is opened instead.
- The client is the public sign-in entry of xAI's official command-line tool (public client_id `b1a00492-073a-47ea-816f-4c329264a828`). It is not an app xAI registered for Ezer, xAI may restrict this use, and the account could be limited. The UI says so before sign-in, and nothing happens until the user taps "Continue sign-in".
- Calls go to xAI's own Responses API: `https://api.x.ai/v1/responses` (`ResponsesModel`), without converting to another protocol.
- When the access token is about to expire, it is exchanged with the refresh token, one exchange at a time. If the refresh is rejected and cannot be used again, the local tokens are cleared and "Sign-in expired" is reported.
- A successful sign-in followed by HTTP 403 on calls means this subscription tier cannot use the API (`ModelError.AccountPlanNotAllowed`). It is not retried; the detail page and the task outcome both suggest using an xAI API key instead.
- Signing out only clears the tokens on this phone. The grant in the xAI account has to be revoked in xAI's account settings (there is no public revocation endpoint).

## OpenRouter (official OAuth PKCE)

This is OpenRouter's official sign-in for third-party apps (docs: https://openrouter.ai/docs/use-cases/oauth-pkce). The result is a regular OpenRouter API key.

- Loopback callback: `LoopbackCallback` listens on a free port chosen by the system on `127.0.0.1`, and the callback URL is `http://localhost:<port>/auth/callback` (OpenRouter accepts any port for loopback callbacks).
- The system browser opens `https://openrouter.ai/auth?callback_url=…&code_challenge=…&code_challenge_method=S256&key_label=Ezer&state=…`. The verifier is generated fresh each time and stays on the phone.
- The callback returns `code` and `state`. A mismatched state gets a 400 and waiting continues; a callback with neither code nor state (the user declined on the authorization page) counts as not granted.
- `POST https://openrouter.ai/api/v1/auth/keys` with JSON `{code, code_verifier, code_challenge_method: "S256"}` returns `key`. 403 means a wrong code or verifier, or an expired code (10 minutes); 400 means a mismatched challenge method. On error only the status code is kept, not the body. The result page is returned to the browser only after the exchange.
- Storage: saved as an OpenAI-compatible provider using the OpenRouter preset (`https://openrouter.ai/api/v1`). The key is encrypted with `KeyCipher` in `provider-keys.json` like any other API key, and the provider records `signIn = "openrouter"` (`services[].signIn` in `providers.json`) so the detail page shows it as an account sign-in. The signed-in OpenRouter and one with a user-entered key are separate providers (the signed-in one is listed as "OpenRouter (account)"); signing in never replaces a key the user entered, and signing in again only updates the signed-in one. Listing models and calls work the same as with an entered key.
- Signing out deletes only the key on this phone and keeps the provider, models and roles. The UI points to OpenRouter's Keys page (`https://openrouter.ai/settings/keys`) to delete the key named Ezer.

## Not supported

### Claude subscription

Anthropic states that its OAuth is only for its own apps. Third-party products must use a Console API key or cloud provider credentials, and may neither offer Claude.ai sign-in nor route subscription quota to their own requests. Ezer keeps using the Anthropic preset with an API key.

### MiniMax account

MiniMax's official docs offer no OAuth for third-party apps: there is no way for third parties to register a client and no public client_id for third-party use. Every account sign-in approach available borrows a client registered by someone else, which Ezer does not do. The legitimate path MiniMax documents for third-party tools is a Token Plan (Coding Plan) API key; use the MiniMax preset in Ezer with that key.

### Google account (Gemini)

Google does not allow third-party software to borrow the OAuth clients of its own tools to reach its backend. Third parties must use an AI Studio or Vertex AI API key. Ezer keeps using the Gemini preset with an API key.
