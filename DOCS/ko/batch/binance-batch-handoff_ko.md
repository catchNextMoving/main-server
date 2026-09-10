# Binance 배치 인수인계

## 현재 상태

- 배치 코드는 실행 목적별 `daily`, `recovery`, `audit`, `importing`과 공통 처리 기능으로 구성한다.
- 자동 일일 실행은 원본 준비 확인부터 종목별 적재·파생봉·fixed-window 특징 생성까지 연결한다.
- 저장된 요청을 통한 수동 일일 실행과 월별 과거 누락분 복구를 지원한다.
- 과거 대량 적재는 파티션 준비 → 원본 탐색 → pending worker → 집계 → 특징 생성 순서로 운영한다.
- 원본 파일 누락, 조회 오류, 적재 실패와 경고 완료를 구분한다. Job 종료 코드만으로 전체 데이터의 완료를 판단하지 않는다.

## 문서의 기준 위치

| 확인할 내용 | 기준 문서 |
| --- | --- |
| 큰 그림·패키지 책임·클래스별 소스 | [코드 블루프린트](code/00-blueprint_ko.md) |
| 지원 Job·명령·저장 정책 | [배치 구현·운영](binance-market-data-ingestion_ko.md) |
| 일일 자동화·재시도·상태 | [일일 자동화](daily-binance-candle-automation_ko.md) |
| 월별 적재 순서와 복구 구분 | [월별 운영 순서](monthly-binance-candle-and-feature-runbook_ko.md) |
| 수동 일일 실행과 상세 조회 | [일일 어드민](daily-binance-batch-admin_ko.md) |
| 수동 월별 복구 요청 | [월별 프론트 계약](monthly-recovery-frontend-integration_ko.md) |
| 모든 Job의 실행 이력 | [공통 어드민](common-binance-batch-admin_ko.md) |
| UTC 주·월·년봉 집계 | [달력봉 정책](calendar-candle-backfill_ko.md) |
| DB migration 규칙 | [DB migration](../architecture/database-migration_ko.md) |

이 인수인계 문서에 명령·테이블·클래스 목록을 복제하지 않는다. 실제 적용된 DB migration 버전과 운영 스케줄러 상태는 대상 환경에서 확인한다. 새 migration 번호는 저장소의 현재 파일 목록을 기준으로 정하며 적용된 migration은 수정하지 않는다.

## 남은 검증과 확장

1. 다운로드·집계·특징 생성 실패를 의도적으로 주입한 뒤 저장된 단계에서 재개되는지 확인한다.
2. 실제 두 프로세스에서 advisory lock 및 파일 선점이 중복 실행을 차단하는지 확인한다.
3. 장기 원본 지연·재시도 소진과 수동 요청의 경고 완료를 프론트·호스트 실행기를 포함해 검증한다.
4. 예약 실행 시각·로그·알림 설정의 실제 적용 여부를 배포 환경에서 확인한다.
5. `COIN_M_FUTURES symbols=ALL`과 multi-scale 특징 생성은 별도 구현 범위다.

개발 DB에서의 실행 성공을 운영 배포나 스케줄러 검증으로 간주하지 않는다. 데이터 이전과 용량 정책은 이 코드 구조 문서의 범위 밖이며, 별도 작업 전에 대상 DB와 최신 운영 결정을 확인한다.
