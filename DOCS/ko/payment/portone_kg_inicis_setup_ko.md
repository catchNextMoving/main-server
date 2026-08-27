# PortOne KG이니시스 결제 운영 준비 체크리스트

## 현재 코드 구현 상태
백엔드 코드 기준으로 PortOne 기반 KG이니시스 결제 핵심 플로우는 구현되어 있다.

구현된 범위:

- 단건 토큰 결제 준비: `POST /api/v1/payments/one-time/prepare`
- 단건 토큰 결제 확인: `POST /api/v1/payments/one-time/confirm`
- 단건 토큰 환불 요청: `POST /api/v1/payments/one-time/refund`
- 구독 빌링키 발급 준비: `POST /api/v1/subscriptions/prepare`
- 구독 시작 및 첫 결제: `POST /api/v1/subscriptions/start`
- 구독 상태 조회: `GET /api/v1/subscriptions/me`
- 구독 해지: `POST /api/v1/subscriptions/cancel`
- 구독 플랜 변경: `POST /api/v1/subscriptions/change-plan`
- PortOne 웹훅 수신/서명 검증/중복 처리: `POST /api/v1/payments/portone/webhook`
- 구독 다음 결제 예약 및 예약 결제 웹훅 처리
- 단건 결제 비동기 환불 성공 웹훅 후속 처리

아직 코드 밖에서 해야 하는 일:

- PortOne 콘솔에서 KG이니시스 결제 채널을 테스트모드로 구성
- PortOne API Secret, Store ID, 단건 결제 Channel Key, 빌링키/정기결제 Channel Key, Webhook Secret 발급 및 서버 환경변수 반영
- 웹훅 URL을 외부 HTTPS 주소로 노출하고 PortOne 콘솔에 등록
- 프론트에서 PortOne SDK 호출 연결
- Flyway 마이그레이션 적용
- PortOne 테스트모드에서 단건/환불/빌링키/구독/웹훅 end-to-end 검증

## PortOne 콘솔에서 해야 할 일
PortOne 콘솔 메뉴명은 변경될 수 있으므로 아래 항목명 기준으로 확인한다.

1. 결제 연동용 Store 또는 프로젝트를 확인한다.
2. KG이니시스 결제 채널을 생성하거나 기존 채널을 선택한다.
3. 테스트모드 채널인지 확인한다.
4. 단건 카드 결제가 가능한지 확인한다.
5. 빌링키/정기결제/자동결제 사용이 가능한 채널인지 확인한다.
6. KG이니시스 단건 결제 Channel Key를 복사한다.
7. KG이니시스 빌링키/정기결제 Channel Key를 복사한다.
8. API Secret을 발급한다.
9. Store ID를 복사한다.
10. Standard Webhooks를 생성하고 Webhook Secret을 복사한다.
11. 웹훅 URL에 백엔드 수신 주소를 등록한다.

웹훅 URL:

```text
https://{백엔드_공개_도메인}/api/v1/payments/portone/webhook
```

로컬 테스트 중이면 `localhost`는 PortOne에서 호출할 수 없다. `ngrok`, `cloudflared`, 개발 서버 배포 URL처럼 외부에서 접근 가능한 HTTPS 주소가 필요하다.

## 서버 환경변수
결제 기능에 필요한 값:

```properties
PORTONE_API_SECRET=...
PORTONE_STORE_ID=...
PORTONE_KG_INICIS_ONE_TIME_CHANNEL_KEY=...
PORTONE_KG_INICIS_BILLING_CHANNEL_KEY=...
PORTONE_WEBHOOK_SECRET=...
```

각 값의 의미:

| 환경변수 | 값 출처 | 사용 위치 |
| --- | --- | --- |
| `PORTONE_API_SECRET` | PortOne 콘솔에서 발급한 API Secret | PortOne 결제 조회, 결제 취소, 빌링키 결제, 예약 결제 API 호출 |
| `PORTONE_STORE_ID` | PortOne Store ID | 결제 조회/취소 요청 및 프론트 결제 준비 응답 |
| `PORTONE_KG_INICIS_ONE_TIME_CHANNEL_KEY` | KG이니시스 일반/단건 결제 채널 Key | 단건 토큰 결제창 호출에 사용할 결제 채널 |
| `PORTONE_KG_INICIS_BILLING_CHANNEL_KEY` | KG이니시스 빌링키/정기결제 채널 Key | 구독 빌링키 발급과 정기결제에 사용할 결제 채널 |
| `PORTONE_WEBHOOK_SECRET` | PortOne Standard Webhooks Secret | 웹훅 `webhook-signature` 검증 |

현재 `application.properties` 매핑:

```properties
portone.api-secret=${PORTONE_API_SECRET:}
portone.store-id=${PORTONE_STORE_ID:}
portone.payment.kg-inicis.one-time-channel-key=${PORTONE_KG_INICIS_ONE_TIME_CHANNEL_KEY:}
portone.payment.kg-inicis.billing-channel-key=${PORTONE_KG_INICIS_BILLING_CHANNEL_KEY:}
portone.webhook.secret=${PORTONE_WEBHOOK_SECRET:}
```

본인인증용 값은 결제와 별개다.

```properties
PORTONE_IDENTITY_CHANNEL_KEY=...
IDENTITY_HASH_SECRET=...
```

다날 본인인증으로 갈 예정이면 위 본인인증 값은 나중 단계에서 별도 정리한다.

## DB 마이그레이션
결제 테이블은 Flyway 마이그레이션으로 생성된다.

```text
weasel-core/src/main/resources/db/migration/V5__create_payment_tables.sql
weasel-core/src/main/resources/db/migration/V6__create_payment_refund_tables.sql
```

서버 설정:

```properties
spring.flyway.enabled=true
spring.jpa.hibernate.ddl-auto=validate
```

주의:

- DB에 마이그레이션이 적용되지 않으면 `ddl-auto=validate` 때문에 애플리케이션 시작이 실패할 수 있다.
- 아직 운영 DB에 반영 전이면 마이그레이션 파일명을 바꾸거나 삭제하지 말고 현재 V5/V6 기준으로 최초 반영한다.
- 이미 특정 환경 DB에 V5/V6가 적용된 뒤에는 같은 파일을 수정하면 안 된다. 그 경우 새 V7 이후 마이그레이션으로 추가 변경해야 한다.

현재 seed 상품:

| code | 유형 | 금액 | 지급/혜택 |
| --- | --- | ---: | --- |
| `token_500` | 단건 토큰 | 4,900원 | 500 토큰 |
| `token_plus` | 단건 토큰 | 14,900원 | 1,650 토큰 |
| `token_max` | 단건 토큰 | 44,900원 | 5,445 토큰 |
| `plus` | 구독 | 9,900원 | 구독 토큰 1,650개, 1주 질문 제한 100 |
| `plus_x2` | 구독 | 21,900원 | 구독 토큰 3,300개, 1주 질문 제한 200 |

## 프론트에서 해야 할 일
단건 결제:

1. 백엔드 `POST /api/v1/payments/one-time/prepare` 호출
2. 응답의 `storeId`, `channelKey`, `paymentId`, `orderName`, `amount`, `currency`, `customer`로 PortOne 결제창 호출
3. PortOne 결제 성공 후 백엔드 `POST /api/v1/payments/one-time/confirm` 호출
4. 백엔드 confirm 성공 후에만 토큰 충전 완료로 표시

구독 결제:

1. 백엔드 `POST /api/v1/subscriptions/prepare` 호출
2. 응답의 `storeId`, `channelKey`, `billingKeyMethod`, `issueId`, `issueName`, `customer`로 PortOne 빌링키 발급창 호출
3. PortOne에서 받은 `billingKey`로 백엔드 `POST /api/v1/subscriptions/start` 호출
4. `subscriptionActivated=true`일 때만 구독 활성화 처리
5. 플랜 변경은 `POST /api/v1/subscriptions/change-plan` 호출
6. 해지는 `POST /api/v1/subscriptions/cancel` 호출

프론트 화면에서 고지/동의가 필요한 내용:

- 단건 토큰은 결제일 기준 1년 만료
- 미사용 상태이고 결제 후 7일 이내면 전액 환불 가능
- 일부라도 사용한 단건 토큰은 환불 불가
- 구독은 결제일부터 현재 결제 주기 종료일까지 접근권 제공
- 구독은 접근권 제공 시작 후 중도 환불하지 않음
- 구독 해지는 다음 결제만 중단하며 현재 결제 주기 종료일까지 이용 가능
- 업그레이드는 차액 즉시 결제와 차액 구독 토큰 즉시 지급
- 다운그레이드는 다음 결제일부터 반영

## 웹훅 설정
백엔드 웹훅 엔드포인트:

```text
POST /api/v1/payments/portone/webhook
```

등록할 공개 URL:

```text
https://{백엔드_공개_도메인}/api/v1/payments/portone/webhook
```

백엔드 검증 기준:

- `webhook-id` 헤더 필수
- `webhook-timestamp` 헤더 필수
- `webhook-signature` 헤더 필수
- `PORTONE_WEBHOOK_SECRET`으로 `v1` HMAC-SHA256 서명 검증
- 웹훅 timestamp 허용 오차는 현재 5분
- 같은 `webhook-id`는 한 번만 처리
- payload만 믿지 않고 `paymentId`로 PortOne 결제 상태를 다시 조회한 뒤 내부 상태 변경

서버 운영 주의:

- 서버 시간이 크게 틀어지면 웹훅 timestamp 검증에 실패한다.
- 운영 서버는 NTP 등으로 시간 동기화가 필요하다.
- 웹훅 URL은 인증 없이 접근 가능해야 한다. 이 엔드포인트의 인증 경계는 PortOne Standard Webhooks 서명이다.
- 방화벽, 프록시, 로드밸런서가 `webhook-id`, `webhook-timestamp`, `webhook-signature` 헤더를 제거하면 안 된다.

## 테스트모드 검증 순서
최소 검증 순서:

1. 서버에 결제 환경변수 5개가 들어갔는지 확인한다.
2. 서버가 정상 기동되고 Flyway가 V5/V6를 적용했는지 확인한다.
3. `POST /api/v1/payments/one-time/prepare` 응답의 `storeId`, `channelKey`, `amount`, `customer`가 기대값인지 확인한다. `channelKey`는 `PORTONE_KG_INICIS_ONE_TIME_CHANNEL_KEY` 값이어야 한다.
4. 프론트 PortOne 결제창에서 `token_500` 단건 결제를 완료한다.
5. `POST /api/v1/payments/one-time/confirm` 후 토큰 지갑과 `user_credit_lot`이 증가했는지 확인한다.
6. 미사용 상태에서 `POST /api/v1/payments/one-time/refund`를 호출하고 환불 상태를 확인한다.
7. `POST /api/v1/subscriptions/prepare`로 `plus` 빌링키 발급 준비 응답을 확인한다. `channelKey`는 `PORTONE_KG_INICIS_BILLING_CHANNEL_KEY` 값이어야 한다.
8. 프론트 PortOne 빌링키 발급창에서 빌링키를 발급받는다.
9. `POST /api/v1/subscriptions/start`로 첫 결제를 진행한다.
10. `GET /api/v1/subscriptions/me`에서 `status=ACTIVE`, `planCode=plus`, `periodTokenRemaining=1650`인지 확인한다.
11. `POST /api/v1/subscriptions/change-plan`으로 `plus_x2` 업그레이드를 테스트한다.
12. 업그레이드 응답에서 `chargedAmount=12000`, `additionalTokenAmount=1650`, `currentPlanCode=plus_x2`인지 확인한다.
13. `POST /api/v1/subscriptions/change-plan`으로 `plus` 다운그레이드를 테스트한다.
14. 다운그레이드 응답에서 `chargedAmount=0`, `currentPlanCode=plus_x2`, `scheduledPlanCode=plus`인지 확인한다.
15. `POST /api/v1/subscriptions/cancel`로 다음 예약 결제가 취소되는지 확인한다.
16. PortOne 콘솔에서 웹훅 전송 로그와 백엔드 `payment_webhook_event` 저장 상태를 확인한다.

## 운영 전 확인할 정책/법무/운영 항목
코드 구현과 별개로 서비스 운영 전에 아래 정책은 확정해야 한다.

- 결제 화면의 상호, 대표자, 사업자 정보, 고객센터 정보 표시
- 환불 정책, 토큰 만료 정책, 구독 해지 정책 고지
- 정기결제 약관 및 다음 결제일/금액 고지
- 개인정보 처리방침에 결제 대행사/처리 위탁 내용 반영
- 영수증, 현금영수증, 카드전표 안내 방식
- 결제 실패/환불 실패 시 고객센터 처리 프로세스
- 운영자가 수동으로 상태 확인할 DB 조회/로그 확인 절차
- 테스트 채널과 운영 채널의 환경변수 분리
- KG이니시스 단건 결제 채널과 빌링키/정기결제 채널의 환경변수 분리

## 운영 전 남은 기술 작업
현재 결제 도메인 코드 기준으로 남은 주요 기술 작업:

- 프론트 PortOne SDK 실제 연동
- PortOne 테스트모드 end-to-end 검증
- 운영/스테이징 환경변수 주입
- 공개 HTTPS 웹훅 URL 배포
- 질문/검색 API에서 구독제 토큰 차감 및 1주 질문 제한 적용
- 결제 내역 조회 API가 필요하면 별도 구현
- 관리자용 환불/결제 상태 조회 도구가 필요하면 별도 구현
