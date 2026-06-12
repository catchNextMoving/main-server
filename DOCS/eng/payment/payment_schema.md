# Payment Schema

## Scope
This document describes the payment, subscription, refund, and paid token lot schemas added for PortOne/KG Inicis payments.

Migration files:

```text
weasel-core/src/main/resources/db/migration/V5__create_payment_tables.sql
weasel-core/src/main/resources/db/migration/V6__create_payment_refund_tables.sql
```

## Overview
- `payment_product`: sellable product master data, including one-time tokens and subscription period tokens.
- `payment_transaction`: payment attempt/result snapshot.
- `payment_agreement`: one-time token purchase agreements.
- `user_credit_lot`: paid token lots with expiration/refund tracking.
- `payment_webhook_event`: PortOne webhook raw payload and processing state.
- `billing_key`: PortOne billing keys, not raw card data.
- `user_subscription`: subscription status, scheduled plan changes, monthly billing anchor, subscription period token balance, and next scheduled payment.
- `payment_refund`: one-time token refund state.

## Tables
### payment_product
Product master table. Stores product code, name, type, price, currency, token amount, subscription limits, and active flag.

Seed products:

| code | type | price | benefit |
| --- | --- | ---: | --- |
| `token_500` | `ONE_TIME_TOKEN` | 4,900 | 500 tokens |
| `token_plus` | `ONE_TIME_TOKEN` | 14,900 | 1,650 tokens |
| `token_max` | `ONE_TIME_TOKEN` | 44,900 | 5,445 tokens |
| `plus` | `SUBSCRIPTION` | 9,900 | feature access, 1,650 subscription tokens, 100/week |
| `plus_x2` | `SUBSCRIPTION` | 21,900 | feature access, 3,300 subscription tokens, 200/week |

### payment_transaction
Payment transaction snapshot. It stores `amount` and `currency` at prepare time so later product price changes do not affect existing payment verification.

Statuses:

```text
READY, PAID, FAILED, CANCELED, REFUNDED
```

### payment_agreement
Agreement record for one-time token purchases. Stores token expiration, refund policy, immediate supply agreement, and terms version.

### user_credit_lot
Paid token lot. Stores original amount, remaining amount, and expiration. Refund is allowed only when the lot is unused and the refund window is still valid.

### payment_webhook_event
Webhook inbox. `event_id` is unique for deduplication. The backend stores raw payload, verifies Standard Webhooks signatures, then re-fetches PortOne payment state before mutation.

### billing_key
PortOne billing key table. It stores only the billing key and provider/channel metadata, not raw card data.

### user_subscription
Subscription state table. Stores current period, cancellation state, scheduled plan changes, monthly billing anchor day, current period subscription token balance, and next scheduled PortOne payment ID/time.

Important columns:

| column | purpose |
| --- | --- |
| `plan_id` | currently active subscription plan. |
| `scheduled_plan_id` | target subscription plan to apply on the next billing date, used for downgrades. |
| `billing_key_id` | PortOne billing key used for recurring payments. |
| `billing_anchor_day` | original monthly billing day based on the first successful payment in `Asia/Seoul`. |
| `next_payment_id` | next scheduled PortOne payment ID. |
| `period_token_amount` | subscription token amount granted for the current billing period. |
| `period_token_remaining` | remaining subscription token amount in the current billing period. |

Monthly billing policy:

- The first successful payment date in `Asia/Seoul` becomes `billing_anchor_day`.
- Recurring payment is scheduled on the same day each month.
- If a month does not have that day, payment moves to that month's last day.
- Later months return to the original anchor day.
- Upgrade applies immediately after charging the price difference and granting the subscription token difference.
- Downgrade stores `scheduled_plan_id` and applies only when the next scheduled payment succeeds.

### payment_refund
Refund state table. One payment transaction can have one refund record.

Statuses:

```text
REQUESTED, SUCCEEDED, FAILED
```

If PortOne cancellation is asynchronous, wallet and token lot mutation waits until a cancellation success webhook is received.

## Indexes
| index | purpose |
| --- | --- |
| `idx_payment_transaction_user_id_created_at` | user payment history lookup |
| `idx_payment_transaction_status` | payment status operations |
| `idx_user_credit_lot_user_expires_at` | paid lot expiration/debit ordering |
| `idx_user_subscription_user_status` | current subscription lookup |
| `uk_user_subscription_next_payment_id` | scheduled payment webhook lookup |
| `idx_payment_refund_status` | refund operation lookup |
