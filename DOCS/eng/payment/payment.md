# USER_PAYMENT

## Purpose
Documents the payment, token purchase, and subscription domain.

Code paths:

```text
weasel-api/src/main/kotlin/wcwdfu/weasel/payment
weasel-core/src/main/kotlin/wcwdfu/weasel/payment
weasel-core/src/main/kotlin/wcwdfu/weasel/user/credit/lot
```

## Current Scope
Implemented:

- One-time token payment prepare/confirm APIs.
- PortOne payment lookup client.
- PortOne webhook endpoint.
- PortOne Standard Webhooks signature verification.
- One-time token refund/cancel API.
- Billing key issue preparation and subscription first payment.
- PortOne recurring payment scheduling after subscription payment success.
- Subscription cancellation at current period end.
- Current subscription status lookup API.
- Asynchronous refund/cancel webhook follow-up for one-time token payments.
- Payment-domain error response normalization.
- Server-side amount/currency verification before granting tokens.
- Paid token lot tracking with a 1-year expiration date.
- Payment agreement recording for token expiration, refund policy, and immediate supply.
- Seed payment products:
  - `token_500`: KRW 4,900, grants 500 tokens.
  - `token_plus`: KRW 14,900, grants 1,650 tokens.
  - `token_max`: KRW 44,900, grants 5,445 tokens.
  - `plus`: KRW 9,900 monthly subscription plan, 1,650 subscription tokens and temporary limit 100/week.
  - `plus_x2`: KRW 21,900 monthly subscription plan, 3,300 subscription tokens and temporary limit 200/week.

Not implemented yet:

- Subscription-plan-specific runtime question/search limits. The role-based USER search quota already applies independently; see the [chat integration contract](../chat/front/frontend-chat-integration.md#user-account-search-rate-limit).

## Subscription Access and Account Tier
The current subscription response's `accessActive` and [account tier](../user/account.md#account-tier) share `UserSubscription.hasAccessAt(now)`.
Canceled subscriptions retain `PAID` until the period ends; expiration or past-due status yields `FREE`. One-time token purchases do not change the tier.

## One-Time Token Payment Policy
- Products:
  - `token_500`: KRW 4,900, grants 500 tokens.
  - `token_plus`: KRW 14,900, grants 1,650 tokens.
  - `token_max`: KRW 44,900, grants 5,445 tokens.
- Paid token expiration: 1 year from the confirmed payment time.
- Refund policy:
  - Full refund can be allowed only when the token lot is unused and the request is within 7 days of payment.
  - Partial usage makes the token purchase non-refundable.
  - Service failure, duplicated payment, and erroneous payment remain exceptional refund cases.
- The payment prepare API requires agreement to:
  - 1-year token expiration.
  - Refund restriction after token usage.
  - Immediate token supply after payment confirmation.

## APIs
### Current Subscription Status
```text
GET /api/v1/subscriptions/me
```

Response when the user has no visible subscription:

```json
{
  "subscribed": false,
  "accessActive": false,
  "status": "NONE",
  "planCode": null,
  "planName": null,
  "scheduledPlanCode": null,
  "scheduledPlanName": null,
  "amount": 0,
  "currency": null,
  "billingPeriodDays": null,
  "billingAnchorDay": null,
  "periodTokenAmount": 0,
  "periodTokenRemaining": 0,
  "weeklyQuestionLimit": null,
  "currentPeriodStart": null,
  "currentPeriodEnd": null,
  "canceledAt": null,
  "nextPaymentId": null,
  "nextPaymentScheduledAt": null
}
```

Response when the user has a subscription:

```json
{
  "subscribed": true,
  "accessActive": true,
  "status": "ACTIVE",
  "planCode": "plus",
  "planName": "plus",
  "scheduledPlanCode": null,
  "scheduledPlanName": null,
  "amount": 9900,
  "currency": "KRW",
  "billingPeriodDays": 30,
  "billingAnchorDay": 12,
  "periodTokenAmount": 1650,
  "periodTokenRemaining": 1650,
  "weeklyQuestionLimit": 100,
  "currentPeriodStart": "2026-06-12T00:00:00Z",
  "currentPeriodEnd": "2026-07-12T00:00:00Z",
  "canceledAt": null,
  "nextPaymentId": "subscription-payment-...",
  "nextPaymentScheduledAt": "2026-07-12T00:00:00Z"
}
```

`accessActive=true` means the user may access subscription-only features.
A canceled subscription can still return `accessActive=true` until `currentPeriodEnd`.

### Prepare One-Time Payment
```text
POST /api/v1/payments/one-time/prepare
```

Request:

```json
{
  "productCode": "token_500",
  "tokenExpirationAgreed": true,
  "refundPolicyAgreed": true,
  "immediateSupplyAgreed": true
}
```

Response:

```json
{
  "storeId": "...",
  "channelKey": "...",
  "paymentId": "payment-...",
  "orderName": "500 tokens",
  "amount": 4900,
  "currency": "KRW",
  "productCode": "token_500",
  "tokenAmount": 500,
  "tokenExpiresInDays": 365,
  "customer": {
    "customerId": "google-sub",
    "fullName": "Customer Name",
    "phoneNumber": "+821012345678",
    "email": "user@example.com"
  }
}
```

The frontend should pass this response's `customer` object when calling PortOne `requestPayment`.
Prepare returns `409 PAYMENT_PHONE_REQUIRED` when the user has no payment contact number.

### Confirm One-Time Payment
```text
POST /api/v1/payments/one-time/confirm
```

Request:

```json
{
  "paymentId": "payment-..."
}
```

Backend behavior:

- Fetch payment result from PortOne by `paymentId`.
- Verify payment status, amount, and currency against `payment_transaction`.
- Grant tokens only once.
- Record `user_credit_lot` with a 1-year expiration.
- Record `user_credit_ledger` as `PURCHASE_CREDIT`.

### PortOne Webhook
```text
POST /api/v1/payments/portone/webhook
```

Backend behavior:

- Store the raw webhook payload in `payment_webhook_event`.
- Verify Standard Webhooks headers:
  - `webhook-id`
  - `webhook-timestamp`
  - `webhook-signature`
- Verify the `v1` HMAC-SHA256 signature over `webhook-id.webhook-timestamp.rawPayload`.
- Reject missing, invalid, or stale signatures.
- Deduplicate by the verified `webhook-id`.
- Extract `paymentId` from the webhook payload.
- Re-fetch the payment from PortOne before mutating internal payment state.
- Reuse the same one-time payment confirmation logic used by the frontend confirm API.
- Mark the webhook event as processed after internal handling succeeds.

The webhook endpoint is intentionally unauthenticated because PortOne calls it server-to-server.
The signature verification step is the authentication boundary for this endpoint.

### Refund One-Time Payment
```text
POST /api/v1/payments/one-time/refund
```

Request:

```json
{
  "paymentId": "payment-...",
  "reason": "Customer refund request"
}
```

Backend behavior:

- Allow refund only for a paid one-time token payment.
- Allow refund only within 7 days from `paid_at`.
- Allow refund only when the corresponding `user_credit_lot` is unused.
- Reject duplicate refund records for the same payment.
- Call PortOne cancel API with the prepared payment amount as `currentCancellableAmount`.
- If PortOne cancellation succeeds:
  - Mark `payment_refund` as `SUCCEEDED`.
  - Mark `payment_transaction` as `REFUNDED`.
  - Set the credit lot remaining amount to `0`.
  - Subtract the granted token amount from the wallet.
  - Record `user_credit_ledger` as `REFUND` with a negative amount.
- If PortOne cancellation is `REQUESTED`, keep wallet and lot unchanged until the cancellation succeeds.
- If a later webhook confirms cancellation, re-fetch the payment from PortOne and complete the pending refund internally.

Response:

```json
{
  "refundRequested": true,
  "refundSucceeded": false,
  "refundStatus": "REQUESTED",
  "paymentId": "payment-...",
  "cancellationId": "cancel-...",
  "refundedAmount": 4900,
  "currency": "KRW",
  "tokenBalance": 300,
  "failureReason": null
}
```

### Prepare Subscription Billing Key
```text
POST /api/v1/subscriptions/prepare
```

Request:

```json
{
  "planCode": "plus"
}
```

Response:

```json
{
  "storeId": "...",
  "channelKey": "...",
  "billingKeyMethod": "CARD",
  "issueId": "billing-key-...",
  "issueName": "plus subscription",
  "planCode": "plus",
  "planName": "plus",
  "amount": 9900,
  "currency": "KRW",
  "billingPeriodDays": 30,
  "customer": {
    "customerId": "google-sub",
    "fullName": "Customer Name",
    "phoneNumber": "+821012345678",
    "email": "user@example.com"
  }
}
```

The frontend should pass `issueId`, `issueName`, and `customer` when calling PortOne
`requestIssueBillingKey`. Server-side immediate and scheduled billing-key payments send the same
name, email, and phone number.

### Start Subscription
```text
POST /api/v1/subscriptions/start
```

Request:

```json
{
  "planCode": "plus",
  "billingKey": "..."
}
```

Backend behavior:

- Store the billing key without storing raw card data.
- Reject starting a new subscription when the user already has an active subscription.
- Create a subscription payment transaction.
- Request immediate billing-key payment through PortOne.
- Verify amount and currency against the subscription plan.
- On payment success:
  - Mark the subscription payment as `PAID`.
  - Activate `user_subscription`.
  - Set `current_period_start = paid_at`.
  - Set `billing_anchor_day` from the first paid time in `Asia/Seoul`.
  - Set `current_period_end` to the next monthly billing date.
  - Schedule the next PortOne billing-key payment at `current_period_end`.
  - Store `next_payment_id` and `next_payment_scheduled_at`.
- On payment failure:
  - Mark the payment as `FAILED`.
  - Mark the subscription as `PAST_DUE`.

### Cancel Subscription
```text
POST /api/v1/subscriptions/cancel
```

Backend behavior:

- Find the user's active subscription.
- Cancel the next scheduled PortOne payment when `next_payment_id` exists.
- Mark the subscription as `CANCELED`.
- Clear `next_payment_id` and `next_payment_scheduled_at`.
- Keep `current_period_end` unchanged so access remains available until the paid period ends.

### Change Subscription Plan
```text
POST /api/v1/subscriptions/change-plan
```

Request:

```json
{
  "planCode": "plus_x2"
}
```

Upgrade behavior:

- Charge only the price difference between the current plan and the target plan.
- Grant only the subscription token difference immediately.
- Change the active plan immediately after the difference payment succeeds.
- Cancel the existing next scheduled payment and schedule the next full recurring payment for the upgraded plan at `currentPeriodEnd`.

Downgrade behavior:

- Do not charge or refund immediately.
- Keep the current plan and current period subscription tokens until `currentPeriodEnd`.
- Store the target plan as `scheduledPlanCode`.
- Cancel the existing next scheduled payment and schedule the next full recurring payment for the lower plan at `currentPeriodEnd`.

Response:

```json
{
  "changeType": "UPGRADE",
  "changedImmediately": true,
  "scheduledForNextPeriod": false,
  "currentPlanCode": "plus_x2",
  "scheduledPlanCode": null,
  "paymentId": "subscription-upgrade-...",
  "chargedAmount": 12000,
  "currency": "KRW",
  "additionalTokenAmount": 1650,
  "periodTokenAmount": 3300,
  "periodTokenRemaining": 3300,
  "currentPeriodEnd": "2026-07-12T00:00:00Z",
  "nextPaymentId": "subscription-payment-...",
  "nextPaymentScheduledAt": "2026-07-12T00:00:00Z"
}
```

## Frontend Integration Contract
### One-Time Token Payment Flow
1. Call `POST /api/v1/payments/one-time/prepare` after the user checks all three agreement boxes.
2. Pass `storeId`, `channelKey`, `paymentId`, `orderName`, `amount`, `currency`, and `customer` to PortOne `requestPayment`.
3. After PortOne client-side success, call `POST /api/v1/payments/one-time/confirm` with the same `paymentId`.
4. Treat the token grant as complete only after backend confirm returns success.
5. If the user requests refund, call `POST /api/v1/payments/one-time/refund`.

### Subscription Flow
1. Call `GET /api/v1/subscriptions/me` on page load to decide current plan/access state.
2. Call `POST /api/v1/subscriptions/prepare` with `planCode` of `plus` or `plus_x2`.
3. Pass `storeId`, `channelKey`, `billingKeyMethod`, `issueId`, `issueName`, and `customer` to PortOne `requestIssueBillingKey`.
4. After PortOne returns a billing key, call `POST /api/v1/subscriptions/start`.
5. Treat subscription access as active only when `subscriptionActivated=true`.
6. Call `POST /api/v1/subscriptions/cancel` to stop the next recurring payment. Access remains until `currentPeriodEnd`.
7. Call `POST /api/v1/subscriptions/change-plan` for plan changes. Upgrade is charged immediately by the price difference. Downgrade is reflected from the next payment date.

### Error Response
Payment-domain APIs return this normalized error shape:

```json
{
  "code": "PAYMENT_STATE_CONFLICT",
  "message": "Refund window has expired.",
  "details": {},
  "timestamp": "2026-06-12T00:00:00Z"
}
```

Error codes:

- `INVALID_PAYMENT_REQUEST`: missing or invalid request data, unknown payment/product/plan, or ownership mismatch. HTTP 400.
- `PAYMENT_PHONE_REQUIRED`: payment customer phone number is missing. `details.parameter` is `phoneNumber`. HTTP 409.
- `PAYMENT_STATE_CONFLICT`: valid request shape but invalid payment state, such as duplicate refund, used token lot refund, expired refund window, active subscription already exists, or active subscription not found. HTTP 409.
- `PORTONE_API_ERROR`: backend failed while calling PortOne. HTTP 502. Frontend should show retry guidance and avoid assuming payment/refund success.
- `PAYMENT_REQUEST_REJECTED`: webhook or payment request rejected by explicit status handling, such as invalid webhook signature. HTTP status follows the rejection.

Payment/refund failure handling:

- Billing-key first payment failure returns a successful API response with `paid=false` and `subscriptionActivated=false` when PortOne responds normally with a non-paid status.
- Refund API returns `refundRequested=true`, `refundSucceeded=false`, and `refundStatus=REQUESTED` when PortOne accepts an asynchronous cancellation request. Final wallet mutation happens after the cancellation success webhook.
- Refund API returns `refundRequested=false`, `refundSucceeded=false`, and `refundStatus=FAILED` when PortOne returns a cancellation failure response.
- Refund validation failures use the error response above and do not call PortOne.
- PortOne communication failures use `PORTONE_API_ERROR`; the frontend must not mark refund/payment as complete.

### Scheduled Subscription Payment Webhook
Scheduled billing-key payments reuse the same PortOne webhook endpoint:

```text
POST /api/v1/payments/portone/webhook
```

Backend behavior:

- Verify webhook signature.
- Re-fetch payment from PortOne.
- Dispatch by `payment_transaction.transaction_type`.
- For `SUBSCRIPTION` payments:
  - Verify amount/currency.
  - Mark the scheduled payment as `PAID`.
  - Extend `current_period_start/end` by the new paid period.
  - Schedule the next recurring payment unless the subscription was canceled.
- For one-time token payment cancellations:
  - Complete a pending `payment_refund=REQUESTED`.
  - Mark the payment as `REFUNDED`.
  - Set the credit lot remaining amount to `0`.
  - Subtract the granted token amount from the wallet.
  - Record `user_credit_ledger` as `REFUND`.

## DB Tables
Detailed schema document:

```text
DOCS/eng/payment/payment_schema.md
DOCS/ko/payment/payment_schema_ko.md
```

- `payment_product`
- `payment_transaction`
- `payment_agreement`
- `user_credit_lot`
- `payment_webhook_event`
- `payment_refund`
- `billing_key`
- `user_subscription`

`billing_key` stores PortOne billing keys used by the current subscription flow. `user_subscription` stores subscription status, access period, monthly billing anchor, and next scheduled payment state.

## Environment Variables
```properties
PORTONE_API_SECRET=...
PORTONE_STORE_ID=...
PORTONE_KG_INICIS_ONE_TIME_CHANNEL_KEY=...
PORTONE_KG_INICIS_BILLING_CHANNEL_KEY=...
PORTONE_WEBHOOK_SECRET=...
```

`PORTONE_KG_INICIS_ONE_TIME_CHANNEL_KEY` should be the PortOne KG Inicis one-time payment channel key for the target test/live channel.
`PORTONE_KG_INICIS_BILLING_CHANNEL_KEY` should be the PortOne KG Inicis billing-key/recurring payment channel key for the target test/live channel.
`PORTONE_WEBHOOK_SECRET` should be the PortOne webhook secret value, usually in `whsec_...` format.

## Subscription Policy
- Plan codes:
  - `plus`
  - `plus_x2`
- Subscription benefit is feature access plus a separate subscription token allowance for the current billing period.
- Subscription tokens are tracked separately from one-time paid token wallet/lots.
- First payment happens immediately after billing key issue.
- Recurring billing uses a monthly billing anchor day, not a fixed 30-day interval.
- The first paid date in `Asia/Seoul` becomes `billing_anchor_day`.
- If the target month does not have the anchor day, billing is moved earlier to that month's last day.
- After a short month fallback, later months return to the original anchor day.
- Example: January 30 billing schedules February 28 or 29, then March 30.
- Cancellation stops the next payment and keeps access until the current period end.
- Upgrade charges only the price/token difference and applies immediately.
- Downgrade applies from the next payment date and exposes the pending target as `scheduledPlanCode`.
- Regular monthly subscription is non-refundable after access starts, except for duplicated payment, erroneous payment, or service failure cases.

## Remaining Work
- Implement subscription-plan-specific limits later in search/question APIs; the existing USER rolling search quota is independent of plan limits.
- Run end-to-end PortOne test-mode verification for:
  - One-time payment.
  - One-time refund.
  - Webhook signature verification.
  - Billing key issue.
  - First subscription payment.
  - Recurring payment scheduling.
  - Subscription cancellation.
