# ASTRA — Central AI Platform

ASTRA is the shared AI API for ASTRA Android and YouTube AI Creator.

## Architecture
- `worker/index.js` is the central Cloudflare Worker gateway.
- `GET /health` reports non-sensitive service status.
- `POST /v1/chat/completions` accepts OpenAI-compatible chat messages.
- Android and YouTube Creator use separate app credentials.
- Provider API keys stay in Cloudflare Worker secrets.
- Only routes explicitly marked `enabled: true` and `free: true` are eligible. Paid models are never a fallback.
- Managed app keys are stored in D1 as SHA-256 hashes; the plaintext key is shown only once.

## Managed API keys (new)
Create a Cloudflare D1 database, bind it to the Worker using binding name `DB`, and apply `migrations/0001_api_keys.sql`. For example, from the repository root:

```bash
npx wrangler d1 create astra-api-keys
# Copy the returned database_id into wrangler.toml under [[d1_databases]].
npx wrangler d1 execute astra-api-keys --remote --file=migrations/0001_api_keys.sql
npx wrangler secret put ASTRA_ADMIN_TOKEN
```

Add this binding to `wrangler.toml` using the real ID returned by Cloudflare (do not commit credentials):
```toml
[[d1_databases]]
binding = "DB"
database_name = "astra-api-keys"
database_id = "YOUR_REAL_D1_DATABASE_ID"
```

Set a long random `ASTRA_ADMIN_TOKEN` secret. Never put it in the Android app, YouTube Creator frontend, or source control.

Admin endpoints (all require `Authorization: Bearer ASTRA_ADMIN_TOKEN`):
- `POST /v1/admin/keys` JSON: `{"app":"ASTRA_ANDROID","label":"My Android app","requestLimit":10000}`. Use `YOUTUBE_AI_CREATOR` for Creator. Omit `requestLimit` for no lifetime request cap.
- `GET /v1/admin/keys` lists key metadata, status and counts. It never returns key material.
- `POST /v1/admin/keys/{id}/revoke` immediately revokes a key.
- `GET /v1/admin/usage?keyId={id}` shows recent request/provider/status events (up to 500).

The create response contains `apiKey` once. Copy it directly into the corresponding backend secret store. If lost, revoke and create a replacement. Keep YouTube Creator's key on its server, not in browser JavaScript or a public repo. The legacy `ASTRA_ANDROID_TOKEN` and `YOUTUBE_CREATOR_TOKEN` Worker secrets continue to work during migration.

## Cloudflare deployment
1. Deploy `worker/index.js` using `wrangler.toml`.
2. Add Worker secrets: `ASTRA_ADMIN_TOKEN`, provider API keys matching each route's `keyBinding`; keep legacy app tokens only during migration.
3. Set `ALLOWED_ORIGINS` to exact permitted browser origins.
4. Set `FREE_PROVIDERS_JSON` to a JSON array of currently verified free routes.

Example route template (verify provider terms, quota and model ID before enabling):
```json
[{"name":"Free provider route","enabled":true,"free":true,"baseUrl":"https://provider.example/v1/chat/completions","keyBinding":"EXAMPLE_PROVIDER_API_KEY","model":"CURRENT_FREE_MODEL_ID"}]
```
Routes are tried in order. Failures and exhausted quotas fall through to the next enabled free route. Free-tier quotas and terms can change; no paid fallback is allowed.

## Chat API
```http
POST /v1/chat/completions
Authorization: Bearer YOUR_APP_SPECIFIC_KEY
Content-Type: application/json
```
```json
{"messages":[{"role":"system","content":"You are ASTRA."},{"role":"user","content":"Hello"}]}
```
The response follows OpenAI chat-completions structure.

## Security / rollout
- Never commit provider credentials, admin secrets or app tokens.
- A bearer token in a mobile app can be extracted from a compromised device. Use key revocation, limits, HTTPS and a server-mediated sign-in/session exchange for production.
- Usage records store app, provider, status and timestamps, not prompts or completions.
- Keep the existing YouTube Gemini worker intact until ASTRA is deployed, keys are provisioned, and Creator is migrated and tested.
- Paid models remain disabled unless the owner explicitly approves a separate change.
