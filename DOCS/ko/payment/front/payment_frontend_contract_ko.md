# 결제 프론트 연동 API 계약

## 범위
PortOne 기반 KG이니시스 결제 연동을 위한 프론트-백엔드 계약이다.

현재 백엔드 기준 구현 범위:

- 단건 토큰 결제 준비/확인/환불
- 구독 빌링키 발급 준비/즉시 결제/다음 결제 예약/구독 해지
- 구독 상태 조회
- 구독 플랜 변경
- PortOne 웹훅 서명 검증 및 후속 처리
- 결제 도메인 에러 응답 정리

## 구독 상태 조회
```text
GET /api/v1/subscriptions/me
```

구독이 없는 경우:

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

구독이 있는 경우:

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

`accessActive=true`이면 구독 전용 기능 접근을 허용한다.
구독 해지 후에도 `currentPeriodEnd` 전까지는 `accessActive=true`가 될 수 있다.

## 월정액 결제일 정책
- 구독은 단순 30일 간격이 아니라 월별 앵커 결제일 기준으로 반복 결제한다.
- 최초 결제가 완료된 한국 날짜가 `billingAnchorDay`가 된다.
- 매월 같은 일자에 다음 결제를 예약한다.
- 다음 달에 해당 일자가 없으면 그 달의 마지막 날로 앞당긴다.
- 짧은 달 때문에 앞당겨진 뒤에도 이후 달에는 원래 앵커 일자로 복귀한다.
- 예: 1월 30일 결제 → 2월 28일 또는 29일 결제 → 3월 30일 결제.

## 단건 토큰 결제 플로우
상품 코드:

- `token_500`: 4,900원, 500토큰.
- `token_plus`: 14,900원, 1,650토큰.
- `token_max`: 44,900원, 5,445토큰.

1. 프론트에서 만료, 환불, 즉시 지급 동의 체크를 받은 뒤 `POST /api/v1/payments/one-time/prepare`를 호출한다.
2. 응답의 `storeId`, `channelKey`, `paymentId`, `orderName`, `amount`, `currency`, `customer`로 PortOne `requestPayment`를 호출한다.
3. PortOne 클라이언트 결제 성공 후 `POST /api/v1/payments/one-time/confirm`을 호출한다.
4. 백엔드 confirm 성공 후에만 토큰 지급 완료로 처리한다.
5. 환불 요청은 `POST /api/v1/payments/one-time/refund`를 호출한다.

환불 응답:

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

## 구독 결제 플로우
1. 화면 진입 시 `GET /api/v1/subscriptions/me`로 현재 구독 상태를 조회한다.
2. 플랜 선택 후 `POST /api/v1/subscriptions/prepare`를 호출한다. `planCode`는 `plus` 또는 `plus_x2`다.
3. 응답의 `storeId`, `channelKey`, `billingKeyMethod`, `issueId`, `issueName`, `customer`로 PortOne `requestIssueBillingKey`를 호출한다.
4. PortOne에서 빌링키를 받으면 `POST /api/v1/subscriptions/start`를 호출한다.
5. 응답의 `subscriptionActivated=true`일 때만 구독 접근권을 활성화한다.
6. 해지는 `POST /api/v1/subscriptions/cancel`을 호출한다. 다음 결제 예약은 취소되지만 `currentPeriodEnd`까지 접근권은 유지된다.
7. 플랜 변경은 `POST /api/v1/subscriptions/change-plan`을 호출한다. 업그레이드는 차액만 즉시 결제하고 차액 토큰만 즉시 지급한다. 다운그레이드는 다음 결제일부터 반영되며 `scheduledPlanCode`로 예정 플랜을 표시한다.

`customer`는 `{ customerId, fullName, phoneNumber, email }` 형태다. `phoneNumber`는 마이페이지의
`PATCH /api/v1/auth/me`에서 먼저 등록해야 한다. 이 값은 KG이니시스 결제 연락처이며 별도
본인인증 완료를 의미하지 않는다. 국제 사용자는 국가번호를 포함한 E.164 번호를 등록해야 하며,
연락처가 없으면 결제 준비 API는 `409 PAYMENT_PHONE_REQUIRED`를 반환한다. 프론트는 이 코드를 기준으로 마이페이지의 전화번호 입력을 안내할 수 있다.

## 구독 플랜 변경
```text
POST /api/v1/subscriptions/change-plan
```

요청:

```json
{
  "planCode": "plus_x2"
}
```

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

정책:

- 업그레이드는 현재 플랜과 목표 플랜의 실 결제 금액 차액만 청구한다.
- 업그레이드는 현재 구독 주기에 목표 플랜 토큰과 현재 플랜 토큰의 차액만 추가 지급한다.
- 다운그레이드는 현재 구독 주기에는 플랜과 구독 토큰을 유지하고, 다음 결제일부터 낮은 플랜으로 예약한다.
- 플랜 변경 시 기존 다음 예약 결제는 취소하고 목표 플랜 기준의 다음 예약 결제를 다시 등록한다.

## 에러 응답
결제 도메인 API는 아래 형식으로 에러를 반환한다.

```json
{
  "code": "PAYMENT_STATE_CONFLICT",
  "message": "Refund window has expired.",
  "details": {},
  "timestamp": "2026-06-12T00:00:00Z"
}
```

에러 코드:

- `INVALID_PAYMENT_REQUEST`: 요청값 누락/오류, 존재하지 않는 결제/상품/플랜, 현재 사용자 소유가 아닌 결제. HTTP 400.
- `PAYMENT_PHONE_REQUIRED`: 결제 고객 전화번호 미등록. `details.parameter`는 `phoneNumber`. HTTP 409.
- `PAYMENT_STATE_CONFLICT`: 요청 형식은 맞지만 현재 상태상 처리 불가. 중복 환불, 토큰 사용 후 환불, 환불 가능 기간 만료, 이미 활성 구독 존재, 활성 구독 없음 등이 해당한다. HTTP 409.
- `PORTONE_API_ERROR`: 백엔드가 PortOne API 호출 중 실패. HTTP 502. 프론트는 결제/환불 성공으로 처리하면 안 된다.
- `PAYMENT_REQUEST_REJECTED`: 웹훅 서명 오류처럼 명시적으로 거절된 요청. HTTP 상태는 거절 사유를 따른다.

실패 처리 규칙:

- 빌링키 즉시 결제가 PortOne에서 정상 응답됐지만 결제 완료 상태가 아니면 API는 성공 응답으로 `paid=false`, `subscriptionActivated=false`를 반환한다.
- 환불 API가 `refundRequested=true`, `refundSucceeded=false`, `refundStatus=REQUESTED`를 반환하면 PortOne 비동기 취소 요청이 접수된 상태다. 실제 지갑 차감과 환불 완료 처리는 취소 성공 웹훅 후 수행된다.
- 환불 API가 `refundRequested=false`, `refundSucceeded=false`, `refundStatus=FAILED`를 반환하면 PortOne 취소 실패 응답이다. `failureReason`을 사용자 안내/운영 로그에 활용한다.
- 환불 검증 실패는 위 에러 응답으로 반환되며 PortOne 취소 API를 호출하지 않는다.
- PortOne 통신 실패는 `PORTONE_API_ERROR`로 반환되며 프론트는 재시도 안내를 표시한다.
