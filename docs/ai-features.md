# AI features configuration

## Gemini provider adapter

- Set these variables in `backend/.env`:

  ```properties
  AI_PROVIDER=gemini
  AI_MODEL=gemini-3.5-flash
  AI_PLATFORM_API_KEY=your-local-key
  AI_REQUEST_TIMEOUT_MS=30000
  ```

- Use `gemini-3.5-flash`; `gemini-2.5-flash` returned `404` from `generateContent` with the team key. If 3.5-flash is overloaded or slow, use fallback `gemini-3.5-flash-lite`.
- The code default remains `AI_REQUEST_TIMEOUT_MS=15000`; `.env.example` uses `30000`, and `60000` is recommended when 3.x models are overloaded.
- The adapter sends the key only in the `x-goog-api-key` header. Never put it in the URL, logs, exception messages, or committed files.
- Prompt text and full provider response bodies are never logged. Sanitized logs contain feature, model, status/outcome, and token-limit warnings only.
- Optional Spring properties: `app.ai.gemini.base-url`, `app.ai.gemini.max-output-tokens-short`, `app.ai.gemini.max-output-tokens-medium`, `app.ai.gemini.max-output-tokens-long`.
- The adapter bean is selected only when `app.ai.provider` is `gemini`. This Spring Boot version's `@ConditionalOnProperty` has no `ignoreCase` attribute, so case-insensitive selection uses `@ConditionalOnProperty(name = "app.ai.provider")` plus `@ConditionalOnExpression`.
- Kalana's local `AiProviderClient` implementation must be removed or disabled before running with Gemini. `DefaultAiGateway` calls `ObjectProvider<AiProviderClient>.getIfAvailable()` and maps ambiguous or missing adapters to `UNAVAILABLE`.
- TODO (not implemented in M6): define two-key logic for primary/backup `AI_PLATFORM_API_KEY` rotation before enabling multi-key behavior.

## WP04 M6 semantic search and ranking

### Endpoints

- `POST /api/v1/search/semantic` — public AI-assisted search. Request: `{ query, location?, page?, size? }`. Defaults: `page=0`, `size=20`, max `size=24`.
- `GET /api/v1/search` — existing public keyword/filter search. Additive M6 support: `sort=best_match`, `category`, and `maxPrice`. Legacy default size remains `12`.

### AI features

- `AI-001` (`SEMANTIC_SEARCH`): strict JSON intent extraction only. No embeddings/vector DB. Output fields: `normalizedQuery`, `filters.category|location|maxPrice|verified|minRating|date`, `assumptions`, `unsupported`.
- `AI-006` (`SMART_RANKING`): optional AI re-rank behind `app.ai.ranking.enabled=false`. AI may reorder only returned listing IDs; unknown/duplicate/malformed IDs keep deterministic rule ranking.
- `AI-002` assumption: Smart Ranking context panel is implemented through semantic interpretation/ranking explanation UI; no separate recommendation endpoint was added in M6.

### Fallback and safety

- AI timeout is 4 seconds. Timeout, AI failure, invalid JSON, or rate limit returns HTTP 200 with keyword/filter results and rule ranking.
- `interpretation.status` values: `APPLIED`, `FALLBACK`, `FALLBACK_RATE_LIMITED`.
- Never log or return raw prompts, raw model output, or API keys. Error messages do not echo model text.
- No customer PII, names, phones, emails, or addresses are sent to the model. Semantic prompt includes only length-capped query text and enum/scalar values; email/phone patterns are redacted before AI.
- Only ACTIVE/published listings and approved providers are returned. Semantic search forces `verified=true`.
- Provider rating and listing rating remain separate concepts; ranking reasons must not present availability unless a real signal exists.

### Rate limits and config

- `app.ai.semantic.rate-limit.enabled` / `AI_SEMANTIC_RATE_LIMIT_ENABLED` (default `true`)
- `app.ai.semantic.rate-limit.max-requests` / `AI_SEMANTIC_RATE_LIMIT_MAX_REQUESTS` (default `10`)
- `app.ai.semantic.rate-limit.window-minutes` / `AI_SEMANTIC_RATE_LIMIT_WINDOW_MINUTES` (default `1`)
- `app.ai.semantic.budget.max-requests` / `AI_SEMANTIC_GLOBAL_MAX_REQUESTS` (default `120`)
- `app.ai.semantic.budget.window-minutes` / `AI_SEMANTIC_GLOBAL_WINDOW_MINUTES` (default `60`)
- `app.ai.ranking.enabled` / `AI_RANKING_ENABLED` (default `false`)

### Frontend

- `/search/ai`: AI-assisted discovery page with interpretation, ranking reasons, and unsupported/assumption chips. Natural-language queries are not persisted in `localStorage`.
- `/search`: classic search now supports query params, overlay, recent searches (`service+location` only, max 5, Clear all), category page links, mobile filter drawer, and backend-supported `category`, `maxPrice`, and `best_match`.
- `/categories`: category browsing page using public `GET /api/v1/categories`.
- Distance/radius and availability-date filtering remain unsupported in live classic search and are disclosed in UI/interpretation.
