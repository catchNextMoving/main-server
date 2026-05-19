# 마켓 데이터 스키마

## 목적
Binance 과거 마켓 데이터 수집과 차트 유사도 검색에 필요한 핵심 테이블을 정의한다.

## 테이블
- `market_symbol`
  - 거래소, market type, symbol metadata.
  - `exchange`, `market_type`, `symbol` 조합으로 unique하다.
- `kline_interval`
  - 저장 허용 kline interval.
  - 초기 활성 interval: `5m`, `15m`, `30m`, `1h`, `2h`, `4h`, `6h`, `8h`, `12h`, `1d`, `3d`, `1w`.
- `market_data_file`
  - 원본 ZIP 파일의 발견, 다운로드, 적재 상태.
  - exchange/market/symbol 문자열을 반복 저장하지 않고 `market_symbol.id`를 참조한다.
- `kline_candle`
  - 정규화된 OHLCV candle 데이터.
  - `market_symbol.id`를 참조한다.
  - `open_time` 기준 월별 파티션 테이블이다.
  - 정규화 timestamp와 Binance 원본 timestamp를 함께 저장한다.

## Candle 식별자
candle 식별자는 아래 조합이다.

```text
market_symbol_id + interval_code + open_time
```

`kline_candle`에는 별도 bigint surrogate id를 두지 않는다. candle의 자연 식별자만으로 upsert와 조회가 가능하다.

## 파티션 정책
- `kline_candle`은 `open_time` 기준 range partition table이다.
- 파티션 단위는 월별이다.
- 각 월별 파티션에는 해당 월의 모든 market type, symbol, interval 데이터가 함께 저장된다.
- batch job은 candle insert 전에 필요한 월별 파티션을 생성한다.

## 저장 정책
- 정규화된 candle 데이터는 우선 PostgreSQL에 저장한다.
- ZIP blob은 PostgreSQL에 저장하지 않는다.
- ZIP metadata는 `market_data_file`에 저장한다.
- 유사도 검색이 대규모에서 느려지면 이후 feature/vector/search 저장소를 별도로 추가한다.

## 컬럼 메모
- Java에서는 `interval`을 사용하지만 DB 컬럼은 PostgreSQL `interval` 타입 키워드와 충돌하지 않도록 `interval_code`를 사용한다.
- `source_time_unit`은 원본 timestamp가 milliseconds인지 microseconds인지 기록한다.
