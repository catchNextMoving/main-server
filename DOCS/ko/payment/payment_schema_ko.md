# 결제 스키마 문서

## 범위
PortOne 기반 KG이니시스 결제 연동을 위해 추가한 결제, 구독, 환불, 유료 토큰 lot 스키마를 정리한다.

소스 마이그레이션:

```text
weasel-core/src/main/resources/db/migration/V5__create_payment_tables.sql
weasel-core/src/main/resources/db/migration/V6__create_payment_refund_tables.sql
```

## 설계 요약
- `payment_product`는 판매 상품 마스터다. 가격, 통화, 단건 지급 토큰 수, 구독 주기별 토큰 수, 구독 플랜 제한값을 가진다.
- `payment_transaction`은 실제 결제 시도/결제 결과 스냅샷이다. 상품 가격이 나중에 바뀌어도 이미 생성된 결제의 금액 검증은 이 테이블 기준으로 한다.
- `payment_agreement`는 단건 토큰 구매 전 동의 내역이다. 토큰 만료, 환불 제한, 즉시 공급 동의를 기록한다.
- `user_credit_lot`은 유료 단건 결제로 지급된 토큰 묶음이다. 1년 만료와 환불 가능 여부 판단에 사용한다.
- `payment_webhook_event`는 PortOne 웹훅 원문과 처리 상태를 저장한다. `event_id` unique로 웹훅 중복 처리를 막는다.
- `billing_key`는 PortOne 빌링키를 저장한다. 카드번호 같은 원천 결제수단 정보는 저장하지 않는다.
- `user_subscription`은 사용자의 현재 구독 상태, 결제 주기, 구독 주기별 토큰 잔여량, 다음 예약 결제 정보, 다음 주기 적용 예정 플랜을 저장한다.
- `payment_refund`는 단건 토큰 결제 환불 요청/성공/실패 상태를 저장한다.

## 관계 요약
```text
user_account 1 - N payment_transaction
payment_product 1 - N payment_transaction
payment_transaction 1 - 1 payment_agreement
payment_transaction 1 - 1 user_credit_lot
payment_transaction 1 - 1 payment_refund
user_account 1 - N billing_key
user_account 1 - N user_subscription
payment_product 1 - N user_subscription(plan_id)
payment_product 1 - N user_subscription(scheduled_plan_id)
billing_key 1 - N user_subscription
```

## payment_product
판매 상품 마스터 테이블.

주요 컬럼:

| 컬럼 | 설명 |
| --- | --- |
| `code` | 상품 코드. API 요청의 `productCode` 또는 `planCode`와 매칭된다. |
| `name` | 주문명 또는 화면 표시용 이름. |
| `product_type` | `ONE_TIME_TOKEN`, `SUBSCRIPTION`. |
| `price_amount` | 결제 금액. KRW 기준 정수. |
| `currency` | 통화. 현재 `KRW`. |
| `token_amount` | 단건 토큰 상품 지급량. 구독 상품은 `null`. |
| `subscription_token_amount` | 구독 플랜의 주기별 구독 토큰 지급량. 단건 상품은 `null`. |
| `billing_period_days` | 구독 플랜 메타값. 현재 월정액은 실제 계산을 `billing_anchor_day`로 한다. |
| `weekly_question_limit` | 플랜별 1주 질문 제한 임시값. |
| `active` | 판매 가능 여부. |

현재 seed:

| code | type | price | benefit |
| --- | --- | ---: | --- |
| `token_500` | `ONE_TIME_TOKEN` | 4,900 | 500 tokens |
| `token_plus` | `ONE_TIME_TOKEN` | 14,900 | 1,650 tokens |
| `token_max` | `ONE_TIME_TOKEN` | 44,900 | 5,445 tokens |
| `plus` | `SUBSCRIPTION` | 9,900 | feature access, 1,650 subscription tokens, 100/week |
| `plus_x2` | `SUBSCRIPTION` | 21,900 | feature access, 3,300 subscription tokens, 200/week |

## payment_transaction
결제 거래 스냅샷 테이블.

주요 컬럼:

| 컬럼 | 설명 |
| --- | --- |
| `user_id` | 결제 사용자. |
| `product_id` | 결제 상품. |
| `payment_id` | 서버가 생성한 PortOne 결제 ID. unique. |
| `transaction_type` | `ONE_TIME`, `SUBSCRIPTION`. |
| `status` | `READY`, `PAID`, `FAILED`, `CANCELED`, `REFUNDED`. |
| `provider` | 현재 `PORTONE`. |
| `channel_key` | PortOne 결제 채널 키. |
| `order_name` | PortOne 주문명. |
| `amount` | 결제 생성 시점의 상품 금액 스냅샷. |
| `currency` | 결제 생성 시점의 통화 스냅샷. |
| `paid_at` | 결제 성공 시각. |
| `failed_at` | 결제 실패 처리 시각. |
| `canceled_at` | 취소/환불 처리 시각. |
| `failure_reason` | 실패 사유. |

중요 정책:

- 결제 확인 시 PortOne 조회 결과의 금액/통화와 `payment_transaction.amount/currency`를 비교한다.
- 상품 가격이 바뀌어도 이미 생성된 결제는 `payment_transaction` 스냅샷 기준으로 검증한다.

인덱스:

| 인덱스 | 목적 |
| --- | --- |
| `idx_payment_transaction_user_id_created_at` | 사용자별 결제 내역 조회. |
| `idx_payment_transaction_status` | 상태별 결제 조회. |

## payment_agreement
단건 토큰 결제 전 사용자 동의 기록.

주요 컬럼:

| 컬럼 | 설명 |
| --- | --- |
| `user_id` | 동의 사용자. |
| `payment_transaction_id` | 연결된 결제 거래. unique. |
| `agreement_type` | 현재 `ONE_TIME_TOKEN_PURCHASE`, 향후 `SUBSCRIPTION_PURCHASE` 가능. |
| `terms_version` | 동의 약관 버전. |
| `token_expiration_agreed` | 유료 토큰 1년 만료 동의. |
| `refund_policy_agreed` | 사용 후 환불 불가 정책 동의. |
| `immediate_supply_agreed` | 결제 확인 후 즉시 공급 동의. |
| `agreed_at` | 동의 시각. |

## user_credit_lot
유료 단건 결제로 지급된 토큰 lot.

주요 컬럼:

| 컬럼 | 설명 |
| --- | --- |
| `user_id` | 토큰 소유 사용자. |
| `payment_transaction_id` | 토큰을 발생시킨 결제. unique. |
| `original_amount` | 최초 지급 토큰 수량. |
| `remaining_amount` | 남은 토큰 수량. |
| `expires_at` | 결제 승인 시각 기준 1년 만료 시각. |

중요 정책:

- 환불 가능 여부는 해당 lot이 미사용인지로 판단한다.
- 환불 성공 시 `remaining_amount`를 0으로 만들고 지갑 잔액에서 지급량만큼 차감한다.
- 실제 토큰 차감 로직에서는 만료일이 빠른 유료 lot부터 차감해야 한다. 이 부분은 질문/검색 API 과금 구현 시 추가한다.

인덱스:

| 인덱스 | 목적 |
| --- | --- |
| `idx_user_credit_lot_user_expires_at` | 사용자별 만료 임박 lot 조회와 차감 순서 계산. |

## payment_webhook_event
PortOne 웹훅 수신/처리 기록.

주요 컬럼:

| 컬럼 | 설명 |
| --- | --- |
| `event_id` | 검증된 웹훅 ID. unique. |
| `event_type` | PortOne 이벤트 타입. |
| `payment_id` | 이벤트에서 추출한 결제 ID. |
| `raw_payload` | 웹훅 원문. |
| `processed` | 내부 처리 완료 여부. |
| `received_at` | 수신 시각. |
| `processed_at` | 처리 완료 시각. |

중요 정책:

- 웹훅 인증은 PortOne Standard Webhooks 서명 검증으로 한다.
- `event_id` unique 제약으로 같은 웹훅이 여러 번 와도 내부 상태 변경은 한 번만 한다.
- 웹훅 payload만 믿지 않고 `payment_id`로 PortOne 결제 단건 조회를 다시 수행한다.

## billing_key
PortOne 빌링키 저장 테이블.

주요 컬럼:

| 컬럼 | 설명 |
| --- | --- |
| `user_id` | 빌링키 소유 사용자. |
| `billing_key` | PortOne에서 발급받은 빌링키. unique. |
| `provider` | 현재 `PORTONE`. |
| `channel_key` | 빌링키 발급 채널 키. |
| `status` | `ACTIVE`, `REVOKED`. |
| `issued_at` | 발급 시각. |
| `revoked_at` | 폐기 시각. |

중요 정책:

- 카드번호, CVC, 유효기간 같은 원천 결제수단 정보는 저장하지 않는다.
- 구독 첫 결제와 반복 결제는 이 빌링키로 PortOne에 요청한다.

## user_subscription
사용자 구독 상태 테이블.

주요 컬럼:

| 컬럼 | 설명 |
| --- | --- |
| `user_id` | 구독 사용자. |
| `plan_id` | 현재 활성 구독 플랜. `payment_product`의 `SUBSCRIPTION` 상품. |
| `scheduled_plan_id` | 다음 결제일부터 적용할 예정 플랜. 다운그레이드 예약에 사용한다. |
| `billing_key_id` | 결제에 사용할 빌링키. |
| `status` | `PENDING`, `ACTIVE`, `PAST_DUE`, `CANCELED`, `EXPIRED`. |
| `current_period_start` | 현재 이용 기간 시작 시각. |
| `current_period_end` | 현재 이용 기간 종료 및 다음 결제 예정 시각. |
| `billing_anchor_day` | 최초 결제일 기준 월별 결제 기준일. |
| `canceled_at` | 해지 요청 처리 시각. |
| `next_payment_id` | 다음 PortOne 예약 결제 ID. nullable unique. |
| `next_payment_scheduled_at` | 다음 예약 결제 시각. |
| `period_token_amount` | 현재 구독 주기에 지급된 구독제 전용 토큰 수량. |
| `period_token_remaining` | 현재 구독 주기에 남은 구독제 전용 토큰 수량. |

월정액 결제일 정책:

- 첫 결제가 성공한 한국 날짜의 일자를 `billing_anchor_day`로 저장한다.
- 다음 결제는 매월 같은 일자에 예약한다.
- 해당 월에 같은 일자가 없으면 그 달의 마지막 날로 앞당긴다.
- 짧은 달 이후에는 원래 `billing_anchor_day`로 복귀한다.
- 예: 1월 30일 결제, 2월 28일 또는 29일 결제, 3월 30일 결제.
- 업그레이드는 가격 차액 결제 성공 후 즉시 `plan_id`를 목표 플랜으로 변경하고 구독제 토큰 차액을 현재 주기에 추가한다.
- 다운그레이드는 `scheduled_plan_id`에 목표 플랜을 저장하고 다음 예약 결제 성공 시 `plan_id`로 반영한다.

인덱스:

| 인덱스 | 목적 |
| --- | --- |
| `idx_user_subscription_user_status` | 사용자별 현재 구독 상태 조회. |
| `uk_user_subscription_next_payment_id` | 예약 결제 웹훅을 구독과 1:1로 연결. |

## payment_refund
단건 토큰 결제 환불 상태 테이블.

주요 컬럼:

| 컬럼 | 설명 |
| --- | --- |
| `payment_transaction_id` | 환불 대상 결제. unique. |
| `cancellation_id` | PortOne 취소 ID. unique nullable. |
| `status` | `REQUESTED`, `SUCCEEDED`, `FAILED`. |
| `reason` | 환불 사유. |
| `amount` | 환불 금액 스냅샷. |
| `currency` | 환불 통화 스냅샷. |
| `requested_at` | 환불 요청 시각. |
| `succeeded_at` | 환불 성공 시각. |
| `failed_at` | 환불 실패 시각. |
| `failure_reason` | 환불 실패 사유. |

중요 정책:

- 같은 결제는 `payment_refund`를 하나만 가진다.
- PortOne 취소가 즉시 성공하면 `SUCCEEDED`로 기록하고 토큰 lot과 wallet을 즉시 차감한다.
- PortOne 취소가 `REQUESTED`이면 지갑과 lot은 그대로 두고, 이후 취소 성공 웹훅에서 후속 처리한다.
- PortOne 취소가 실패하면 `FAILED`로 기록한다.

인덱스:

| 인덱스 | 목적 |
| --- | --- |
| `idx_payment_refund_status` | 요청/실패 환불 상태별 운영 조회. |

## 상태 전이 요약
단건 결제:

```text
payment_transaction.READY
-> PAID
-> REFUNDED
```

단건 결제 실패:

```text
payment_transaction.READY
-> FAILED
```

환불:

```text
payment_refund.REQUESTED
-> SUCCEEDED
```

```text
payment_refund.REQUESTED
-> FAILED
```

구독:

```text
user_subscription.PENDING
-> ACTIVE
-> CANCELED
```

```text
user_subscription.PENDING
-> PAST_DUE
```

예약 결제 실패:

```text
user_subscription.ACTIVE
-> PAST_DUE
```

## 남은 스키마 관련 후보
- 결제 내역 조회 API를 붙일 때 `payment_transaction` 조회 조건과 페이징 정책 문서화.
- 운영자 환불/강제 조정 기능이 필요해지면 관리자 액션 로그 테이블 검토.
- 실제 질문/검색 과금 구현 시 plan limit 사용량 집계 테이블 또는 Redis 키 설계 추가.
