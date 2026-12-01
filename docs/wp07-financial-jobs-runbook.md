# WP07 Financial Background Jobs – Deployment Runbook

## 1. Configuration

Financial background jobs are disabled by default and require explicit deployment opt-in.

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

## 5. Integration Limitation

The cancellation settlement processor recovers existing persisted settlement records. It does not independently discover paid cancellations without a durable WP05 settlement handoff.

Production activation of paid cancellation processing remains dependent on completion and verification of that integration.
