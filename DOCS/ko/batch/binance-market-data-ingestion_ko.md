# Binance 마켓 데이터 수집

## 목적
Binance public ZIP 파일에서 과거 차트 데이터를 수집하고 정규화해서 차트 유사도 검색에 사용할 수 있게 저장한다.

## 실행 모듈
수집 파이프라인은 `weasel-batch`가 담당한다.

## 공통 데이터 소유권
시장 심볼, 수집 파일 이력, 캔들 entity는 API와 batch가 함께 조회할 수 있으므로 `weasel-core`에 둔다.

## 초기 흐름
1. 대상 market type, symbol, interval, 기간을 결정한다.
2. Binance public data ZIP URL을 만든다.
3. source file row를 discovered 상태로 기록하거나 갱신한다.
4. ZIP 파일을 파일 스토리지에 다운로드한다.
5. checksum이 있으면 검증한다.
6. CSV를 압축 해제한다.
7. row를 staging 표현으로 파싱한다.
8. 정규화된 candle table에 insert 또는 upsert한다.
9. source file row를 imported 또는 failed로 마킹한다.

## 현재 MVP 실행
현재 batch 구현은 실행당 Binance kline ZIP 파일 하나를 처리한다.

예시:

```text
./gradlew :weasel-batch:bootRun --args="--binance.ingestion.enabled=true --binance.ingestion.market-type=SPOT --binance.ingestion.symbol=BTCUSDT --binance.ingestion.interval=1h --binance.ingestion.period-type=DAILY --binance.ingestion.period-start=2024-01-01"
```

검증한 MVP 실행 결과:

```text
SPOT / BTCUSDT / 1h / DAILY / 2024-01-01
parsedRowCount=24
affectedRowCount=24
```

## 배치 정책
- job과 step orchestration은 Spring Batch를 사용한다.
- 대량 candle insert는 JDBC batch writing을 우선한다.
- 과거 candle 적재에서 row 단위 JPA 저장은 피한다.
- `exchange`, `market_type`, `symbol`, `interval`, `open_time` unique key로 멱등성을 보장한다.
- 다운로드한 ZIP은 DB에 저장하지 않는다. DB에는 source URL, storage path, checksum, status, row count만 저장한다.

## 실패 처리
- 실패한 파일은 candle row 중복 없이 재시도 가능해야 한다.
- source file 단위로 import status와 error message를 기록한다.
- 부분 적재된 파일을 감지하고 복구할 수 있어야 한다.
