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
- 이미 적용한 migration을 설치 전에 통합해야 하는 예외 상황에서는 실제 스키마를 변경하지 않고,
  이력 백업·빈 DB 신규 설치·Flyway `repair`·`validate`를 모두 검증한 뒤 처리한다.

## 현재 공통 migration

```text
V1__create_user_domain_tables.sql
V2__create_market_data_tables.sql
V3__create_chat_tables.sql
V4__create_chart_search_tables.sql
V5__create_payment_tables.sql
V6__create_payment_refund_tables.sql
...
V17__create_market_symbol_observation_catalog.sql
V18__add_market_data_file_ingestion_lease.sql
V19__create_daily_market_data_pipeline.sql
V20__drop_redundant_kline_candle_lookup_index.sql
V21__add_daily_pipeline_retry_exhaustion.sql
V22__harden_daily_batch_admin_and_retry_policy.sql
V23__harden_daily_market_data_observability.sql
V24__backfill_daily_source_candle_counts.sql
V25__create_daily_batch_execution_audit.sql
V26__create_daily_symbol_lifecycle_observability.sql
...
V37__allow_market_data_source_gap_warnings.sql
V38__add_chart_search_account_tier.sql
```

`V1`은 사용자 계정, 토큰, 본인인증 테이블을 생성한다.
`V2`는 market symbol, kline interval, market data file, kline candle 테이블을 생성한다.
`V3`은 chat thread, message, attachment 테이블을 생성한다.
`V4`는 chart search request, result set, window feature 테이블을 생성한다.
`V5`는 payment product, transaction, agreement, credit lot, webhook event, billing key, subscription 테이블을 생성한다.
`V6`은 payment refund 테이블을 생성한다.

Binance 일별 자동화의 기반 스키마는 응집도 기준으로 V17~V19에 정리되어 있고, 이후 변경은 전진 migration으로 추가한다.

- `V17`: 심볼 provider 관측 metadata, 서로 다른 날짜의 누락 횟수, 상태 이력
- `V18`: `market_data_file` ingestion claim·lease·재시도 상태
- `V19`: 날짜 coordinator, 심볼별 pipeline run, expected-file manifest
- `V20`: 기본키와 완전히 중복된 `idx_kline_candle_lookup` 제거
- `V21`: pipeline 재시도 소진 상태와 3회 경고·6회 `STALE` 정책
- `V22`: 날짜별 pipeline 실패 제한과 어드민 조회 인덱스
- `V23`: 소스 확인 오류·동일 CSV 행 경고·원본 캔들 처리량을 위한 최종 관측 스키마
- `V24`: 적재 완료 파일을 기준으로 기존 날짜·심볼 run의 원본 캔들 처리량 backfill
- `V25`: 실제 Spring Batch 실행과 대상일 snapshot의 최종 감사 모델 및 날짜 run 레거시 실행 상태 제거
- `V26`: 현재 심볼 상태와 UTC 대상일별 `NEW`·`UNSUPPORTED_COMPLETED` 이벤트의 최종 관측 모델

로컬 DB에는 통합 전 `V20~V26` 성공 이력이 존재했지만 아직 단일 개발 DB만 사용하는
출시 전 단계이므로, 2026-08-15에 `flyway_schema_history`와 schema-only 백업을 만든 뒤
V17~V19를 `repair`하고 구형 V20~V26 이력 7행을 제거했다. 캔들 및 애플리케이션 데이터와
물리 스키마는 변경하지 않았다. 당시 로컬 DB와 신규 빈 DB를 V19에 맞춘 뒤, 새 V20으로
기본키 인덱스와 중복된 캔들 lookup 인덱스만 제거한다. 캔들 row나 기본키는 변경하지 않는다.

V38은 검색 접수 등급 migration이다. `chart_search_request.account_tier`에 검색 접수 당시 이용 등급을 저장한다.
기존 검색 기록과 이전 서버의 요청은 `FREE`를 기본값으로 사용하고, `FREE` / `PAID`만 허용한다.
공통 스키마에는 V53까지 포함된다. V40은 검색엔진 레지스트리, V41은 Binance USD-M 거래일지 additive schema, V42는 사용자별 active 거래일지 sync를 하나로 제한하는 부분 unique index다. 거래일지 migration은 기존 `user_account`, `market_symbol`, `kline_candle` 경계만 사용하고 검색 feature·embedding·sidecar 객체와 FK 또는 런타임 의존성을 두지 않는다. 기존 적용 migration은 수정하지 않는다.

V52는 Python 지원 길이 12~144의 빈 V2 가격 사이드카·함수와 준비 단위 56개를 추가한다. 과거 데이터 복사와 HNSW 생성은 일반 기동에서 수행하지 않으며 DB 쓰기·소유권을 가진 운영 계정의 별도 작업이다. 적용 순서·권한·기존 실험 데이터 수용은 [검색 V2 운영](../search/search-v2-operations_ko.md)을 따른다.

V53은 매매일지 보관 건수·UTC 일별 매매·금융 집계 테이블을 생성하고 기존 원본을 집계한 뒤 문장 단위 트리거로 유지한다. 초기 집계 동안 원본 쓰기를 잠그므로 동기화가 없는 시간에 적용한다. API의 보관 건수와 청산 매매 통계는 이 집계를 읽고, 기존 금융 합계·누적 시계열은 원본 조회를 유지한다.

개발 DB에 실험용 `V52__add_trading_journal_read_aggregates.sql`이 이미 적용된 경우, 이력·스키마를 백업하고 해당 SQL과 V53의 체크섬 및 실제 집계 객체를 대조한 뒤 그 이력의 버전·파일명만 V53으로 정렬한다. 기존 집계 SQL을 재실행하거나 V2의 체크섬으로 덮어쓰지 않는다. 비어 있는 V52는 일회성 `outOfOrder=true`로 실제 적용하고, 이후 기본 설정의 Flyway 검증을 통과해야 한다. 이 절차는 해당 실험 이력이 있는 개발 DB에만 해당하며 일반 신규 설치는 V52, V53 순서로 실행한다.
