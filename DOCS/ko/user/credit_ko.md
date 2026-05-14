# USER_CREDIT

## 목적
사용자의 서비스 토큰 지갑과 토큰 원장을 정리한다.

코드 위치:

```text
src/main/java/wcwdfu/weasel/user/credit
```

## 주요 클래스
- `domain/UserCreditWallet.java`
  - 사용자별 현재 토큰 잔액.
  - `tokenBalance`와 `version`을 가진다.
  - `version`은 차감/지급 동시성 제어를 위한 낙관적 락에 사용한다.
- `domain/UserCreditLedger.java`
  - 토큰 증감 이력 원장.
  - `amount`, `balanceAfter`, `referenceType`, `referenceId`, `reasonCode`를 저장한다.
- `domain/UserCreditLedgerType.java`
  - `TRIAL_GRANT`
  - `SEARCH_DEBIT`
  - `PURCHASE_CREDIT`
  - `ADJUSTMENT`
  - `REFUND`

## DB 테이블
- `user_credit_wallet`
- `user_credit_ledger`

주요 제약/인덱스:
- `user_credit_wallet.user_id` unique
- `user_credit_ledger.user_id, created_at desc` index
- `user_credit_ledger.reference_type, reference_id` index

## 모델 원칙
`UserCreditWallet`은 현재 잔액을 빠르게 읽기 위한 테이블이다.

토큰이 왜 증가/감소했는지는 `UserCreditLedger.type`과 `reasonCode`로 남긴다.

무료 토큰과 유료 토큰은 wallet에서 분리하지 않는다. 유료 충전, 무료 지급, 검색 차감, 환불/복구는 모두 ledger에 기록한다.

## 결제와의 관계
결제 거래 기록과 토큰 원장은 분리한다.

예:

```text
payment_transaction
- PG 승인번호
- 결제 금액
- 결제 상태
- 취소/환불 상태

user_credit_ledger
- PURCHASE_CREDIT
- +100
- balance_after
- reference_type = PAYMENT
- reference_id = payment_transaction.id
```

## 남은 작업
- 토큰 지급/차감 서비스 분리.
- 검색 실행 시 `SEARCH_DEBIT` 차감.
- 중복 차감 방지를 위한 idempotency key 설계.
- 결제 성공 후 `PURCHASE_CREDIT` 기록.
- 환불/복구 정책.
