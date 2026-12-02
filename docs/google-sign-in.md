# Google Sign-In (Backend)

## Configuration

- **Property:** `google.client-id=${GOOGLE_CLIENT_ID:}` in `backend/src/main/resources/application.properties`
- **Env var:** `GOOGLE_CLIENT_ID` (public Google OAuth 2.0 Web Client ID; no client secret is used for ID token verification).
- If `GOOGLE_CLIENT_ID` is blank, the application still starts normally and `POST /api/v1/auth/google` returns `503 GOOGLE_SIGN_IN_UNAVAILABLE`.

## Endpoint Contract

- **URL:** `POST /api/v1/auth/google` (public, in `SecurityConfig.PUBLIC_ENDPOINTS`, rate-limited per client IP via `RateLimitService.checkGoogle`)
- **Request Body:**
  ```json
  {
    "idToken": "<Google ID token JWT>",
    "role": "CUSTOMER",
    "acceptedTerms": true,
    "policyVersion": "1.0"
  }
  ```
  - `idToken` (required, max 4096 chars)
  - `role` (optional: `CUSTOMER` or `PROVIDER`; required for new accounts)
  - `acceptedTerms` (optional boolean; `true` required for new accounts)
  - `policyVersion` (optional string, max 20 chars; required for new accounts)
- **Success Response (`200 OK`):** Same `AuthResponse` shape as `/api/v1/auth/login` (`accessToken`, `refreshToken`, `tokenType`, `expiresIn`, `user`, `mustChangePassword`).

## Error Codes

| HTTP Status | Error Code | Meaning |
| :--- | :--- | :--- |
| `400` | `VALIDATION_FAILED` | Missing/invalid `idToken` or invalid normalized name |
| `400` | `PASSWORD_NOT_SET` | Google-only user (`passwordHash == null`) attempted `changePassword` or `deactivateAccount` before setting a password via Forgot Password |
| `401` | `GOOGLE_TOKEN_INVALID` | Token signature, `alg` (must be `RS256`), `iss`, `aud`, `exp`, `sub`, `email`, or `email_verified=true` check failed |
| `403` | `GOOGLE_SIGN_IN_NOT_ALLOWED` | Admin/super-admin accounts cannot sign in with Google |
| `403` | `ACCOUNT_SUSPENDED` / `ACCOUNT_DEACTIVATED` / `ACCOUNT_LOCKED` / `EMAIL_NOT_VERIFIED` | Account status restrictions matching password login |
| `409` | `GOOGLE_SIGNUP_REQUIRED` | New user has not yet supplied `role`, `acceptedTerms=true`, and `policyVersion` |
| `429` | `RATE_LIMITED` | Client IP exceeded the `google` rate-limit bucket |
| `503` | `GOOGLE_SIGN_IN_UNAVAILABLE` | `google.client-id` is not configured |

## Account-Linking Rules

1. **Matched by `googleId` (`sub`)**: Applies standard account-status checks and issues tokens.
2. **Matched by normalized `email`**:
   - Admin roles are rejected (`403 GOOGLE_SIGN_IN_NOT_ALLOWED`).
   - `SUSPENDED`, `DEACTIVATED`, and unexpired `LOCKED` accounts are rejected.
   - Links `googleId = sub`.
   - If the local account was **unverified** (`!emailVerified` or `PENDING_VERIFICATION`): marks `emailVerified = true`, activates `PENDING_VERIFICATION -> ACTIVE`, clears `passwordHash` (`null`), and revokes all active auth tokens to prevent pre-registration account takeover.
   - If the local account was **already verified**: keeps `passwordHash` intact.
3. **New account**: Requires `role` (`CUSTOMER` or `PROVIDER`), `acceptedTerms = true`, and `policyVersion`. Creates an `ACTIVE`, `emailVerified = true` user with `phone = null` and `passwordHash = null`.

## Index Migration

See [docs/db-migrations/2026-12-users-google-id-partial-index.md](db-migrations/2026-12-users-google-id-partial-index.md) and [docs/db-migrations/users-google-id-index.js](db-migrations/users-google-id-index.js).


### Non-Authoritative Email Handling (`GOOGLE_EMAIL_NOT_AUTHORITATIVE`)
- **403 `GOOGLE_EMAIL_NOT_AUTHORITATIVE`**: Returned when `email_verified=true` is present on a non-`gmail.com` email without a matching `hd` (Google Workspace hosted domain) claim, before any email lookup or account creation.
- **Follow-up**: A future "link Google from account settings" or email-verification-link flow could allow non-authoritative emails after independent ownership verification.
