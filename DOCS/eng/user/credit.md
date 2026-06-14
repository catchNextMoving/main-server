# USER_CREDIT

## Purpose
Documents the service token wallet and token ledger.

Code path:

```text
weasel-core/src/main/java/wcwdfu/weasel/user/credit
weasel-core/src/main/java/wcwdfu/weasel/user/credit/lot
```

## Main Classes
- `domain/UserCreditWallet.java`
  - Current token balance per user.
  - Holds `tokenBalance` and `version`.
  - `version` supports optimistic locking for debit/credit operations.
- `domain/UserCreditLedger.java`
  - Token movement ledger.
  - Stores `amount`, `balanceAfter`, `referenceType`, `referenceId`, and `reasonCode`.
- `domain/UserCreditLedgerType.java`
  - `TRIAL_GRANT`
  - `SEARCH_DEBIT`
  - `PURCHASE_CREDIT`
  - `ADJUSTMENT`
  - `REFUND`

## DB Tables
- `user_credit_wallet`
- `user_credit_ledger`
- `user_credit_lot`

Key constraints/indexes:
- `user_credit_wallet.user_id` unique
- `user_credit_ledger.user_id, created_at desc` index
- `user_credit_ledger.reference_type, reference_id` index
- `user_credit_lot.payment_transaction_id` unique
- `user_credit_lot.user_id, expires_at` index

## Model Rules
`UserCreditWallet` is the fast-read table for the current balance.

Why the balance changed is tracked by `UserCreditLedger.type` and `reasonCode`.

Free tokens and paid tokens are not split in the wallet. Trial grants, purchases, search debits, refunds, and adjustments are all recorded in the ledger.

Paid one-time purchase tokens are also tracked as lots in `user_credit_lot`.
Each purchase lot stores `original_amount`, `remaining_amount`, and `expires_at`.
The current one-time paid token policy expires tokens 1 year after confirmed payment.

## Relationship With Payment
Payment transaction records and token ledger records are separate.

Example:

```text
payment_transaction
- PG approval id
- payment amount
- payment status
- cancellation/refund status

user_credit_ledger
- PURCHASE_CREDIT
- +100
- balance_after
- reference_type = PAYMENT
- reference_id = payment_transaction.id

user_credit_lot
- original_amount = +100
- remaining_amount = +100
- expires_at = paid_at + 1 year
```

## Remaining Work
- Extract token credit/debit service.
- Debit `SEARCH_DEBIT` when running a search.
- Design idempotency keys to prevent duplicate debits.
- Consume paid lots by earliest expiration when token debit is implemented.
- Refund and recovery policy.
