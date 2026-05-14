# USER_PAYMENT

## Purpose
Documents the planned payment and top-up domain.

This domain is not implemented yet.

Expected code path:

```text
src/main/java/wcwdfu/weasel/user/payment
```

## Principles
- Payment transaction records and token ledger records are separate.
- After a successful payment, token top-up is recorded in `user_credit_ledger` as `PURCHASE_CREDIT`.
- Cancellation/refund state belongs to the payment domain, while token recovery/debit must be recorded in the credit ledger.
- PortOne payment integration may share the provider family with identity verification, but it should live under `user.payment`.

## Expected Tables
- `payment_transaction`
- `payment_refund`
- `payment_method` or `billing_key`

## Expected APIs
- Prepare payment.
- Confirm payment approval.
- List top-up products.
- Cancel/refund payment.
- List payment history.

## Remaining Work
- Confirm payment provider and contract details.
- Design payment approval and webhook handling.
- Design payment idempotency keys.
- Define paid token products.
- Define token debit/recovery policy for refunds.
