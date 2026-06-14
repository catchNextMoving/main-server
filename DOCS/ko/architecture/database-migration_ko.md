# 데이터베이스 마이그레이션

## 도구
DB 스키마 변경은 Flyway로 관리한다.

## 위치
공통 애플리케이션 테이블 migration은 아래에 둔다.

```text
weasel-core/src/main/resources/db/migration
```

`weasel-api`와 `weasel-batch`가 모두 `weasel-core`에 의존하므로, 공통 migration은 두 실행 애플리케이션의 classpath에 포함된다.

## 정책
- 공통 도메인 테이블은 `weasel-core`에 둔다.
- 특정 실행 서버에서만 쓰는 metadata table은 다른 서버가 알 필요 없을 때만 해당 모듈에 둔다.
- 가능한 additive migration을 선호한다.
- 공유 환경에 적용된 migration은 수정하지 않는다.

## 현재 공통 migration

```text
V1__create_user_domain_tables.sql
V2__create_market_data_tables.sql
V3__create_chat_tables.sql
V4__create_chart_search_tables.sql
V5__create_payment_tables.sql
V6__create_payment_refund_tables.sql
```

`V1`은 사용자 계정, 토큰, 본인인증 테이블을 생성한다.
`V2`는 market symbol, kline interval, market data file, kline candle 테이블을 생성한다.
`V3`은 chat thread, message, attachment 테이블을 생성한다.
`V4`는 chart search request, result set, window feature 테이블을 생성한다.
`V5`는 payment product, transaction, agreement, credit lot, webhook event, billing key, subscription 테이블을 생성한다.
`V6`은 payment refund 테이블을 생성한다.

이후 스키마 변경은 기존 적용 migration을 수정하지 않고 `V7+` 새 migration으로 추가한다.
