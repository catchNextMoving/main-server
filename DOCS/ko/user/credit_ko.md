# USER_CREDIT

## 목적
사용자의 서비스 토큰 지갑, 토큰 원장, 유료 토큰 lot을 정리한다.

코드 위치:

```text
weasel-core/src/main/java/wcwdfu/weasel/user/credit
weasel-core/src/main/java/wcwdfu/weasel/user/credit/lot
```

## 주요 클래스
- `domain/UserCreditWallet.java`
  - 사용자별 현재 토큰 잔액.
  - `tokenBalance`와 `version`을 가진다.
  - `version`은 지급/차감 동시성 제어를 위한 낙관적 락에 사용한다.
- `domain/UserCreditLedger.java`
  - 토큰 증감 이력.
  - `amount`, `balanceAfter`, `referenceType`, `referenceId`, `reasonCode`를 저장한다.
- `domain/UserCreditLedgerType.java`
  - `TRIAL_GRANT`
  - `SEARCH_DEBIT`
  - `PURCHASE_CREDIT`
  - `ADJUSTMENT`
  - `REFUND`
- `lot/domain/UserCreditLot.java`
  - 유료 단건 결제로 지급된 토큰 lot.
  - `originalAmount`, `remainingAmount`, `expiresAt`을 저장한다.

## DB 테이블
- `user_credit_wallet`
- `user_credit_ledger`
- `user_credit_lot`

주요 제약/인덱스:

- `user_credit_wallet.user_id` unique
- `user_credit_ledger.user_id, created_at desc` index
- `user_credit_ledger.reference_type, reference_id` index
- `user_credit_lot.payment_transaction_id` unique
- `user_credit_lot.user_id, expires_at` index

## 모델 원칙
`UserCreditWallet`은 현재 잔액을 빠르게 읽기 위한 테이블이다.

잔액 변경 이유는 `UserCreditLedger.type`과 `reasonCode`에 남긴다.

무료 토큰과 유료 토큰은 지갑 잔액에서는 분리하지 않는다. 무료 지급, 유료 충전, 검색 차감, 환불, 관리자 조정은 모두 ledger에 남긴다.

유료 단건 결제 토큰은 별도로 `user_credit_lot`에 lot 단위로 기록한다. 현재 정책은 결제 승인 시각 기준 1년 만료다.

토큰 차감 구현 시 유료 lot은 만료일이 빠른 lot부터 차감해야 한다. 이 차감 로직은 검색/질문 API 과금 구현 시 추가한다.

## 결제와의 관계
결제 거래 기록과 토큰 원장은 분리한다.

예:

```text
payment_transaction
- PG 승인 ID
- 결제 금액
- 결제 상태
- 취소/환불 상태

user_credit_ledger
- PURCHASE_CREDIT
- +300
- balance_after
- reference_type = PAYMENT
- reference_id = payment_transaction.payment_id

user_credit_lot
- original_amount = 300
- remaining_amount = 300
- expires_at = paid_at + 1 year
```

## 남은 작업
- 토큰 지급/차감 서비스를 분리한다.
- 검색 실행 시 `SEARCH_DEBIT`을 차감한다.
- 중복 차감을 막기 위한 idempotency key를 설계한다.
- 유료 lot 차감 정책을 구현한다.
- 만료 lot 처리 배치 또는 조회 시 만료 반영 정책을 구현한다.
- 환불/복구 정책을 구현한다.
