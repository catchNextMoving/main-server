관리자 일일 배치의 `GENERATING_FEATURES` 표시를 `벡터 생성·저장`으로 바꿔줘(영문도 반영).
종목 상세 API `GET /api/v1/admin/batch/binance/symbol-runs/{symbolRunId}`의 `timeline`에 nullable 밀리초 필드 `featurePreparationDurationMs`, `featureQueueDurationMs`, `featureWriteDurationMs`가 추가됐어.
각각 `준비(조회·계산)`, `저장 대기`, `저장·커밋`으로 표시하고 null/누락은 `측정값 없음`, 0은 실제 측정값으로 처리해줘.
저장 시간은 종목들이 공유하는 묶음 트랜잭션 전체 시간이므로 종목별 시간을 더해 전체 배치 시간으로 표시하면 안 돼. 기존 전체 시간·상태 코드·처리 건수와 조회 방식은 유지해줘.
관련 타입, 한영 문구, 측정값/0/null/필드 누락 케이스 테스트까지 반영해줘. 상세 계약은 백엔드 `DOCS/ko/batch/feature-stage-monitoring_ko.md`를 참고해.
