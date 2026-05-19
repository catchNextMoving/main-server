# 마켓 데이터 수집 작업 방향

## 목적
Binance 과거 차트 데이터를 대규모로 수집하기 위한 현재 작업 방향을 정리한다.

이 문서는 구현 상세보다 우선순위와 운영 방식을 정리한다. 세부 스키마와 candle 정책은 `DOCS/ko/market` 문서를 따른다.

## 현재 결정 사항
- WebSocket 기반 실시간 수집은 후순위로 둔다.
- 우선 ZIP 기반 과거 데이터 backfill을 구현한다.
- 과거 대량 데이터는 `monthly` ZIP을 우선 사용한다.
- `daily` ZIP은 최근 구간, 누락 구간, 월 마감 전 데이터 보정용으로 나중에 별도 job으로 구현한다.
- 전체 과거 데이터를 `daily` ZIP만으로 받는 방식은 파일 수가 너무 많으므로 피한다.
- 사용자가 매번 기간을 지정하지 않아도 되게 만든다.
- 내부적으로는 Binance ZIP 파일 단위에 맞춰 월별 또는 일별 수집 계획을 생성한다.

## 저장 대상 interval
초기 저장 대상 interval은 아래로 고정한다.

```text
5m, 15m, 30m
1h, 2h, 4h, 6h, 8h, 12h
1d, 3d
1w
```

최소 분봉은 `5m`이다. `1m`은 현재 저장 대상이 아니다.

추후 interval 추가 가능성이 있으므로 interval은 `kline_interval` 기준 테이블로 관리한다.

## 데이터 저장 정책
- `kline_candle`은 `open_time` 기준 월별 파티션 테이블이다.
- 각 월별 파티션에는 모든 market type, symbol, interval 데이터가 함께 저장된다.
- candle 식별자는 아래 조합이다.

```text
market_symbol_id + interval_code + open_time
```

- `kline_candle`에는 별도 bigint surrogate id를 두지 않는다.
- `market_data_file`은 `market_symbol_id`를 참조하고, ZIP 파일 단위 수집 상태를 기록한다.

## 구현 단계
### 1단계: 단건 ZIP 수집 유지
현재 구현된 단건 수집은 유지한다.

역할:
- 특정 `market_type + symbol + interval + period_type + period_start` ZIP 하나를 다운로드한다.
- CSV를 파싱한다.
- 필요한 월별 파티션을 생성한다.
- `kline_candle`에 upsert한다.
- `market_data_file` 상태를 기록한다.

### 2단계: Monthly Discovery Job
다음 우선순위는 monthly 수집 계획 생성이다.

목표:
- 사용자는 `market_type + symbol + interval`만 입력한다.
- batch는 해당 조합에 대해 수집 가능한 과거 monthly ZIP 목록을 계산한다.
- 계산된 파일 목록을 `market_data_file`에 `DISCOVERED` 상태로 생성한다.

예상 실행 형태:

```text
--job=discover-monthly
--market-type=SPOT
--symbol=BTCUSDT
--interval=1h
```

기간을 명시하지 않으면 시스템이 가능한 범위를 계산한다.

### 3단계: Pending Ingestion Job
`market_data_file`에 쌓인 수집 계획을 실제로 처리한다.

목표:
- `DISCOVERED` 또는 재시도 가능한 `FAILED` row를 일정 개수만큼 가져온다.
- 각 파일을 다운로드, 파싱, upsert한다.
- 성공 시 `IMPORTED`, 실패 시 `FAILED`로 기록한다.

예상 실행 형태:

```text
--job=ingest-pending
--limit=100
```

### 4단계: 전체 대상 확장
monthly discovery와 pending ingestion이 안정화된 뒤 전체 대상으로 확장한다.

대상:
- 모든 현물 심볼
- 모든 USD-M futures 심볼
- 모든 COIN-M futures 심볼
- 저장 대상 interval 전체

이 단계에서는 동시성, limit, 실패 재시도 정책을 보수적으로 설정한다.

### 5단계: Recent Daily 보정
monthly backfill이 안정화된 뒤 daily 보정 job을 별도로 추가한다.

역할:
- 현재 월 데이터
- 최근 N일 데이터
- 누락되었거나 실패한 파일
- Binance monthly 파일 반영 전 임시 보정

예상 실행 형태:

```text
--job=discover-recent-daily
--market-type=SPOT
--days=7
```

## WebSocket 수집 위치
WebSocket 기반 실시간 수집은 현재 단계에서는 구현하지 않는다.

추후 방향:
- 최소 봉 정책에 맞춰 `5m` closed candle을 실시간 수집한다.
- 상위 interval은 내부 집계로 만들 수 있는지 검토한다.
- 정합성 보장을 위해 ZIP 기반 보정 job은 계속 유지한다.

## 운영 방식
초기 운영은 어드민 페이지보다 CLI 기반 반자동화를 우선한다.

필요한 기능:
- 수집 계획 생성
- pending 파일 제한 개수 처리
- 실패 파일 재시도
- 특정 symbol/interval 단건 재실행
- 진행률과 실패 원인 조회

어드민 페이지는 실패 관리와 운영 빈도가 커진 뒤 추가한다.

## 다음 작업
가장 가까운 다음 작업은 아래 순서다.

1. `discover-monthly` job 추가
2. `ingest-pending` job 추가
3. `market_data_file` 상태 기반 재시도 흐름 정리
4. 전체 심볼 discovery 방식 결정
5. recent daily 보정 job 추가
