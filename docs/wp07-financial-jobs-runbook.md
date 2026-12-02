# WP07 Financial Background Jobs – Deployment Runbook

## 1. Configuration

WP07 financial background jobs are disabled by default and require explicit deployment opt-in. The WP05 handoff defaults to enabled; see Section 5.

| Environment variable                    | Default | Purpose                                                                 |
| --------------------------------------- | ------- | ----------------------------------------------------------------------- |
| PAYMENT_EARNINGS_RECOGNITION_ENABLED    | false   | Recognizes eligible pending provider earnings                           |
| PAYMENT_EARNINGS_RELEASE_ENABLED        | false   | Releases eligible matured earnings                                      |
| PAYMENT_CANCELLATION_SETTLEMENT_ENABLED | false   | Processes persisted cancellation settlements and recoverable operations |

Successful application startup does not indicate that automated financial processing is enabled.

## 2. Deployment Prerequisites

- Transaction-capable MongoDB replica set.
- Required financial collections and indexes initialized.
- Verified payment, booking, earnings and dispute integration contracts.
- Valid Stripe configuration for gateway-dependent refund operations.
- Successful financial transaction integration verification.
- Verified WP05 production cancellation handoff before enabling paid cancellation processing.

## 3. Recommended Activation Procedure

1. Deploy with all financial background jobs disabled.
2. Verify application startup, database connectivity and transaction support.
3. Review existing financial records and outstanding operations.
4. Enable earnings recognition and verify ledger and balance consistency.
5. Enable earnings release after verifying recognition, maturity and dispute protections.
6. Enable cancellation settlement processing only after the production cancellation handoff is verified.
7. Restart or redeploy the application with the approved environment configuration.
8. Monitor job execution and financial consistency after each activation.

## 4. Recovery and Monitoring

Monitor:

- Financial job execution failures and repeated retries.
- Pending or stalled cancellation settlements.
- Refund operations requiring reconciliation.
- Earnings recognition and release failures.
- Provider penalty balances and payout reservation failures.
- Ledger and provider balance inconsistencies.

Investigate persistent failures before manually retrying financial operations.

Preserve existing idempotency keys and transaction safeguards during recovery. Do not manually delete financial markers or ledger entries to force reprocessing.

If financial inconsistencies are detected, disable the affected job, investigate the underlying cause and verify financial integrity before reactivation.

## 5. Paid Cancellation Integration

WP05 owns the booking cancellation transition and immutable financial snapshot. WP07 owns durable settlement registration and financial processing.

The WP05 handoff job submits due PENDING snapshots using the stored refund and penalty amounts and the fixed idempotency key `cancel-<bookingId>`.

WP07 validates the snapshot and persists one settlement per booking. Identical retries reuse the existing settlement; conflicting amounts are rejected.

WP05 marks the snapshot ACCEPTED only after durable WP07 registration. ACCEPTED does not indicate refund or penalty completion.

Failed handoffs remain PENDING and retry with exponential back-off from one minute up to six hours.

### Cancellation Job Configuration

| Spring property | Default |
| --- | --- |
| `booking.cancellation-settlement.enabled` | true |
| `booking.cancellation-settlement.interval` | PT30S |
| `booking.cancellation-settlement.initial-delay` | PT30S |
| `app.payment.cancellation-settlement.enabled` | false |
| `app.payment.cancellation-settlement.fixed-delay` | PT1M |
| `app.payment.cancellation-settlement.initial-delay` | PT1M |
| `app.payment.cancellation-settlement.batch-size` | 25 |

For controlled deployment, explicitly disable the WP05 handoff during initial verification using `booking.cancellation-settlement.enabled=false`.

After verifying deployment prerequisites, enable the WP05 handoff and monitor durable settlement registration. Enable WP07 processing separately using `PAYMENT_CANCELLATION_SETTLEMENT_ENABLED=true`.

Monitor both pending WP05 handoffs and outstanding WP07 settlements. Preserve financial snapshots and idempotency keys during recovery.

## 6. Integration Verification

Local MongoDB replica-set tests verify cancellation handoff, retry recovery, transaction integrity and duplicate prevention.

Use WP07_LOCAL_REPLICA_TESTS=true with a dedicated local replica set on port 27018.

Docker execution and live Stripe refund verification remain environment-dependent.
