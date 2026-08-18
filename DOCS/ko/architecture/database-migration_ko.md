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
V23__separate_daily_source_check_errors.sql
V24__record_market_data_file_ingestion_warnings.sql
V25__add_daily_batch_execution_history.sql
V26__add_daily_source_candle_row_counts.sql
V27__backfill_daily_source_candle_row_counts.sql
V28__add_daily_target_execution_timing.sql
V29__expand_daily_batch_execution_contract.sql
V30__index_current_symbol_lifecycle.sql
V31__add_daily_symbol_lifecycle_events.sql
V32__harden_daily_batch_admin_model.sql
V33__enforce_daily_batch_execution_snapshot_integrity.sql
V34__persist_daily_batch_target_plan_completion.sql
V35__index_global_daily_symbol_lifecycle_events.sql
V36__remove_legacy_daily_run_pipeline_state.sql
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
- `V23`: 소스 확인 HTTP 오류와 실제 미공개 상태 분리
- `V24`: 동일 CSV 행 축약 횟수와 ingestion warning 기록
- `V25`: 실제 Spring Batch 실행과 계획 대상일 이력 분리
- `V26~V27`: 원본 캔들 행 수 저장과 기존 데이터 backfill
- `V28~V29`: UTC 대상일 처리시간을 execution target snapshot으로 이전할 기반 구성
- `V30`: 현재 심볼 생명주기 조회 인덱스
- `V31`: UTC 대상일별 `NEW`·`UNSUPPORTED_COMPLETED` 이벤트
- `V32`: execution lease·enum 제약, 중복 run 시간 제거, 실제 조회 조건에 맞춘 인덱스
- `V33`: execution target과 run의 대상일 및 실행시간 무결성 강화
- `V34`: 최초 target 계획 완료 시각 저장과 재시작 시 snapshot 재사용
- `V35`: 날짜 미지정 심볼 변경 이벤트 전체 목록의 최신순·event type 필터 인덱스
- `V36`: 실제 심볼 run으로 책임이 이동한 날짜 run의 미사용 pipeline token·lease·단계 시각 제거

로컬 DB에는 통합 전 `V20~V26` 성공 이력이 존재했지만 아직 단일 개발 DB만 사용하는
출시 전 단계이므로, 2026-08-15에 `flyway_schema_history`와 schema-only 백업을 만든 뒤
V17~V19를 `repair`하고 구형 V20~V26 이력 7행을 제거했다. 캔들 및 애플리케이션 데이터와
물리 스키마는 변경하지 않았다. 당시 로컬 DB와 신규 빈 DB를 V19에 맞춘 뒤, 새 V20으로
기본키 인덱스와 중복된 캔들 lookup 인덱스만 제거한다. 캔들 row나 기본키는 변경하지 않는다.

이후 스키마 변경은 기존 적용 migration을 수정하지 않고 현재 최신 버전 다음 번호의 새 migration으로 추가한다.
