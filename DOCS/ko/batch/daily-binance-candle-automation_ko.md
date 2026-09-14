# Binance 일별 캔들 자동화 설계

## 목적

Binance public data의 일별 ZIP을 기준으로 전일 UTC 캔들을 수집하고, 파생봉과 fixed-window chart feature까지 생성하는 Spring Boot Batch 파이프라인을 정의한다.

이 문서는 배치 애플리케이션 내부의 책임과 운영 정책을 다룬다. 서버 장비, 외부 스케줄러, 배포와 알림 설정은 배포 환경에서 관리·검증한다. 클래스별 연결은 [일일 배치 코드 지도](code/01-daily_ko.md)를 따른다.

## 확정 범위

- 대상 시장은 `SPOT`, `USD_M_FUTURES`다.
- 대상 quote asset은 `USDT`다.
- 원본 수집 interval은 `5m`, `1h`, `1d`다.
- 기존 정책에 따라 파생봉을 생성한다.
  - `5m -> 15m,30m`
  - `1h -> 2h,4h,6h,8h,12h`
  - `1d -> 3d,1w,1M,1y`
- chart feature는 현재 구현된 fixed-window만 생성한다.
- multi-scale feature 생성은 이번 범위에 포함하지 않는다.
- REST API 또는 WebSocket을 이용한 실시간 캔들 수집은 이번 범위에 포함하지 않는다.
- Binance public data의 daily ZIP만 일별 수집 원본으로 사용한다.

## 현재 구현 상태

현재 구현된 기능:

- `kline_candle`의 KST 월 경계 파티션 생성
- Binance `exchangeInfo`의 현재 `TRADING` 심볼 조회
- 조회한 신규 심볼의 `market_symbol` 자동 등록
- Binance 전체 심볼 상태 동기화와 상태 변경 이력 저장
- 필터 범위의 `exchangeInfo` 응답이 비정상적으로 0건이면 전체 누락 처리를 중단하고 Job 실패
- 서로 다른 UTC 날짜 3회의 정상 응답에서 누락된 기존 심볼의 `DELISTED` 전환
- 대상 UTC 날짜와 수집 범위별 일별 실행 상태 저장
- 최초 확인 시 기대 심볼과 `5m,1h,1d` 파일 manifest 고정
- ZIP과 CHECKSUM 공개 판정 및 `날짜 + 시장 + 심볼` 작업 단위별 독립 처리
- 4시간 소스 재확인, 공개 시작 후 3회 지연 경고와 6회 장기 지연 종료
- 어제 UTC와 과거 미완료 run을 함께 복구하는 일별 coordinator
- 공식 SHA-256 CHECKSUM 검증 후 ZIP 공개
- 시장과 기간 유형별 다운로드 경로 분리
- 만료된 `IMPORTING` lease 복구, 일일 pipeline의 실행별 2회 재시도, 기존 `ingest-pending`의 누적 최대 3회 재시도
- UTC 일 범위와 겹치는 파생봉 버킷 증분 집계
- manifest 파일 전체 적재부터 fixed-window 생성까지 연결한 `run-daily-pipeline` Job
- 단계별 완료 시각·결과 건수·실패 단계 저장과 완료 단계 이후 재개
- 동일 pipeline 단계의 외부 실행이 run 생성 시 저장한 제한에 도달하면 `RETRY_EXHAUSTED`로 자동 재시도 종료. 기본 제한은 3회
- ZIP 내부 대상 기간·시간 연속성 및 DB 저장 행 수 검증
- daily/monthly ZIP discovery와 `market_data_file` 큐 등록
- pending ZIP 다운로드, 파싱, 멱등 upsert
- 월 범위 파생봉 생성
- 일 또는 월 범위 fixed-window feature 생성
- Job 완료 후 Spring application context와 공유 worker pool을 정상 종료하고 process exit code 반환

Spring Boot Batch 내부의 일별 수집 범위는 구현되어 있다. 실제 반복 호출 시각, 프로세스 관리, 알림과 장애 복구 운영의 적용 여부는 해당 배포 환경에서 별도로 확인한다.

Spring Batch 실행 자체가 `COMPLETED`면 프로세스 종료 코드는 `0`, Job/Step이 실패하면 `1`이다. 개별 심볼의 처리 실패는 다른 심볼을 계속 처리하고 DB에 `FAILED` 또는 `RETRY_EXHAUSTED`로 남기는 도메인 상태이므로, coordinator Step 자체가 정상 종료했다면 프로세스 코드는 `0`일 수 있다. 따라서 운영 알림은 OS 종료 코드뿐 아니라 일별 run·심볼 상태도 함께 봐야 한다.

## 일별 파이프라인 기준

대상 날짜는 `어제 UTC`로 계산한다. 수동 복구와 테스트를 위해 명시적인 `target-day`도 지원한다.

권장 단계:

```text
1. 대상 UTC 일자와 기대 심볼 스냅샷 결정
2. 대상 시간 범위가 걸치는 kline_candle 파티션 멱등 보장
3. 기대 daily ZIP과 CHECKSUM의 공개 여부 확인
4. 한 심볼의 `5m,1h,1d` 기대 파일이 모두 준비되면 해당 심볼 ingestion 실행
5. 해당 심볼의 CHECKSUM, ZIP, CSV, 캔들 시간 범위 검증
6. 해당 심볼의 일 범위 파생봉 증분 집계
7. 해당 심볼의 일 범위 fixed-window feature 생성
8. 심볼별 결과를 합산해 날짜 run 상태와 결과 건수 갱신
```

개별 S3 객체가 원자적으로 공개된다는 것은 ZIP 하나가 업로드 중인 부분 파일로 조회되지 않는다는 의미다. 같은 날짜의 모든 심볼과 interval 파일이 동시에 공개된다는 의미는 아니다. 따라서 파이프라인은 기대 파일 집합을 별도로 계산하되, 날짜 전체가 아니라 각 `시장 + 심볼`의 `5m,1h,1d` 묶음을 처리 가능 조건으로 판정한다.

## 통합 일별 Job

배치 서버 내부의 전체 흐름은 `run-daily-pipeline`으로 실행한다.

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=run-daily-pipeline --target-day=2026-08-13 --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --intervals=TARGET"
```

`target-day`를 생략하면 어제 UTC를 기준일로 사용한다. coordinator는 기준일과 같은 scope의 과거 미완료 run을 오래된 날짜부터 함께 계획한다. 기본적으로 한 실행에서 최대 3개 날짜를 처리하며 `--coordinator-max-runs`로 2~31 사이에서 조정한다.

처리할 기준일이나 과거 미완료 run이 없으면 선행 계획 단계가 심볼 카탈로그 동기화를 건너뛴다. 따라서 모두 `COMPLETED`이거나 자동 재시도에서 제외된 `STALE`/`RETRY_EXHAUSTED`만 남은 경우 Binance API, public data, 다운로드, 적재, 집계와 feature 생성 호출은 발생하지 않는다.

소규모 실검증에서는 `--symbols`로 일별 manifest 자체를 제한한다. 필터가 다른 실행은 scope key도 다르므로 전체 운영 manifest와 섞이지 않는다. `--symbols=ALL` 또는 옵션 생략은 전체 심볼 범위다.

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=run-daily-pipeline --target-day=2026-08-13 --market-types=SPOT --symbols=BTCUSDT --quote-assets=USDT --intervals=TARGET"
```

```text
날짜 run (전체 현황과 합계)
  ├─ SPOT:BTCUSDT  READY → INGESTING → AGGREGATING → GENERATING_FEATURES → COMPLETED
  ├─ SPOT:ETHUSDT  WAITING_SOURCE → 3회 SOURCE_NOT_READY → 6회 STALE
  ├─ SPOT:SOLUSDT  FAILED(1/N, 2/N) → RETRY_EXHAUSTED(N/N, 기본 N=3)
  └─ USD-M:BTCUSDT COMPLETED

날짜 run 최종 상태
  ├─ 모든 심볼 COMPLETED                    → COMPLETED
  ├─ 재시도 가능 실패 심볼 존재              → FAILED 후 해당 심볼만 재개
  ├─ 완료 심볼 + 6회 누락 심볼만 남음        → STALE
  ├─ pipeline 재시도 소진 심볼 존재          → RETRY_EXHAUSTED
  └─ 아직 확인 중인 심볼 존재               → WAITING_SOURCE / SOURCE_NOT_READY
```

- 소스가 아직 준비되지 않은 심볼은 준비 상태와 누락 목록만 갱신하고, 준비된 다른 심볼은 즉시 처리한다.
- 심볼 manifest의 각 항목을 실제 `market_data_file`과 연결하고, 해당 심볼 파일들만 적재 대상으로 사용한다.
- 한 심볼의 기대 파일이 모두 `IMPORTED`일 때 해당 심볼의 파생봉 집계를 시작한다.
- 해당 심볼의 세 source interval 파생봉 집계가 모두 끝난 뒤 그 심볼의 fixed-window만 생성한다.
- 전체 배치 실행 동안 공유하는 고정 worker pool이 서로 다른 심볼을 병렬 처리한다. 기본 worker 수는 4이며 `--daily-symbol-worker-count`로 1~64 사이에서 조정한다.
- 각 worker는 맡은 심볼을 `INGESTING -> AGGREGATING -> GENERATING_FEATURES -> COMPLETED` 순서로 끝까지 처리한다. 동일 심볼 내부 단계와 세 원본 interval 적재는 데이터 의존성 때문에 순차 실행한다.
- executor queue에는 심볼 수만큼 task를 제출하지 않고 최대 worker 수만큼의 loop만 제출한다. 각 loop가 대상 목록에서 다음 심볼을 가져가므로 실행 중 동시 심볼 수와 executor queue 사용량이 제한된다.
- 일일 파이프라인의 feature 요청은 항상 한 심볼이므로 별도 1-thread executor를 만들지 않고 현재 worker에서 계산한다. 따라서 심볼 worker 안에 중첩 worker pool이 생기지 않는다.
- multi-scale 생성은 호출하지 않는다.
- 심볼별 완료 시각이 저장된 단계는 재실행 시 건너뛰며, `FAILED` 심볼은 최초 미완료 단계부터 재개한다.
- 심볼 pipeline 실패는 같은 배치 실행 안에서 즉시 재시도하거나 마지막에 다시 queue에 넣지 않는다. 해당 worker는 다음 심볼을 처리하고, 실패 심볼은 다음 외부 스케줄러 호출에서 최초 미완료 단계부터 재개한다.
- `--pipeline-failure-limit` 값은 manifest를 처음 만드는 시점에 `daily_market_data_run.pipeline_failure_limit`으로 저장한다. 기본값은 3, 허용 범위는 1~100이다. 이후 같은 run을 재실행할 때 실행 인자가 달라져도 최초 저장 정책을 사용한다.
- 동일 단계의 연속 외부 실행 실패가 저장된 제한에 도달하면 심볼을 `RETRY_EXHAUSTED`로 전환하고 자동 처리 대상에서 제외한다. 한 단계가 성공해 다음 단계로 넘어가면 연속 실패 횟수는 0으로 초기화한다.
- 동시 실행 방지를 위한 실행 token과 pipeline lease도 심볼 작업별로 소유한다. 기본 lease는 10분이며 `--daily-pipeline-lease-minutes`로 조정한다.
- 정상 lease가 살아 있는 동일 심볼 작업은 다른 실행이 선점하지 못한다. 한 심볼의 실패나 활성 lease는 다음 심볼 처리를 막지 않는다.

기본 fixed-window 정책은 기존 `chart-window-v1`, 지원 interval, window size `12,24,48,72,96,120,144`다. 소스 수집 interval과 feature interval 옵션이 충돌하지 않도록 feature 쪽은 별도 옵션을 사용한다.

```text
--feature-intervals=5m,15m,30m,1h,4h,1d,3d,1w
--feature-window-sizes=12,24,48,72,96,120,144
--feature-version=chart-window-v1
```

일일 pipeline의 feature 단계는 바깥의 `daily-symbol-worker-count`가 이미 심볼 병렬성을 제한하므로 각 심볼 안에서는 동기 실행한다. `feature-worker-count`는 일일 pipeline 옵션으로 사용하지 않는다. 별도 대량 feature Job은 기존 `--worker-count`를 사용한다.

manifest에 명시적으로 포함된 심볼은 파이프라인 실행 중 현재 상태가 비거래로 바뀌었더라도 해당 과거 날짜의 fixed-window를 생성한다. 과거 캔들과 feature는 상장 폐지 시 삭제하지 않는다.

### 저장 비용과 성능 측정

원본 파일의 저장 건수 검증에는 UTC 기간 조건을 함께 적용하여 불필요한 과거 캔들 파티션 조회를 줄인다.
Feature는 대상 범위·연속성·stride에 맞는 구간 키를 먼저 만들고 기존 키와 비교한다. 키가 같은 묶음은 벡터를 계산하지 않으며, 교체가 필요한 묶음만 벡터와 통계를 계산한다. 거래량 합계·평균·최댓값은 구간당 한 번 계산해 재사용한다.

`BINANCE_JDBC_REWRITE_BATCHED_INSERTS=true`는 배치 서버의 pgJDBC 다중 행 INSERT 재작성을 활성화한다. 기본값은 `true`다. 이 옵션과 무관하게 단일 행 upsert의 `SUCCESS_NO_INFO` 응답은 성공한 1건으로 집계한다. 원본 저장 건수 검증은 유지한다. 일일 Feature 삭제·재저장은 기본적으로 최대 128개 종목 요청을 모아 한 트랜잭션으로 처리하고, 같은 테이블·봉 주기별 INSERT를 최대 100행씩 묶는다. commit 후에 종목 완료 상태를 기록한다. `BINANCE_FEATURE_GROUPED_INSERTS=false`이면 기존 종목별 동기 저장으로 복귀한다. `BINANCE_FEATURE_WRITE_CONCURRENCY`(기본 8, 허용 1~64)는 전체 종목 워커 수와 별개로 벡터 저장 동시성만 제한하며, 슬롯을 기다리는 동안 DB 연결은 점유하지 않는다.

개발 DB에서의 측정 방법과 한계는 [일일 배치 성능 측정](daily-pipeline-performance_ko.md)을 참고한다.

### 어드민 조회를 위한 상태 계층

배치 상태는 어드민 API에서 그대로 조회할 수 있도록 네 계층으로 저장한다.

- `daily_market_data_batch_execution`과 target snapshot: 실제 Spring Batch Job 전체 시간, 계획 UTC 대상일,
  현재 처리 위치, 요청일/복구일 구분, 대상일별 실제 처리 시간
- `daily_market_data_run`: 날짜와 scope별 상위 상태, 전체 파일 수와 처리 결과 합계, 생성 시 확정한 pipeline 실패 제한
- `daily_market_data_symbol_run`: 날짜·시장·심볼별 준비 확인 횟수, 다음 확인 시각, pipeline 단계, lease, 실패 단계와 결과 합계
- `daily_market_data_expected_file`: 심볼 작업 아래의 `5m,1h,1d` ZIP/CHECKSUM 상태와 연결된 `market_data_file`

파이프라인 결과에도 전체·완료·`STALE`·실패·`RETRY_EXHAUSTED`·대기 심볼 수를 구분해 반환한다. coordinator 실행 context는 날짜 run의 완료·대기·`STALE`·실패·`RETRY_EXHAUSTED` 수를 별도로 기록한다. 따라서 어드민은 로그를 해석하지 않고도 날짜 목록에서 심볼 상태와 누락 파일까지 단계적으로 조회할 수 있다.

관리자 조회 API와 화면 계약은 `DOCS/ko/batch/daily-binance-batch-admin_ko.md`에 정의한다. 1차 API는 날짜 run, 심볼 run, expected file과 심볼 생명주기를 읽기 전용으로 조회한다. 화면은 자동 polling 없이 사용자 요청 시에만 갱신한다.

### 적재 완료 검증

CHECKSUM 검증을 통과한 ZIP에 대해 다음을 추가 확인한다.

- CSV에 캔들 행이 하나 이상 존재
- 모든 open time이 요청한 UTC 일 또는 월 범위 안에 존재
- close time이 open time보다 뒤이고 해당 interval 범위를 넘지 않음
- 같은 open time의 행이 여러 개면 모든 적재 필드가 완전히 같은 행만 하나로 축약한다. 값이 하나라도 다른 충돌 행은 실패한다.
- 축약 후 시각이 역순이거나 interval 간격에 맞지 않으면 실패한다. interval에 맞는 순방향 공백은 누락 수와 함께 경고로 기록하고 존재하는 행을 적재한다.
- upsert 후 `source_file_id`와 검증에 사용한 UTC 기간 조건으로 다시 센 DB 행 수가 축약 후 행 수와 일치

동일 행을 축약한 파일은 성공 상태를 유지하되 `market_data_file`에 원본 행 수, 적재 행 수,
`deduplicated_row_count`, `ingestion_warning_message`를 기록한다. 어드민 파일 상세에서도 이 경고를 조회할 수 있다.

신규 상장 첫날과 거래 종료일의 파일은 앞이나 뒤가 부분 구간일 수 있으므로 하루 고정 행 수를 요구하지 않는다. 파일 내부의 정렬된 interval 공백은 경고로 기록한다. 충돌 중복·역순·interval 간격에 맞지 않는 시각은 실패로 처리한다.

## 소스 준비 재시도 정책

현재 배치 애플리케이션의 소스 확인 정책은 다음과 같다.

- 배치 내부 재확인 간격: 240분. `next_source_check_at` 이전 run은 coordinator가 선택하지 않음
- 권장 외부 반복 호출 간격: 4시간. 실제 스케줄러 설정은 배포 환경에서 확인
- 운영 최초 확인 시각: 전일 UTC 데이터 기준 다음 날 `20:00 KST`를 권장
- 공개 시작 후 지연 경고 임계치: 3회
- 3회째에도 일부 파일이 누락되면 `SOURCE_NOT_READY`로 표시하지만 자동 재시도는 계속함
- 공개 시작 후 장기 지연 임계치: 6회
- 6회째에도 일부 파일이 누락된 심볼 작업만 `STALE`로 전환하고 자동 재시도에서 제외
- 누락 파일 목록과 마지막 확인 시각을 실행 상태에 보관
- 자동 재시도에서 제외된 과거 데이터의 수동 실행 범위와 요청 상태는 [어드민 계약](daily-binance-batch-admin_ko.md)을 따른다.

한 번의 Spring Batch 프로세스가 수 시간 동안 sleep하는 구조는 사용하지 않는다. 배치 실행 한 번은 확인 가능 시각일 때 한 차례 준비 상태를 확인하고 종료하며, 반복 호출은 외부 스케줄러가 담당한다. `target-day`를 지정해도 자동 coordinator는 같은 scope의 과거 미완료 날짜를 함께 선택할 수 있다. 정확히 하루만 처리하는 수동 경로는 [수동 일일 실행](daily-binance-batch-admin_ko.md#수동-일일-실행)을 따른다.

업로드 시작 전 확인은 지연 횟수에 포함하지 않는다. 기대 manifest 중 ZIP 또는 CHECKSUM 객체 하나라도 발견된 시각을 `source_publication_started_at`으로 저장하고 그 확인부터 횟수를 계산한다. 4시간 간격에서 3회째는 최초 발견 후 8시간, 6회째는 최초 발견 후 20시간이다. 외부 스케줄러가 더 자주 실행돼도 `next_source_check_at` 전에는 해당 run을 계획하지 않는다.

현재 준비 확인 Job:

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=run-daily-pipeline --target-day=2026-08-13 --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --intervals=TARGET --source-delay-warning-attempts=3 --source-stale-attempts=6 --source-check-retry-minutes=240 --coordinator-max-runs=3"
```

동작 기준:

- coordinator가 어제 UTC run과 같은 scope의 과거 미완료 run을 조회한다.
- 처리 대상은 오래된 과거 run부터 배치하고, 어제 run이 없거나 확인 가능 상태면 함께 포함한다.
- 처리 대상이 있을 때만 심볼 카탈로그를 한 번 동기화한다.
- 최초 실행에서 `daily_market_data_run`과 `daily_market_data_expected_file` manifest를 생성한다.
- 같은 날짜와 범위의 재실행은 최초 manifest를 재사용한다.
- 이미 `READY`인 파일은 다시 확인하지 않는다.
- ZIP과 CHECKSUM이 모두 확인된 파일만 `READY`다.
- ZIP과 CHECKSUM이 하나도 발견되지 않은 업로드 시작 전 확인은 시도 횟수를 증가시키지 않는다.
- 기대 파일 객체 하나라도 발견된 확인부터 시도 횟수를 증가시킨다.
- `next_source_check_at` 이전 재호출은 현재 상태만 반환하고 Binance public data를 다시 조회하지 않는다.
- 개별 파일의 HTTP timeout·5xx 같은 확인 실패는 `CHECK_ERROR`로 저장하고, 같은 확인에서 성공한 다른 파일 결과는 정상 반영한다.
- `CHECK_ERROR`는 실제 객체 부재를 확인한 `MISSING_ZIP`/`MISSING_CHECKSUM`과 구분하며 소스 공개 지연 횟수를 소비하지 않는다.
- 개별 파일 HTTP 확인은 즉시 재시도하지 않는다. 오류 파일만 `next_source_check_at` 이후 다음 외부 배치 실행에서 다시 확인한다.
- `exchangeInfo` 동기화처럼 파일 단위로 격리할 수 없는 선행 조회 실패는 해당 날짜 실행을 실패시키고 다음 coordinator 실행에서 다시 시도한다.
- 각 심볼의 기대 파일이 모두 `READY`가 되는 즉시 그 심볼 작업을 `READY`로 전환한다.
- 다른 심볼이 `SOURCE_NOT_READY`여도 준비된 심볼의 적재·집계·feature 생성을 진행한다.
- 지연 경고 임계치 이후 해당 심볼의 `SOURCE_NOT_READY`에서만 4시간 간격 자동 확인을 계속한다.
- 공개 감지 후 6번째 확인에서도 일부 파일이 누락된 심볼만 `STALE`로 전환해 자동 처리 대상에서 제외한다.
- 날짜가 오래됐다는 이유만으로 `FAILED`, `READY` 또는 pipeline 실행 단계를 `STALE`로 일괄 변경하지 않는다.
- 한 날짜의 예외는 다른 계획 날짜를 막지 않으며 다음 coordinator 실행에서 다시 복구 대상으로 평가한다.

## 심볼 상장과 거래 지원 종료 정책

### 신규 상장

Binance `exchangeInfo`에 새 심볼이 나타나면 `market_symbol`에 자동 등록한다. 심볼별 ZIP 경로는 이 카탈로그를 기준으로 생성하므로, ZIP 내부를 훑어서 알 수 없는 티커를 발견하는 방식은 사용하지 않는다. Binance kline ZIP은 심볼별 파일이므로 파일을 요청하기 전에 심볼 목록을 알아야 한다.

신규 심볼은 상장 첫날의 일부 시간만 캔들이 존재할 수 있다. 따라서 모든 심볼에 고정적으로 `5m=288`, `1h=24`, `1d=1`을 요구하지 않는다. 상장 유효 시각 또는 최초 관측 시각과 Binance 메타데이터를 이용해 기대 범위를 계산해야 한다.

USD-M은 `onboardDate`를 `provider_listed_at`으로 저장하고 일일 manifest에서 실제 상장 시각으로 우선 사용한다. SPOT처럼 거래소가 상장 시각을 제공하지 않는 경우에는 `first_seen_at`을 사용하되, 해당 시장의 카탈로그 관측이 시작된 이후 날짜에만 상장 하한으로 신뢰한다. 따라서 오늘 처음 관측된 SPOT 심볼이나 대상일 뒤 상장한 USD-M 심볼이 어제 또는 과거 날짜의 기대 파일로 잘못 고정되지 않으며, 카탈로그 구축 이전 과거 날짜에서는 늦게 관측했다는 이유만으로 기존 SPOT 심볼을 제외하지 않는다. 이미 생성된 manifest는 재현성을 위해 변경하지 않으며 같은 scope의 재실행에서 그대로 재사용한다.

### 거래 지원 종료와 상장 폐지

과거 캔들과 `market_symbol` row는 삭제하지 않는다. 상태만 `HALT`, `BREAK`, `DELISTED` 등으로 갱신하고, 신규 daily 수집 대상에서 제외한다.

심볼 카탈로그 동기화는 `run-daily-pipeline`의 준비 단계에서만 수행한다. 별도 `sync-symbols` Job은 제공하지 않는다. 준비 단계는 전체 심볼 상태를 읽어 신규 심볼, Binance 원문 상태, 최초/마지막 관측 시각과 상태 변경 이력을 동기화한다.

상태 처리 기준:

- `exchangeInfo`의 전체 심볼과 상태를 읽는다.
- 현재 조회 결과와 기존 `market_symbol`을 비교한다.
- Binance 상태를 내부 `MarketSymbolStatus`로 매핑한다.
- `first_seen_at`, `last_seen_at`과 상태 변경 이력을 저장한다.
- 명시적인 `BREAK`, `SETTLING` 등은 즉시 내부 비거래 상태로 반영한다.
- 정상 응답을 받은 심볼 동기화에서 서로 다른 UTC 날짜에 3회 연속 사라진 심볼만 `DELISTED`로 전환한다. 같은 UTC 날짜의 재실행은 누락 횟수를 올리지 않으며, 중간에 다시 관측되면 누락 횟수와 마지막 누락 날짜를 초기화한다.
- 일시 중단과 영구 상장 폐지를 구분한다.

대상 UTC 일자와 필터에 맞는 실제 수집 심볼 스냅샷은 최초 manifest 생성 시 고정하며, 같은 scope의 재실행은 이를 재사용한다.

## 다운로드와 CHECKSUM 정책

공식 daily ZIP 옆의 `.CHECKSUM` 파일을 함께 받아 SHA-256을 검증한다. HTTPS와 ZIP CRC가 있어도 다음 문제를 조기에 차단할 수 있고 계산 비용이 작으므로 검증을 생략하지 않는다.

- 전송 중단 또는 불완전한 로컬 파일
- 공유 디스크나 로컬 저장 과정의 손상
- 잘못된 파일 경로 또는 파일명 충돌
- Binance가 동일 경로의 archive를 교체한 경우

CHECKSUM은 파일이 공식 archive와 바이트 단위로 같은지만 검증한다. 캔들 누락이나 잘못된 가격 같은 논리 오류까지 보장하지 않으므로 CSV 구조, 시간 범위, 중복 open time과 interval 연속성 검증을 별도로 수행한다.

다운로드 경로에는 시장과 기간 유형을 반드시 포함한다.

```text
{storage-root}/spot/daily/{symbol}/{interval}/{date}.zip
{storage-root}/futures-um/daily/{symbol}/{interval}/{date}.zip
{storage-root}/spot/monthly/{symbol}/{interval}/{month}.zip
{storage-root}/futures-um/monthly/{symbol}/{interval}/{month}.zip
```

다운로드 중에는 고유한 임시 파일을 사용하고, CHECKSUM 검증 후 최종 경로로 원자적 이동한다. 같은 최종 경로에 이미 파일이 있더라도 공식 CHECKSUM을 다시 읽어 로컬 SHA-256과 일치할 때만 재사용한다. 공식 checksum, `SHA-256`, 파일 크기와 row 수는 `market_data_file`에 기록한다. 검증된 캔들이 DB에 적재되고 해당 트랜잭션이 commit된 뒤 로컬 ZIP은 삭제한다. 삭제 실패는 적재 성공을 되돌리지 않으며 로그로 남긴다.

Binance가 제공하는 중국어 등 Unicode 심볼도 동일한 경로 구조로 저장한다. 심볼 경로에는 Unicode 문자·숫자와 `_`, `-`만 허용하고 경로 구분자, 점 경로와 제어문자는 거부해 로컬 저장 루트 밖으로 벗어나는 것을 막는다.

전체 실행의 운영 로그는 날짜 run과 심볼 실패 요약을 `INFO`/`WARN`에 남긴다. 정상 파일별 다운로드·적재와 파생 interval별 집계 상세는 `DEBUG`에서만 출력해 전체 심볼 실행의 로그량을 제한한다.

일일 통합 파이프라인은 파일별 누적 `attempt_count`를 자동 재시도 제한으로 사용하지 않는다. 한 번의 외부 스케줄러 호출에서 각 파일을 최대 2회 즉시 시도하고(`--daily-ingestion-attempts-per-run`, 허용 범위 1~10), 두 번 모두 실패하면 해당 심볼을 `FAILED`로 기록한 뒤 다른 심볼 처리를 계속한다. 다음 외부 스케줄러 호출에서는 해당 파일에 다시 최대 2회의 기회를 부여한다. 동일 pipeline 단계의 연속 실패가 run의 `pipeline_failure_limit`에 도달하면 `RETRY_EXHAUSTED`로 전환해 자동 대상에서 제외한다. 기본 제한 3에서는 ingestion 단계의 파일별 실제 시도가 최대 6회일 수 있다. `attempt_count`는 운영 이력과 어드민 표시를 위한 실제 누적 선점 횟수로 보관하고, 자동 종료 판단은 심볼 run의 단계별 연속 실패 횟수로 수행한다.

## smoke/E2E 검증

smoke test는 모든 경계조건을 증명하는 전체 테스트가 아니라, 작은 실제 범위로 핵심 경로가 처음부터 끝까지 동작하는지 빠르게 확인하는 시험이다.

2026-08-15에 로컬 PostgreSQL과 실제 Binance public data를 사용해 `SPOT + BTCUSDT + 2024-01-03 UTC 하루 + 5m,1h,1d` 범위를 검증했다.

- 첫 실행 한 번에 원격 ZIP과 CHECKSUM 3개를 모두 확인하고 다운로드
- `5m=288`, `1h=24`, `1d=1` row를 공식 SHA-256 검증 후 적재
- 파생봉 영향 row `173`
- fixed-window 생성 `24`, 반영 `54`, 기존 동일 결과 skip `345`
- 날짜 run과 심볼 run 모두 `COMPLETED`
- Spring Batch와 JVM 종료 코드 `0`
- 같은 날짜 재실행은 완료 선행 gate에서 차단되어 심볼 동기화, 원격 조회, 다운로드, 적재, 집계와 feature 생성을 수행하지 않고 Job 실행 자체는 약 `97ms`에 종료
- 다운로드 작업 경로는 `binance-data/spot/daily/BTCUSDT/{interval}/2024-01-03.zip`으로 시장·주기별 분리하고, 적재 commit 후 ZIP을 삭제

초기 smoke 실행에서는 신규 manifest를 `READY`로 커밋한 직후 같은 Step의 조회가 이전 심볼 상태를 읽어 실제 pipeline이 다음 실행으로 밀리는 문제가 발견됐다. processable 심볼 조회, 최종 결과 조회와 현재 상태 조회를 별도 `REQUIRES_NEW` read-only transaction으로 분리했고, 다른 날짜인 `2024-01-03`으로 최초 실행 한 번에 완료되는 것을 재검증했다.

아직 별도로 남은 E2E 항목은 의도적 다운로드/집계/feature 실패 주입 후 정확한 단계부터 재개되고 저장된 제한에서 `RETRY_EXHAUSTED`로 전환되는지, 실제 두 프로세스로 PostgreSQL advisory lock의 중복 기동 방어를 확인하는 것과 장기 `SOURCE_NOT_READY → STALE` 전환이다.

## stale IMPORTING 복구

worker는 처리할 `market_data_file`을 `FOR UPDATE SKIP LOCKED`로 선점한 뒤 상태를 `IMPORTING`으로 바꾼다. 이때 다음 값을 함께 기록한다.

- `claimed_at`: 마지막 선점 시각
- `lease_until`: 해당 worker가 소유한 것으로 간주하는 만료 시각
- `attempt_count`: 실제 선점 횟수
- `next_attempt_at`: 실패 후 다시 선점할 수 있는 시각
- `version`: 만료 뒤 새 worker가 선점한 row를 이전 worker가 뒤늦게 덮어쓰지 못하게 하는 optimistic lock version

`ingest-pending`의 기본 정책은 다음과 같다.

- 기본 선택 상태: `DISCOVERED`, 재시도 시각이 지난 `FAILED`
- lease가 만료된 `IMPORTING`: 상태 필터에 직접 넣지 않아도 자동 재선점
- 최대 시도 횟수: 3회 (`--max-ingestion-attempts`)
- lease: 10분 (`--ingestion-lease-minutes`)
- 실패 후 재시도 대기: 30분 (`--ingestion-retry-delay-minutes`)
- 기본 `claim-size`: 1개
- 최대 시도 횟수를 소진한 실패 또는 만료 lease: `FAILED`로 유지하고 자동 선점 제외

현재 worker는 파일 하나를 동기적으로 처리하므로 기본 `claim-size=1`로 기다리는 선점 row를 만들지 않는다. lease는 정상 파일 하나의 다운로드·검증·파싱·DB upsert 최장 시간보다 길어야 한다. 현재 일일 실측치에는 기본 10분이 충분한 여유를 제공한다. 운영 데이터에서 정상 처리 시간이 10분에 접근하면 먼저 원인을 측정하고, 필요하면 lease 상향 또는 lease 연장 heartbeat를 적용한다.

명시적인 `--statuses`에는 `DISCOVERED`, `DOWNLOADED`, `FAILED`만 허용한다. 활성 `IMPORTING`을 실수로 중복 처리하지 않도록 `IMPORTING` 직접 선택은 막고, 만료 여부를 확인한 자동 복구 경로만 사용한다.

## 일 단위 파생봉 증분 집계

`aggregate-candles` Job은 기존 월 범위와 함께 UTC 일 범위를 받는다. 일별 실행에서는 전일 데이터가 추가될 때 해당 월 전체를 다시 읽지 않고 대상 UTC 범위와 겹치는 파생 버킷만 다시 계산한다.

일 단위 증분 집계는 새로 적재된 대상 UTC 일자가 영향을 주는 bucket만 다시 계산하는 방식이다.

- `5m` 추가 후 영향을 받은 `15m`, `30m` bucket만 계산
- `1h` 추가 후 영향을 받은 `2h`, `4h`, `6h`, `8h`, `12h` bucket만 계산
- `1d` 추가 후 영향을 받은 `3d`, `1w`, `1M`, `1y` bucket만 계산

`3d`, `1w`, `1M`, `1y`처럼 bucket 시작이 대상 날짜 이전일 수 있으므로 단순히 `open_time`이 대상 날짜 안인 파생봉만 찾으면 안 된다. 대상 날짜의 source candle이 포함되는 bucket 전체를 읽고 완성 여부를 다시 계산해야 한다. 결과는 기존 primary key 기준 upsert로 멱등성을 유지한다.

분·시간·3일봉은 원천 조회 범위를 앞뒤로 `target duration - source duration`만큼 확장하고 완성된 그룹만 저장한다. 주·월·년봉은 UTC 달력상 해당 기간 전체를 읽고, 완료된 일봉이 하나라도 있으면 생성·갱신한다. 대상 범위와 겹치는 버킷만 upsert하므로 과거 일봉 보충도 해당 주·월·년봉에 반영된다. `is_complete`는 기간의 모든 일봉이 있어야 true이며, 검색 feature 생성은 true인 봉만 사용한다. 자세한 경계·보충 실행 정책은 [달력 캔들 집계](calendar-candle-backfill_ko.md)를 따른다.

일별 실행 예시:

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--job=aggregate-candles --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --source-interval=5m --target-intervals=15m,30m --target-day=2026-08-13"
.\gradlew.bat :weasel-batch:bootRun --args="--job=aggregate-candles --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --source-interval=1h --target-intervals=2h,4h,6h,8h,12h --target-day=2026-08-13"
.\gradlew.bat :weasel-batch:bootRun --args="--job=aggregate-candles --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --source-interval=1d --target-intervals=3d,1w,1M,1y --target-day=2026-08-13"
```

여러 UTC 날짜를 복구할 때는 `--start-day`, `--end-day`를 함께 사용한다. 기존 `--target-month`, `--start-month`, `--end-month` 실행도 유지한다.

## 월별 archive 재검증

daily ZIP으로 적재한 한 달을 monthly ZIP으로 다시 비교하는 작업은 일별 자동화의 필수 조건이 아니다. 초기 버전에서는 수행하지 않는다.

추후 데이터 품질 감사가 필요하면 별도 monthly reconciliation Job으로 구현한다.

- daily 적재 결과와 monthly ZIP을 row 단위로 비교
- 차이 건수와 필드를 보고
- 정책으로 정한 원본만 선택적으로 반영
- 변경 범위의 파생봉과 feature만 재생성

monthly ZIP을 발견했다고 기존 데이터를 검증 없이 무조건 덮어쓰지는 않는다. Binance archive의 사후 교체를 추적하려면 monthly 파일뿐 아니라 원격 CHECKSUM 또는 ETag 변경 감지도 별도로 필요하다.

## Flyway migration 구성

일별 자동화 DB 구조는 최종 책임 기준으로 세 migration에 정리한다.

- `V17__create_market_symbol_observation_catalog.sql`: 심볼 provider 상태·관측·누락 날짜·상태 이력
- `V18__add_market_data_file_ingestion_lease.sql`: 수집 파일 claim·lease·독립 시도 횟수·재시도 시각
- `V19__create_daily_market_data_pipeline.sql`: 날짜 coordinator, 심볼 run, expected-file manifest와 pipeline 진행 상태

신규 DB는 현재 V1~V27을 순서대로 적용한다. 통합 전 V20~V26까지 적용했던 로컬 DB는
`flyway_schema_history`와 schema-only 백업 후 V17~V19를 `repair`하고 구형 V20~V26
이력 7행을 제거했다. 캔들 및 애플리케이션 테이블 데이터와 물리 스키마는 다시 쓰지 않았다.
새 `V20__drop_redundant_kline_candle_lookup_index.sql`은 캔들 기본키와 같은 컬럼의 중복
lookup 인덱스만 제거하며 캔들 row와 기본키는 변경하지 않는다.

`V21__add_daily_pipeline_retry_exhaustion.sql`은 `RETRY_EXHAUSTED`, 단계별 연속 pipeline
실패 횟수와 종료 시각을 추가한다. 진행 중인 소스 확인 run의 임계치는 `3회 경고/6회 STALE`로
변경하고 완료·기존 `STALE` 이력은 그대로 둔다.

`V22__harden_daily_batch_admin_and_retry_policy.sql`은 날짜 run에 `pipeline_failure_limit`을 추가하고 심볼 실패 횟수의 고정 상한 3을 제거한다. 또한 어드민 생명주기 조회 인덱스의 기반을 추가한다.

`V23__harden_daily_market_data_observability.sql`은 개별 파일 HTTP 확인 실패를 실제 미공개 상태와 분리하고,
공식 CSV의 동일 행 축약 경고와 날짜·심볼 run의 원본 캔들 처리량 컬럼을 함께 추가한다. 파일 수 불변식은
`ready + missing + checkError = expected`이며, 원본·적재·축약 행 수는
`rowCount = importedRowCount + deduplicatedRowCount`를 만족한다.

`V24__backfill_daily_source_candle_counts.sql`은 기존 run도 즉시 조회할 수 있도록 연결된 적재 완료 파일의
`imported_row_count`를 심볼별로 합산하고 날짜 run 합계를 갱신한다. 스키마 변경과 기존 데이터 갱신을
별도 migration으로 분리해 backfill 트랜잭션을 독립시킨다.

`V25__create_daily_batch_execution_audit.sql`은 장기 누적 상태인 날짜 run과 실제 Spring Batch 실행을
분리한 최종 감사 모델을 직접 생성한다. Job과 UTC 대상일별 상태·시간, `REQUESTED`/`BACKLOG`, 현재 진행,
표시 TTL, 최초 target 계획 완료를 저장하고 run id와 대상일의 일치를 보장한다. 실행 책임이 심볼 run으로
이동한 뒤 사용되지 않는 날짜 run의 pipeline token·lease·단계 시각도 제거한다.

`V26__create_daily_symbol_lifecycle_observability.sql`은 현재 거래 가능/비거래/미지원 후보/미지원 확정 조회와 최근
`DELISTED` 관측 인덱스를 추가하고, 카탈로그 동기화의 `NEW`와 `UNSUPPORTED_COMPLETED` 이벤트를 저장한다.
이벤트는 `daily_run_id`와 UTC `target_day`를 복합 FK로 연결하며 날짜별·전체 최신순 조회 인덱스를 제공한다.

## coordinator DB 실행 lock

`run-daily-pipeline` Job은 실행 전에 PostgreSQL session advisory lock을 획득하고 Job 전체가 끝날 때까지 전용 DB connection으로 유지한다. 캔들·feature·사용자 테이블 row를 잠그지 않고 daily coordinator 실행권만 직렬화한다. 두 번째 프로세스가 lock을 얻지 못하면 `ALREADY_RUNNING`을 로그에 남기고 외부 API, 심볼 동기화와 pipeline 작업 없이 종료 코드 `0`으로 끝난다. 프로세스가 비정상 종료돼도 DB session이 닫히면 advisory lock은 자동 해제된다. 명시적 unlock이 실패하면 잠긴 세션이 connection pool로 돌아가지 않도록 해당 connection을 폐기한다.

심볼 카탈로그 동기화는 coordinator lock과 별도의 session advisory lock을 사용한다. 현재 이 기능을
호출하는 곳은 `run-daily-pipeline` 준비 단계뿐이다. lock 소유 구간은 Binance `exchangeInfo` 조회부터
catalog·run·생명주기 이벤트 저장 완료까지다. 외부 조회 중 DB 트랜잭션은 열지 않으며, lock을 얻지 못한
실행은 `ALREADY_RUNNING`으로 실패한다.

## 중앙 Docker 배포 후 작업

어드민 수동 일일 실행 요청은 DB에 먼저 저장한다. 운영 API 컨테이너는 호스트 systemd나 sudo를 직접 호출하지
않고 bind mount된 Unix socket에 숫자 request id만 전달한다. 호스트의 systemd socket activation 실행기는
요청 이벤트가 들어온 경우에만 `weasel-batch` one-shot 컨테이너를 시작하며 timer나 주기적인 DB queue 조회를
사용하지 않는다. 해당 프로세스는 선택한 하루만 처리한 뒤 종료하며 자동 coordinator처럼 backlog를 찾지 않는다.
coordinator advisory lock이 사용 중이면 요청을 `WAITING_FOR_LOCK`으로 기록하고 종료 코드 `75`로 끝낸다.
중앙 실행기는 이 경우만 재시도하고 실제 Job 실패 종료 코드 `1`은 자동 재시도하지 않는다.

`V27__create_manual_daily_batch_execution.sql`은 수동 요청 스냅샷과 상태를 저장하고 execution에
`AUTOMATIC`/`MANUAL`, 수동 요청 FK를 추가한다. 요청 모델은 후속 월 단위 확장을 위한 period type과
target month 자리를 포함하지만 현재 API·Job은 `DAILY`만 허용한다.

다음 운영 구성은 중앙 배포 저장소가 소유한다.

- 운영 PostgreSQL·네트워크·영속 볼륨 연결
- 자동 Batch 주기 실행과 systemd socket activation 기반 어드민 one-shot 실행기
- 모든 Batch 컨테이너에 `Asia/Seoul` 시간대 명시
- 동일 Batch Job의 두 번째 컨테이너를 기동하지 않는 단일 활성 인스턴스 정책 적용
- SIGTERM 등 종료 신호를 받았을 때 신규 심볼 claim을 중단하고 진행 상태와 lease를 안전하게 남기는지 검증
- PostgreSQL advisory lock이 실제 두 컨테이너에서도 한 coordinator만 허용하는지 배포 환경에서 E2E 검증
- 로그 보관과 rotation
- 디스크 용량 및 다운로드 임시 파일 정리 정책
- `SOURCE_NOT_READY`, `STALE`, `RETRY_EXHAUSTED`, 최종 ingestion 실패, feature 실패 알림 채널
- 서버 재부팅과 정전 후 missed run 복구 절차
- 어드민에서 심볼별 `STALE` 조회와 명시적 재개 기능
