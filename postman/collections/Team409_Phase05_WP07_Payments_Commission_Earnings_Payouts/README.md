# WP07 Phase 05 Postman QA Collection

## Purpose

This collection contains read-only payment, receipt, provider earnings, payout, finance-admin, authorization and boundary-validation requests for WP07 Phase 05 QA.

It does not create bookings, initiate payments, issue refunds, or perform payout mutations.

## Prerequisites and test-data preparation

1. Run the application against an isolated local QA database.
2. Create or seed a booking accessible to the test customer.
3. Ensure that booking has an associated captured payment.
4. Record the exact booking ID and payment ID from that QA database.
5. If using the included payment-detail assertions, prepare a captured payment with the expected amount and currency (LKR 10,000).
6. Prepare test accounts for CUSTOMER, PROVIDER and FINANCE_ADMIN roles as required.

Use only isolated QA data and accounts. Do not use production customer records or payment credentials.

## Local Postman environment

Create and select a local Postman environment with these variables:

| Variable | Value |
|---|---|
| `baseUrl` | Local API base URL, e.g. `http://localhost:8080/api/v1` |
| `bookingId` | Booking ID created or seeded in the isolated QA database |
| `paymentId` | Captured payment ID associated with that booking |
| `from` | Start timestamp for finance queries, ISO-8601 UTC |
| `to` | End timestamp for finance queries, ISO-8601 UTC; later than `from` |
| `customerToken` | Customer access token from the customer login request |
| `providerToken` | Provider access token from the provider login request |
| `financeToken` | Finance-admin access token from the finance login request |

Choose a reporting period that includes the prepared QA transaction.

The committed collection intentionally contains no environment-specific booking/payment IDs, fixed reporting dates, credentials or access tokens. Supply these values through the local Postman environment.

## Execution

1. Select the local Postman environment.
2. Set `baseUrl`, `bookingId`, `paymentId`, `from` and `to`.
3. Run each role's login request individually.
4. Store each returned access token in the corresponding local environment token variable.
5. Run the requests relevant to the role and test scenario.
6. Confirm that the selected booking and payment belong to the isolated QA dataset.

## Reproducibility and safety

- To use another API port or isolated database, override `baseUrl` and the test-data IDs in the local environment; do not edit the committed collection.
- To test another reporting period, override `from` and `to`.
- Prepare equivalent test data in each isolated database; IDs from one database may not exist in another.
- Keep passwords, API keys, bearer tokens, cookies and other secrets only in the local Postman environment or local secret store.
- Never commit local environments, exported secrets or authentication tokens.
- Do not run payment, refund or payout mutations against production.
