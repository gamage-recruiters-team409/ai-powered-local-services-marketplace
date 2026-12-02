# AI features configuration

## Gemini provider adapter

- Set these variables in `backend/.env`:

  ```properties
  AI_PROVIDER=gemini
  AI_MODEL=gemini-3.5-flash
  AI_PLATFORM_API_KEY=your-local-key
  AI_REQUEST_TIMEOUT_MS=30000
  ```

- Use `gemini-3.5-flash` as the primary model. If it returns `503 UNAVAILABLE` under high demand, switch to `gemini-3.5-flash-lite`, which was verified working during local M6 testing.
- The code default remains `AI_REQUEST_TIMEOUT_MS=15000`; `.env.example` uses `30000`, and `60000` is recommended when 3.x models are overloaded.
- The adapter sends the key only in the `x-goog-api-key` header. Never put it in the URL, logs, exception messages, or committed files.
- Prompt text and full provider response bodies are never logged. Sanitized logs contain feature, model, status/outcome, and token-limit warnings only.
- Optional Spring properties: `app.ai.gemini.base-url`, `app.ai.gemini.max-output-tokens-short`, `app.ai.gemini.max-output-tokens-medium`, `app.ai.gemini.max-output-tokens-long`.
- The adapter bean is selected only when `app.ai.provider` is `gemini`. This Spring Boot version's `@ConditionalOnProperty` has no `ignoreCase` attribute, so case-insensitive selection uses `@ConditionalOnProperty(name = "app.ai.provider")` plus `@ConditionalOnExpression`.
- Kalana's local `AiProviderClient` implementation must be removed or disabled before running with Gemini. `DefaultAiGateway` calls `ObjectProvider<AiProviderClient>.getIfAvailable()` and maps ambiguous or missing adapters to `UNAVAILABLE`.
- TODO (not implemented in M6): define two-key logic for primary/backup `AI_PLATFORM_API_KEY` rotation before enabling multi-key behavior.

## Per-user Gemini API keys

- Signed-in customers, providers, and admins can save their own Gemini key. The key is encrypted at rest with AES-256-GCM and is used only when that user calls semantic search.
- Endpoints (all require authentication):
  - `GET /api/v1/users/me/ai-key` — returns `{ configured, hint, updatedAt }`; the raw key is never returned.
  - `PUT /api/v1/users/me/ai-key` — body `{ apiKey }`; stores the encrypted key and a masked hint such as `****abcd`.
  - `DELETE /api/v1/users/me/ai-key` — removes the stored key.
- Set a dedicated encryption secret in production:

  ```properties
  AI_USER_KEY_ENCRYPTION_SECRET=replace-with-a-long-random-secret
  ```

  The cipher falls back to `app.jwt.secret` when the dedicated secret is blank. Changing the secret makes existing stored keys undecryptable; users must re-enter them.
- The `/search/ai` page prompts signed-out visitors to sign in and prompts signed-in users without a key to add one. The prompt links to Google AI Studio and offers classic search as an alternative. The profile page also exposes add/replace/remove controls.
- The semantic endpoint remains public for compatibility (D2), but the frontend only calls it from the authenticated AI page when the user has a saved key. Requests with no per-user key fall back to the configured platform key; if no platform key is configured, AI falls back to deterministic keyword results.
- Keys are never logged, returned, persisted in browser storage, or included in prompts.

## WP04 M6 semantic search and ranking

### Endpoints

- `POST /api/v1/search/semantic` — public AI-assisted search. Request: `{ query, location?, page?, size? }`. Defaults: `page=0`, `size=20`, max `size=24`.
- `GET /api/v1/search` — public keyword/filter search. Supports `q`, `location`, `category`, `minPrice`, `maxPrice`, `minRating`, `latitude`, `longitude`, `radiusKm`, `availableDate`, `verified`, `sort`, `page`, and `size`. Defaults: `page=0`, `size=20`, max `size=24`. Sorts: `recommended`, `price_asc`, `price_desc`, `best_match`, `rating`, `distance`, `newest`; `distance` requires coordinates.
- `GET /api/v1/search/recommendations` — authenticated recommendation endpoint using recent booking history and a rating-ranked fallback.
- `POST /api/v1/search/comparison-summary` — public AI comparison summary for 2-3 listing ids. Request: `{ listingIds }`; response: `{ summary, status, listingIds }`.

### AI features

- `AI-001` (`SEMANTIC_SEARCH`): strict JSON intent extraction only. No embeddings/vector DB. Output fields: `normalizedQuery`, `filters.category|location|maxPrice|verified|minRating|date`, `assumptions`, `unsupported`.
- `AI-006` (`SMART_RANKING`): optional AI re-rank behind `app.ai.ranking.enabled=false`. AI may reorder only returned listing IDs; unknown/duplicate/malformed IDs keep deterministic rule ranking.
- `AI-002` recommendations: authenticated recommendations from the customer's recent booking categories, excluding already-booked providers, with a top-rated fallback. Response includes `results` and a `basis` explanation.
- `FR-CMP-005` (`COMPARISON_SUMMARY`): AI-generated comparison summary for 2-3 approved public listings. The model receives only sanitised listing/provider fields; email and phone patterns are redacted. Unknown/provider-ineligible selections are rejected before any AI call.

### Fallback and safety

- Semantic AI timeout defaults to `20` seconds via `app.ai.semantic.timeout-seconds` / `AI_SEMANTIC_TIMEOUT_SECONDS`. Keep it above `app.ai.request-timeout-ms`; timeout, AI failure, invalid JSON, or rate limit returns HTTP 200 with keyword/filter results and rule ranking.
- `interpretation.status` and comparison `status` values: `APPLIED`, `FALLBACK`, `FALLBACK_RATE_LIMITED`.
- Never log or return raw prompts, raw model output, or API keys. Error messages do not echo model text.
- No customer PII, names, phones, emails, or addresses are sent to the model. Semantic prompt includes only length-capped query text and enum/scalar values; email/phone patterns are redacted before AI.
- Only ACTIVE/published listings and approved providers are returned. Semantic search forces `verified=true`; comparison summary validates every selected listing is public and its provider is approved. Approved status is read from an approved-only projection so legacy verification documents fail closed instead of breaking search.
- Provider rating and listing rating remain separate concepts; ranking reasons must not present availability unless a real signal exists.

### Rate limits and config

- `app.ai.semantic.timeout-seconds` / `AI_SEMANTIC_TIMEOUT_SECONDS` (default `20`)
- `app.ai.semantic.rate-limit.enabled` / `AI_SEMANTIC_RATE_LIMIT_ENABLED` (default `true`)
- `app.ai.semantic.rate-limit.max-requests` / `AI_SEMANTIC_RATE_LIMIT_MAX_REQUESTS` (default `10`)
- `app.ai.semantic.rate-limit.window-minutes` / `AI_SEMANTIC_RATE_LIMIT_WINDOW_MINUTES` (default `1`)
- `app.ai.semantic.budget.max-requests` / `AI_SEMANTIC_GLOBAL_MAX_REQUESTS` (default `120`)
- `app.ai.semantic.budget.window-minutes` / `AI_SEMANTIC_GLOBAL_WINDOW_MINUTES` (default `60`)
- `app.ai.ranking.enabled` / `AI_RANKING_ENABLED` (default `false`)
- `app.ai.comparison.timeout-seconds` / `AI_COMPARISON_TIMEOUT_SECONDS` (default `10`)

### Frontend

- `/search/ai`: AI-assisted discovery page with Gemini key status/setup, interpretation, ranking reasons, and unsupported/assumption chips. Natural-language queries are not persisted in `localStorage`.
- Profile settings include Gemini key add/replace/remove controls with setup instructions.
- `/search`: classic search supports query params, overlay, recent searches (`service+location` only, max 5, Clear all), category page links, mobile filter drawer, backend-supported filters/sorts, distance/radius, availability date, and provider recommendations.
- The compare modal includes an AI comparison summary for 2-3 live results, with a deterministic local summary when AI is unavailable, rate limited, or previewing fixtures.
- `/categories`: category browsing page using public `GET /api/v1/categories`.
- Classic live search now supports distance/radius and availability-date filtering. Semantic interpretation still does not infer distance or availability date and continues to disclose those as unsupported assumptions.
