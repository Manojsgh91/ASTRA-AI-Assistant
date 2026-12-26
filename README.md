# ASTRA — Central AI Platform

ASTRA is the shared AI API for the ASTRA Android assistant and YouTube AI Creator.

## Architecture
- `worker/index.js` is the central Cloudflare Worker gateway.
- `GET /health` reports non-sensitive service status.
- `POST /v1/chat/completions` accepts OpenAI-compatible chat messages.
- Android and YouTube Creator use separate bearer credentials.
- Provider API keys stay in Cloudflare Worker secrets.
- Only routes explicitly marked `enabled: true` and `free: true` are eligible. Paid models are never a fallback.

## Cloudflare deployment
1. Create a Worker named `astra-ai-gateway`.
2. Deploy `worker/index.js` using `wrangler.toml`.
3. Add Worker secrets in Cloudflare:
   - `ASTRA_ANDROID_TOKEN`: random token for ASTRA Android.
   - `YOUTUBE_CREATOR_TOKEN`: a different random token for YouTube AI Creator.
   - Provider API key secrets matching each route's `keyBinding`.
4. Set `ALLOWED_ORIGINS` to exact permitted browser origins.
5. Set `FREE_PROVIDERS_JSON` to a JSON array of currently verified free routes.

Example route template (verify the provider's current terms, quota and model ID before enabling):
```json
[
  {
    "name": "Free provider route",
    "enabled": true,
    "free": true,
    "baseUrl": "https://provider.example/v1/chat/completions",
    "keyBinding": "EXAMPLE_PROVIDER_API_KEY",
    "model": "CURRENT_FREE_MODEL_ID"
  }
]
```

Routes are tried in order. Failures and exhausted quotas fall through to the next enabled free route. If none works, ASTRA returns HTTP 503. It never falls back to paid models. Free tiers, quotas, model IDs and terms change over time.

## API
```http
POST /v1/chat/completions
Authorization: Bearer YOUR_APP_SPECIFIC_TOKEN
Content-Type: application/json
```
```json
{
  "messages": [
    {"role": "system", "content": "You are ASTRA."},
    {"role": "user", "content": "Hello"}
  ]
}
```
The response follows the OpenAI chat-completions structure.

## Security and rollout
- Never commit provider credentials or app tokens.
- Never place provider keys in Android or browser JavaScript.
- A bearer token stored in a mobile app can be extracted from a compromised device. These app tokens are an interim MVP mechanism; production should add user sign-in, short-lived scoped sessions, revocation, rate limiting and usage monitoring.
- This first gateway separates client credentials and validates requests, but does not yet implement user accounts or durable per-user quotas.
- Keep the existing YouTube Gemini worker intact until ASTRA is deployed, credentials are configured, and the Creator client is migrated and tested.
- Paid models remain disabled unless the owner explicitly approves a separate change.
