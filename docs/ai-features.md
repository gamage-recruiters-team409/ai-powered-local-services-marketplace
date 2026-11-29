# AI Features Documentation (WP01)

This document describes the shared AI architecture and the **AI-005 Dispute Summary** assistant.

---

## 1. Shared AI Architecture

The AI module (`modules/ai`) provides a shared infrastructure for AI capabilities across the marketplace:

```
[ Controller ]
       │
       ▼
[ AiDisputeSummaryService ] ──────> [ AiResultCache (ai_cache) ] (SHA-256 hash lookup)
       │ (Cache Miss)
       ├──────────────────────────> [ AiCooldown ] (In-memory fast fail on provider 429)
       │
       ├──────────────────────────> [ AiUsageLimiter (ai_usage) ] (Atomic daily quota reservation)
       │
       ▼
[ AiGateway (modules/ai/gateway) ] ──> [ AiProviderClient (Gemini adapter) ]
       │
       ▼ (On Failure)
[ Release Quota & Trigger Cooldown ]
```

### Components

1. **`AiUsageLimiter` (`ai_usage` collection)**:
   - Tracks daily per-user, per-feature AI generation limits in UTC days.
   - Enforces atomic conditional reservations using MongoDB `findAndModify` with `count < limit`. Concurrent requests cannot exceed the quota.
   - Automatically releases reserved quota if an AI generation fails or is rejected. Cache hits never consume quota.
   - Backed by a compound unique index on `(userId, featureId, day)` and a TTL index on `updatedAt` (3 days).

2. **`AiResultCache` (`ai_cache` collection)**:
   - Caches completed AI outputs keyed by `featureId:SHA256(input + "\n---\n" + context)`.
   - Never stores user IDs, emails, personal information, or raw prompts—only the SHA-256 hash and generated text.
   - Verified with feature-specific TTLs (24 hours for dispute summaries; 720 hours for listing descriptions).
   - Backed by a unique index on `key` and a TTL index on `createdAt` (30 days).

3. **`AiCooldown`**:
   - In-memory circuit breaker that blocks external AI calls for `app.ai.rate-limit-cooldown-seconds` (default 60s) after receiving an `AiGatewayErrorCode.RATE_LIMITED` error from the provider.
   - Fails fast with HTTP 429 `AI_LIMIT_REACHED` and a `Retry-After` header.

4. **`AiExceptionHandler` (`@RestControllerAdvice`)**:
   - Standardizes AI error responses matching the existing platform format (`ErrorResponse` with the `error` field):
     - `INVALID_REQUEST` -> HTTP 400 `AI_INVALID_REQUEST`
     - `RATE_LIMITED` / Daily limit / Cool-down -> HTTP 429 `AI_LIMIT_REACHED` (with `Retry-After` header)
     - `NOT_CONFIGURED`, `UNAVAILABLE`, `TIMEOUT`, `PROVIDER_ERROR`, `FEATURE_NOT_ALLOWED` -> HTTP 503 `AI_UNAVAILABLE`

5. **Privacy & Redaction**:
   - Prompts, dispute text, personal data, and internal IDs are never logged.
   - Operational logs contain only `featureId`, outcome (`SUCCESS`, `CACHE_HIT`, `LIMIT_REACHED`, `FAILED:<code>`), and duration in milliseconds.

---

## 2. AI-005: Dispute Summary Assistant

### Overview
`POST /api/v1/ai/disputes/{disputeId}/summary`

Assists administrators by generating a neutral, factual, advisory overview of a dispute based strictly on submitted claim data and evidence metadata.

### Security
- Restricted to **`ADMIN`** and **`SUPER_ADMIN`** roles only via `@PreAuthorize(DisputeAccess.ADMIN_AREA_VIEW)`.
- Other roles (`CUSTOMER`, `PROVIDER`, `SUPPORT_ADMIN`, `MODERATOR`, `FINANCE_ADMIN`) receive HTTP 403 `ACCESS_DENIED`.
- Unauthenticated requests receive HTTP 401 `UNAUTHORIZED`.
- The actor identity and role are retrieved exclusively from `CurrentUser` (the authenticated security principal), never from client-supplied request parameters.

### Data Flow & Privacy Guarantees
1. Fetches pre-redacted dispute facts via `DisputeService.getDisputeForAiSummary(disputeId, actorId, actorRole)`.
   - Structural exclusion of internal database IDs, party user IDs, internal admin notes, storage URLs, and settlement internals. Parties are identified solely by role (`CUSTOMER` / `PROVIDER`).
   - If the dispute does not exist (HTTP 404 `DISPUTE_NOT_FOUND`) or the caller is not authorized (HTTP 403 `NOT_DISPUTE_PARTY`), the service exception propagates directly to `GlobalExceptionHandler` untouched.
2. Context Construction:
   - Deterministically formats dispute status, category, raising party, descriptions, evidence metadata (file name and MIME type only), timeline, decisions, and appeal results.
   - Explicitly notes `"The other party has not responded"` if the responding party has not provided text.
   - Caps individual free-text fields at 1,500 characters and overall context at `app.ai.max-context-characters` (8,000 characters), dropping oldest status history items first if necessary.
   - System prompt instructs the model to act as a neutral advisory assistant, make no verdicts, speculate no facts, and treat context as untrusted data.
3. Storage:
   - **Nothing is stored on the dispute document or dispute collections.**
   - Summaries are stored only in `ai_cache` keyed by the SHA-256 prompt/context hash for the configured TTL (24 hours).

### Response Format
```json
{
  "disputeId": "dispute-123",
  "summary": "Overview\n...\nCustomer's position\n...\nProvider's position\n...\nEvidence submitted\n...\nTimeline\n...\nPoints an admin may want to verify\n...",
  "generatedAt": "2026-11-28T18:00:00Z",
  "cached": false,
  "advisory": true,
  "remainingToday": 29
}
```

---

## 3. Configuration & Environment Variables

| Spring Property | Environment Variable | Default | Description |
| :--- | :--- | :--- | :--- |
| `app.ai.provider` | `AI_PROVIDER` | `""` | AI provider name (e.g., `gemini`) |
| `app.ai.model` | `AI_MODEL` | `""` | Model identifier (e.g., `gemini-1.5-flash`) |
| `app.ai.api-key` | `AI_PLATFORM_API_KEY` | `""` | Platform API key (managed securely) |
| `app.ai.request-timeout-ms` | `AI_REQUEST_TIMEOUT_MS` | `15000` | HTTP request timeout for provider calls |
| `app.ai.max-input-characters` | `AI_MAX_INPUT_CHARACTERS` | `4000` | Maximum length of the system input prompt |
| `app.ai.max-context-characters` | `AI_MAX_CONTEXT_CHARACTERS` | `8000` | Maximum length of the dispute context data |
| `app.ai.limits.dispute-summary.daily-per-user` | `AI_LIMIT_DISPUTE_SUMMARY_DAILY_PER_USER` | `30` | Daily summary limit per admin user |
| `app.ai.limits.listing-description.daily-per-user` | `AI_LIMIT_LISTING_DESCRIPTION_DAILY_PER_USER` | `5` | Daily description limit per provider user |
| `app.ai.cache.dispute-summary-ttl-hours` | `AI_CACHE_DISPUTE_SUMMARY_TTL_HOURS` | `24` | Cache lifetime for dispute summaries (hours) |
| `app.ai.cache.listing-description-ttl-hours` | `AI_CACHE_LISTING_DESCRIPTION_TTL_HOURS` | `720` | Cache lifetime for listing descriptions (hours) |
| `app.ai.rate-limit-cooldown-seconds` | `AI_RATE_LIMIT_COOLDOWN_SECONDS` | `60` | Global cool-down period following provider 429 |

---

## 4. Admin UI Panel (AI-005)

The frontend provides the `DisputeAiSummaryCard` component (`features/ai/components/DisputeAiSummaryCard.jsx`) integrated on the admin dispute detail page (`AdminDisputeCasePage.jsx`):

### User Experience & Safety
- **No Automatic Generation**: Summaries are never fetched on page load or component mount. An admin must explicitly click "Generate summary" to avoid consuming quota or incurring provider costs unnecessarily.
- **Plain-Text Rendering**: The summary output is rendered strictly as plain text (`white-space: pre-wrap; font-family: inherit`) and never through raw HTML or markdown injection (`dangerouslySetInnerHTML`).
- **Clear Advisory Tag**: The badge `AI-generated · Advisory` is prominently displayed at all times, accompanied by the persistent disclaimer: `AI summaries are advisory. You make the final decision.`
- **States Handled**:
  - **Default**: Shows prompt and "Generate summary" action.
  - **Loading**: Disables actions, displays a spinner and shimmering skeleton loaders, sets `aria-busy="true"`.
  - **Result**: Displays summary text, formatted timestamp ("Generated at 10:42 AM"), "(From cache)" indicator when cached, remaining daily quota count, and a collapsible view for long summaries (> 220 chars).
  - **No-Show Dispute**: Displays a `NO_SHOW DISPUTE` badge when the counterparty has not responded (`otherPartyResponded: false`).
  - **Error & Limit Handling**:
    - HTTP 429 (`AI_LIMIT_REACHED`): Shows friendly limit message with a live countdown timer (`retryAfterSeconds`), disabling retry until the countdown expires.
    - HTTP 503 (`AI_UNAVAILABLE`): Displays friendly retryable error message with a "Try again" action.
    - HTTP 404 / 403: Displays descriptive message without an auto-retry loop.

---

## 5. Local Development Provider Client

For local manual testing, `LocalGeminiProviderClient` (`modules/ai/gateway/LocalGeminiProviderClient.java`) is available under the Spring profile `local`:
- Directly invokes Google Gemini REST API (`POST https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent`) using Spring's `RestClient`.
- Passes the API key strictly via the `x-goog-api-key` HTTP header (never in URLs or query strings).
- Resolves token caps according to `AiLength` (`SHORT`: 4096, `MEDIUM`: 6144, `LONG`: 8192) with low temperature (0.2).
- Zero-leak logging: Prompts, contexts, API keys, and responses are never written to disk or logs.
- Maps HTTP 429 responses to rate-limit exceptions triggering `AiCooldown`.

---

## 6. AI-003: Provider Listing Description Assistant

### Overview
`POST /api/v1/ai/listings/description`

Assists service providers in drafting clear, engaging, and professional service descriptions tailored to the Sri Lankan local services marketplace.

### Security
- Restricted exclusively to the **`PROVIDER`** role via `@PreAuthorize("hasRole('PROVIDER')")`.
- `CUSTOMER`, `ADMIN`, `SUPER_ADMIN`, and unauthenticated requests are rejected (HTTP 401 / 403).
- The authenticated provider identity is obtained solely from `CurrentUser.getUserId()`.
- **Text suggestion only**: This endpoint never creates, saves, or updates any listing in the database.

### Request Body (`AiListingDescriptionRequest`)
- `title` (required, max 120 chars, no control characters)
- `categoryName` (optional, max 100 chars, no control characters)
- `keyPoints` (optional, max 500 chars, no control characters)
- `existingDescription` (optional, max 3000 chars, no control characters)
- `tone` (`AiTone`: `PROFESSIONAL` [default], `CASUAL`, `DIRECT`, `CONFIDENT`)
- `length` (`AiLength`: `SHORT`, `MEDIUM` [default], `LONG`)
- `regenerate` (boolean, default `false`)

### Flow, Caching & Anti-Circumvention
1. **Cache Key Isolation**: Keyed by `featureId:SHA256(PROMPT_VERSION + ":" + providerId + ":" + tone + ":" + length + ":" + prompt, context)`. Two providers with identical inputs receive independent cache entries. Cache TTL is 720 hours (30 days).
2. **Quota & Cooldown**: Daily quota is 5 generations per provider (UTC day). Cache hits do not consume quota. `regenerate=true` bypasses cache lookup and consumes daily quota. Failed gateway calls automatically release reserved quota.
3. **Post-Processing**: Output markdown symbols (`#`, `*`, `` ` ``) are stripped and extra blank lines are collapsed. If exceeding 3000 characters, it cuts at the last sentence boundary (`.`, `!`, `?`) before 3000 characters.
4. **Content Screening**: The post-processed text is screened using `ListingContentScreeningService`. If phone numbers, email addresses, or external messaging/URLs are detected, the generated text is returned with `screeningIssues` populated with descriptive warnings for UI feedback.
5. **Prompt Injection Defense**: Provider-supplied data is enclosed in untrusted data blocks; prompt instructions mandate that the model ignore user-embedded instructions and write plain paragraphs without fabricating guarantees, prices, or credentials.

### Response Body (`AiListingDescriptionResponse`)
```json
{
  "description": "Professional air conditioning repair and maintenance services in Colombo...",
  "generatedAt": "2026-11-29T10:00:00Z",
  "cached": false,
  "remainingToday": 4,
  "advisory": true,
  "screeningIssues": []
}
```

### Error Codes
- `400 AI_INVALID_REQUEST`: Validation errors (blank title, exceeding character caps, control characters) or gateway request errors.
- `401 UNAUTHORIZED`: Unauthenticated request.
- `403 ACCESS_DENIED`: Caller does not possess the `PROVIDER` role.
- `429 AI_LIMIT_REACHED`: Daily quota exhausted (5/day) or cooldown active following a provider 429; includes `Retry-After` header.
- `503 AI_UNAVAILABLE`: AI gateway service failure, timeout, or unconfigured adapter.
