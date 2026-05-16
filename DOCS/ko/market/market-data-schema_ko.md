# 마켓 데이터 스키마

## 목적
과거 마켓 데이터 수집과 차트 유사도 검색에 필요한 핵심 테이블을 정의한다.

## 테이블
- `market_symbol`
  - 거래소 심볼 metadata.
  - exchange, market type, symbol 조합으로 unique하다.
- `market_data_file`
  - 원본 ZIP 파일의 발견, 다운로드, 적재 상태.
  - source URL, checksum, 로컬 또는 object storage path, status, row count, imported row count, error message를 추적한다.
- `kline_candle`
  - 정규화된 OHLCV candle 데이터.
  - exchange, market type, symbol, interval, open time 조합으로 unique하다.
  - 정규화 timestamp와 Binance 원본 timestamp를 함께 저장한다.

## 저장 정책
- 정규화된 candle 데이터는 우선 PostgreSQL에 저장한다.
- ZIP blob은 PostgreSQL에 저장하지 않는다.
- candle 데이터량이 커지면 시간 기준 partitioning을 검토한다.

## 소유권
API와 batch가 같은 마켓 데이터 모델에 접근해야 하므로 이 테이블들은 `weasel-core` entity로 표현한다.

## 컬럼 메모
- Java에서는 `interval`을 사용하지만 DB 컬럼은 PostgreSQL `interval` 타입 키워드와 충돌하지 않도록 `interval_code`를 사용한다.
- `source_time_unit`은 원본 timestamp가 milliseconds인지 microseconds인지 기록한다.
