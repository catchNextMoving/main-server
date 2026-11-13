# USER_PAYMENT

## 목적
결제, 토큰 구매, 구독 도메인을 정리한다.

코드 위치:

```text
weasel-api/src/main/kotlin/wcwdfu/weasel/payment
weasel-core/src/main/kotlin/wcwdfu/weasel/payment
weasel-core/src/main/kotlin/wcwdfu/weasel/user/credit/lot
```

## 현재 구현 범위
구현됨:

- 단건 토큰 결제 준비/확인 API.
- PortOne 결제 조회 클라이언트.
- PortOne 웹훅 엔드포인트.
- PortOne Standard Webhooks 서명 검증.
- 단건 토큰 환불/취소 API.
- 빌링키 발급 준비와 구독 첫 결제.
- 구독 결제 성공 후 PortOne 반복결제 예약.
- 구독 해지 시 현재 결제 주기 종료일까지 이용 유지.
- 구독 플랜 변경. 업그레이드는 차액 즉시 결제와 차액 토큰 지급, 다운그레이드는 다음 결제일부터 반영.
- 단건 토큰 결제의 비동기 환불/취소 웹훅 후속 처리.
- 토큰 지급 전 서버 기준 결제 금액/통화 검증.
- 유료 토큰 lot 저장 및 1년 만료일 추적.
- 토큰 만료, 환불 제한, 즉시 공급에 대한 결제 전 동의 기록.
- 기본 상품 seed:
  - `token_500`: 4,900원, 500토큰 지급.
  - `token_plus`: 14,900원, 1,650토큰 지급.
  - `token_max`: 44,900원, 5,445토큰 지급.
  - `plus`: 9,900원 월정액 구독, 구독제 토큰 1,650개, 임시 제한 1주 100건.
  - `plus_x2`: 21,900원 월정액 구독, 구독제 토큰 3,300개, 임시 제한 1주 200건.

아직 미구현:

- 질문/검색 API의 실제 사용량 제한.

## 구독 이용 권한과 계정 등급
현재 구독 응답의 `accessActive`와 [계정 이용 등급](../user/account_ko.md#이용-등급)은 같은 `UserSubscription.hasAccessAt(now)` 판정을 사용한다.
구독 해지 후 이용 기간이 남으면 `PAID`를 유지하고, 만료 또는 연체 시 `FREE`로 계산한다. 단건 토큰 구매는 이용 등급을 변경하지 않는다.

## 운영 준비 문서
PortOne/KG이니시스 콘솔 설정, 환경변수, 웹훅 URL, 테스트모드 검증 순서는 아래 문서를 따른다.

```text
DOCS/ko/payment/portone_kg_inicis_setup_ko.md
```

## 단건 토큰 결제 정책
- 상품: `token_500`.
- 가격: 4,900원.
- 지급량: 500토큰.
- 유료 토큰 만료: 결제 승인 시각 기준 1년.
- 환불 정책:
  - 결제 후 7일 이내이고 지급 lot이 미사용이면 전액 환불 가능.
  - 일부라도 사용하면 환불 불가.
  - 서비스 장애, 중복 결제, 오결제는 예외 환불 케이스로 남긴다.
- 결제 준비 API는 아래 동의를 모두 요구한다.
  - 토큰 1년 만료.
  - 토큰 사용 시작 후 환불 제한.
  - 결제 확인 후 즉시 토큰 공급.

## API
### 단건 결제 준비
```text
POST /api/v1/payments/one-time/prepare
```

요청:

```json
{
  "productCode": "token_500",
  "tokenExpirationAgreed": true,
  "refundPolicyAgreed": true,
  "immediateSupplyAgreed": true
}
```

응답:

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
    "fullName": "홍길동",
    "phoneNumber": "+821012345678",
    "email": "user@example.com"
  }
}
```

프론트는 이 응답으로 PortOne `requestPayment`를 호출하고 `customer` 객체도 그대로 전달한다.
결제 연락처가 없으면 준비 요청은 `409 PAYMENT_PHONE_REQUIRED`로 거절한다.

### 단건 결제 확인
```text
POST /api/v1/payments/one-time/confirm
```

요청:

```json
{
  "paymentId": "payment-..."
}
```

백엔드 처리:

- `paymentId`로 PortOne 결제 결과를 조회한다.
- `payment_transaction`의 금액/통화와 PortOne 결과를 대조한다.
- 토큰은 한 번만 지급한다.
- `user_credit_lot`에 1년 만료 lot을 기록한다.
- `user_credit_ledger`에 `PURCHASE_CREDIT`을 기록한다.

### PortOne 웹훅
```text
POST /api/v1/payments/portone/webhook
```

백엔드 처리:

- Standard Webhooks 헤더를 검증한다.
  - `webhook-id`
  - `webhook-timestamp`
  - `webhook-signature`
- `webhook-id.webhook-timestamp.rawPayload`에 대한 `v1` HMAC-SHA256 서명을 검증한다.
- 헤더가 없거나, 서명이 틀리거나, timestamp 허용 범위를 벗어나면 거부한다.
- 원본 웹훅 payload를 `payment_webhook_event`에 저장한다.
- 검증된 `webhook-id`로 중복 이벤트를 막는다.
- payload에서 `paymentId`를 추출한다.
- 내부 상태 변경 전 PortOne 결제 단건조회 API로 결제 상태를 다시 확인한다.
- 프론트 confirm API와 같은 단건결제 확인 로직을 재사용한다.
- 내부 처리가 끝나면 웹훅 이벤트를 처리 완료로 표시한다.

웹훅 엔드포인트는 PortOne 서버가 호출해야 하므로 세션 인증을 요구하지 않는다.
이 엔드포인트의 인증 경계는 Standard Webhooks 서명 검증이다.

### 단건 결제 환불
```text
POST /api/v1/payments/one-time/refund
```

요청:

```json
{
  "paymentId": "payment-...",
  "reason": "Customer refund request"
}
```

백엔드 처리:

- 결제 완료된 단건 토큰 결제만 환불한다.
- `paid_at` 기준 7일 이내만 환불한다.
- 연결된 `user_credit_lot`이 미사용일 때만 환불한다.
- 같은 결제의 중복 환불 기록을 차단한다.
- PortOne 취소 API를 호출하며, 준비된 결제 금액을 `currentCancellableAmount`로 보낸다.
- PortOne 취소가 성공하면:
  - `payment_refund`를 `SUCCEEDED`로 표시한다.
  - `payment_transaction`을 `REFUNDED`로 표시한다.
  - credit lot의 남은 수량을 `0`으로 만든다.
  - 지급된 토큰 수량만큼 wallet에서 차감한다.
  - `user_credit_ledger`에 음수 `REFUND` 기록을 남긴다.
- PortOne 취소가 `REQUESTED` 상태이면 취소 성공 전까지 wallet과 lot은 변경하지 않는다.
- 이후 웹훅으로 취소 성공이 확인되면 PortOne 결제를 재조회하고 대기 중인 환불을 내부에 반영한다.

### 구독 빌링키 발급 준비
```text
POST /api/v1/subscriptions/prepare
```

요청:

```json
{
  "planCode": "plus"
}
```

응답:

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
    "fullName": "홍길동",
    "phoneNumber": "+821012345678",
    "email": "user@example.com"
  }
}
```

프론트는 이 응답의 `issueId`, `issueName`, `customer`까지 포함해 PortOne
`requestIssueBillingKey`를 호출한다. 서버의 빌링키 즉시 결제와 예약 결제에도 같은 이름,
이메일, 전화번호를 전달한다.

### 구독 시작
```text
POST /api/v1/subscriptions/start
```

요청:

```json
{
  "planCode": "plus",
  "billingKey": "..."
}
```

백엔드 처리:

- 카드 원천정보를 저장하지 않고 billing key만 저장한다.
- 이미 활성 구독이 있으면 새 구독 시작을 거부한다.
- 구독 결제 거래를 생성한다.
- PortOne 빌링키 결제로 즉시 첫 결제를 요청한다.
- 구독 플랜의 금액/통화와 PortOne 결제 결과를 대조한다.
- 결제 성공 시:
  - 구독 결제를 `PAID`로 표시한다.
  - `user_subscription`을 활성화한다.
  - `current_period_start = paid_at`으로 설정한다.
  - `current_period_end`를 월별 결제 앵커 기준 다음 결제일로 설정한다.
  - `current_period_end` 시각에 다음 PortOne 빌링키 결제를 예약한다.
  - `next_payment_id`, `next_payment_scheduled_at`을 저장한다.
- 결제 실패 시:
  - 결제를 `FAILED`로 표시한다.
  - 구독을 `PAST_DUE`로 표시한다.

### 구독 해지
```text
POST /api/v1/subscriptions/cancel
```

백엔드 처리:

- 사용자의 활성 구독을 찾는다.
- `next_payment_id`가 있으면 다음 PortOne 예약 결제를 취소한다.
- 구독을 `CANCELED`로 표시한다.
- `next_payment_id`, `next_payment_scheduled_at`을 비운다.
- `current_period_end`는 유지해서 이미 결제된 기간 종료일까지 접근권을 유지한다.

### 구독 플랜 변경
```text
POST /api/v1/subscriptions/change-plan
```

요청:

```json
{
  "planCode": "plus_x2"
}
```

백엔드 처리:

- 현재 활성 구독을 찾고 목표 플랜을 검증한다.
- 업그레이드는 현재 플랜과 목표 플랜의 가격 차액만 PortOne 빌링키 결제로 즉시 청구한다.
- 업그레이드 결제가 성공하면 목표 플랜 토큰과 현재 플랜 토큰의 차액만 현재 구독 주기에 추가 지급하고, 활성 플랜을 즉시 변경한다.
- 다운그레이드는 즉시 결제/환불 없이 `scheduled_plan_id`에 다음 주기 목표 플랜을 저장한다.
- 플랜 변경 시 기존 다음 예약 결제를 취소하고, 목표 플랜 기준 다음 예약 결제를 다시 등록한다.

응답:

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

### 예약 구독 결제 웹훅
예약된 빌링키 결제도 같은 PortOne 웹훅 엔드포인트를 사용한다.

```text
POST /api/v1/payments/portone/webhook
```

백엔드 처리:

- 웹훅 서명을 검증한다.
- PortOne 결제 단건조회를 다시 수행한다.
- `payment_transaction.transaction_type`으로 단건/구독 결제를 분기한다.
- `SUBSCRIPTION` 결제이면:
  - 금액/통화를 검증한다.
  - 예약 결제를 `PAID`로 표시한다.
  - 새 결제 주기로 `current_period_start/end`를 연장한다.
  - 구독이 해지되지 않았다면 다음 반복결제를 다시 예약한다.
- 단건 토큰 결제 취소이면:
  - `payment_refund=REQUESTED` 상태의 대기 환불을 완료 처리한다.
  - 결제를 `REFUNDED`로 표시한다.
  - credit lot의 남은 수량을 `0`으로 만든다.
  - 지급된 토큰 수량만큼 wallet에서 차감한다.
  - `user_credit_ledger`에 `REFUND` 기록을 남긴다.

## DB 테이블
- `payment_product`
- `payment_transaction`
- `payment_agreement`
- `user_credit_lot`
- `payment_webhook_event`
- `payment_refund`
- `billing_key`
- `user_subscription`

`billing_key`는 현재 구독 결제 플로우에서 사용하는 PortOne 빌링키 저장 테이블이다. `user_subscription`은 구독 상태, 이용 기간, 월별 결제 기준일, 다음 예약 결제 정보, 다음 주기 적용 예정 플랜을 저장하는 핵심 테이블이다.

## 환경변수
```properties
PORTONE_API_SECRET=...
PORTONE_STORE_ID=...
PORTONE_KG_INICIS_ONE_TIME_CHANNEL_KEY=...
PORTONE_KG_INICIS_BILLING_CHANNEL_KEY=...
PORTONE_WEBHOOK_SECRET=...
```

`PORTONE_KG_INICIS_ONE_TIME_CHANNEL_KEY`에는 PortOne KG이니시스 일반/단건 결제 채널키를 넣는다.
`PORTONE_KG_INICIS_BILLING_CHANNEL_KEY`에는 PortOne KG이니시스 빌링키/정기결제 채널키를 넣는다.
`PORTONE_WEBHOOK_SECRET`에는 PortOne 웹훅 시크릿 값을 넣는다. 일반적으로 `whsec_...` 형식이다.

## 구독 정책
- 플랜 코드:
  - `plus`
  - `plus_x2`
- 구독 혜택은 기능 접근권과 현재 결제 주기 구독제 전용 토큰이다.
- 빌링키 발급 후 즉시 첫 결제를 진행한다.
- 이용 기간은 월별 결제 앵커 기준 다음 결제일까지다.
- 해지하면 다음 결제만 중단하고, 현재 결제 주기 종료일까지 이용 가능하다.
- 업그레이드는 가격/토큰 차액만 즉시 반영한다.
- 다운그레이드는 다음 결제일부터 반영하고, 그 전까지 현재 플랜과 현재 주기 토큰을 유지한다.
- 월정액은 접근권 제공 시작 후 중도 환불하지 않는다. 단, 중복 결제, 오결제, 서비스 장애는 예외로 둔다.

## 남은 작업
- 검색/질문 API에서 플랜별 사용량 제한 적용.
- PortOne 테스트모드 end-to-end 검증:
  - 단건결제.
  - 단건 환불.
  - 웹훅 서명 검증.
  - 빌링키 발급.
  - 구독 첫 결제.
  - 반복결제 예약.
  - 구독 해지.
