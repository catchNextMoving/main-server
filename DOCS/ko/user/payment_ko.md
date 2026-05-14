# USER_PAYMENT

## 목적
추후 결제/충전 도메인의 설계 방향을 정리한다.

아직 구현 전이다.

예상 코드 위치:

```text
src/main/java/wcwdfu/weasel/user/payment
```

## 원칙
- 결제 거래 기록과 토큰 원장은 분리한다.
- 결제 성공 후 토큰 충전은 `user_credit_ledger`에 `PURCHASE_CREDIT`으로 기록한다.
- 환불 또는 결제 취소는 결제 도메인에서 상태를 관리하고, 토큰 복구/차감은 credit 도메인 원장에 남긴다.
- PortOne 결제 연동은 본인인증과 같은 provider를 사용할 수 있지만, 결제 도메인 책임은 본인인증과 분리한다.

## 예상 테이블
- `payment_transaction`
- `payment_refund`
- `payment_method` 또는 `billing_key`

## 예상 API
- 결제 준비.
- 결제 승인 확인.
- 충전 상품 조회.
- 결제 취소/환불.
- 결제 내역 조회.

## 남은 작업
- 결제 provider 선택과 계약 정보 확정.
- 결제 승인/웹훅 처리 방식 설계.
- 결제 idempotency key 설계.
- 유료 토큰 상품 정책.
- 환불 시 토큰 차감/복구 정책.
