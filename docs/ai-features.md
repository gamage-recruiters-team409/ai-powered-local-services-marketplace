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
