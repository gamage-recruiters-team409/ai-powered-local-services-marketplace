# WP07 – Configurable Provider Payout Policy

## 1. Purpose

The minimum amount for manual provider payout requests is configurable
at deployment level instead of being hardcoded in the payment domain,
request DTO, and frontend.

The default minimum remains LKR 5,000.00 to preserve existing behaviour.

## 2. Deployment Configuration

Spring Boot property:

```properties
app.payment.payout.minimum-amount=${PAYOUT_MINIMUM_AMOUNT:5000.00}
```

Environment variable:

```env
PAYOUT_MINIMUM_AMOUNT=5000.00
```

Example custom configuration:

```env
PAYOUT_MINIMUM_AMOUNT=7500.50
```

The environment variable must be supplied to the backend process.
Restart the backend after changing the configuration.

### Configuration Constraints

| Constraint                | Value                     |
| ------------------------- | ------------------------- |
| Supported currency        | LKR                       |
| Default minimum           | 5000.00                   |
| Smallest supported amount | 0.01                      |
| Largest supported amount  | 999999999999.99           |
| Maximum decimal places    | 2                         |
| Invalid configuration     | Application startup fails |

Invalid or unsupported monetary values are rejected during startup.

## 3. Provider Payout Policy API

### Endpoint

```http
GET /api/v1/provider/payouts/policy
Authorization: Bearer <access-token>
```

### Authorization

- Requires an authenticated user with the PROVIDER role.
- Unauthenticated requests return HTTP 401.
- Authenticated non-provider roles receive HTTP 403.
- Client-supplied policy values do not override server configuration.

### Successful Response

HTTP 200 OK

```json
{
  "currency": "LKR",
  "minimumAmount": 5000.0
}
```

Response caching is disabled using:

```http
Cache-Control: no-store
```

This endpoint is read-only and does not initiate payout requests,
modify balances, or create financial records.

## 4. Backend Enforcement

The backend is the authoritative source of the minimum payout amount.

For new payout requests:

1. Validate the request structure and authenticated provider identity.
2. Check whether the request key already identifies an existing payout.
3. Enforce the configured minimum for new requests.
4. Validate eligible earnings and existing financial restrictions.
5. Reserve eligible earnings and persist the payout transaction.

Requests below the configured minimum return:

- HTTP status: 400 Bad Request
- Error code: PAYOUT_BELOW_MINIMUM

Rejected requests must not leave partial payout records, allocations,
ledger entries, or balance changes.

Existing ownership, dispute hold, earnings eligibility, and payout
transaction rules remain applicable.

## 5. Idempotency and Recovery

A configuration change must not invalidate a previously accepted
payout request solely because its amount is below the new minimum.

For an existing request key:

- The original provider, amount, and currency must match.
- Existing reservation integrity checks remain applicable.
- The existing payout is returned when the retry is valid.
- Duplicate payout reservations and ledger entries are prevented.

For a new request key:

- The current configured minimum applies.
- Requests below the current minimum are rejected.

Frontend recovery storage validates the original request structure
without applying the current minimum threshold.

Unresolved requests retain their original request key and amount
during recovery.

## 6. Frontend Behaviour

The Provider Earnings page retrieves the current payout policy from
the authenticated policy endpoint.

The configured minimum is used for:

- Minimum payout information.
- Payout amount input placeholder.
- Amount validation.
- Available balance eligibility checks.
- New payout submission availability.

New payout requests are disabled when the policy or available balance
cannot be verified.

The frontend does not substitute an assumed minimum when policy
retrieval fails.

Previously unresolved payout requests remain eligible for recovery
using their original request key and amount.

The backend performs the final financial validation.

## 7. Verification

### Backend Configuration and Security Tests

Run from the backend directory:

```powershell
mvn "-Dtest=PayoutPropertiesTest,ProviderPayoutControllerTest,ProviderPayoutControllerSecurityTest,ProviderEarningsControllerSecurityTest,AdminPayoutControllerSecurityTest" "-DSKIP_DOCKER_TESTS=true" test
```

### Backend Financial Regression Tests

```powershell
mvn "-Dtest=PayoutTest,PayoutServiceTest,PayoutTransactionServiceTest" "-DSKIP_DOCKER_TESTS=true" test
```

### MongoDB Transaction Verification

The following command requires a running local MongoDB replica set
named wp07test on port 27018.

```powershell
mvn "-Dtest=PayoutTransactionMongoIntegrationTest" "-DSKIP_DOCKER_TESTS=true" "-Dwp07.test.mongo.uri=mongodb://127.0.0.1:27018/?replicaSet=wp07test" test
```

The integration tests use isolated test databases.

Verified scenarios include:

- Default and custom minimum thresholds.
- Exact minimum boundary validation.
- Rejection below the configured minimum.
- Transaction rollback without partial financial records.
- Successful payout reservation.
- Balance and ledger integrity.
- Idempotent retry after a minimum threshold increase.

### Frontend Regression Tests

Run from the repository root:

```powershell
npm --prefix frontend test -- src/features/payments-earnings/__tests__/paymentsEarningsApi.test.js src/features/payments-earnings/__tests__/payoutRequestStorage.test.js src/features/payments-earnings/__tests__/ProviderEarningsPage.test.jsx
```

Verified scenarios include:

- Dynamic minimum amount retrieval.
- Custom threshold validation.
- Insufficient available balance.
- Policy loading and failure states.
- Invalid policy response handling.
- Recovery of previously submitted payout requests.
- Prevention of duplicate request submission.

## 8. Operational Limitations

- The payout minimum is configured at deployment level.
- Configuration changes require a backend restart.
- Runtime administration through WP09 Platform Settings is not
  included in this implementation.
- Scheduled automatic payouts are outside this implementation.
- HTTP security tests use the application security filter and
  authorization configuration with mocked token validation.
- Environment binding tests simulate deployment environment values.
- Browser verification and full application regression results
  are recorded separately after execution.

## 9. Requirement Alignment

This implementation supports:

- FR-EARN-003: Provider payout requests above a minimum threshold.
- BR-015: Configurable minimum payout threshold.

The existing manual payout workflow remains unchanged except for
configurable minimum enforcement and dynamic policy retrieval.
