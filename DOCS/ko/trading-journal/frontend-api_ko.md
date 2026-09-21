# Binance USD-M 거래일지 프론트엔드 API 계약

## 범위와 보안

모든 경로는 `/api/v1/trading-journal` 아래에 있고 로그인 세션과 SPA CSRF 계약을 사용한다. MVP 시장은 Binance USDⓈ-M Futures다. API key와 secret은 응답·로그에 포함하지 않고 AES-256-GCM 암호문으로만 저장한다. `TRADING_JOURNAL_ENCRYPTION_KEY`는 base64 32-byte 값이어야 하며 누락·복호화 실패 시 연결/동기화를 안전하게 거부한다.

사용자는 Binance에서 **거래 및 출금 권한을 끈 조회 전용 key**를 발급해야 한다. 서버는 계정 조회로 key를 검증하지만 Binance 응답만으로 모든 권한 설정을 증명할 수 없으므로 사용자가 Binance 콘솔에서 권한을 확인해야 한다.

현재 연결 모델은 사용자당 `BINANCE + USD_M_FUTURES` 연결을 최대 1개 허용한다. 같은 사용자가 다시 연결하면 기존 연결의 자격 증명을 교체한다. 연결, 동기화 상태, 에피소드 목록·상세·메모, 원장은 모두 로그인한 `userAccountId`의 연결 ID로 범위를 제한하며 다른 사용자의 ID를 전달해도 조회하거나 수정할 수 없다.

## 연결과 동기화

- `POST /connection`: `{"apiKey":"...","apiSecret":"..."}`로 연결한다.
- `GET /connection`: `exchange`, `marketType`, API key 원문을 포함하지 않는 SHA-256 fingerprint, `status`, `lastSyncedAt`, `connectedAt`, 실행 중인 `activeSyncId`를 반환한다.
- `DELETE /connection`: `204`. 암호문을 즉시 파기하되 이미 가져온 fills, 원장, 에피소드, 메모는 보존한다.
- `POST /sync`: `202`와 sync 상태를 반환한다.
- `GET /sync/{syncId}`: `QUEUED | RUNNING | COMPLETED | FAILED`와 `completedWindows`, `totalWindows`, `windows`를 조회한다. 각 window는 `kind(TRADE|INCOME)`, 범위, 상태, 시도 횟수, 공개 오류 코드를 포함하므로 새로고침 뒤에도 6개 작업의 진행률을 복원할 수 있다.

```json
{
  "syncId": "a5ae3d91-8bba-421c-a524-dce37a6c152b",
  "type": "INITIAL",
  "status": "QUEUED",
  "from": "2023-09-20T02:00:00Z",
  "to": "2026-09-20T02:00:00Z",
  "importedFills": 0,
  "importedLedgerEvents": 0,
  "errorCode": null
}
```

최초 동기화는 요청 시점을 고정하고 최대 최근 3년을 1년 단위 세 구간으로 나눈다. 각 구간에 `/fapi/v1/trade/asyn`과 `/fapi/v1/income/asyn`을 별도로 요청하므로 총 6개 archive window를 추적한다. 요청 결과가 불명확하면 월간 quota 중복 소비를 막기 위해 자동 재요청하지 않고 `REQUEST_UNCERTAIN`으로 남긴다. 최근 동기화도 겹치는 안전 구간과 exchange unique key를 사용하므로 반복 실행해도 중복되지 않는다.

실패한 최초 동기화를 다시 실행하면 새 6개 window를 만들지 않고 가장 최근 `FAILED` 초기 job을 재개한다. `IMPORTED` window는 건너뛰고, `POLLING` window는 저장된 `downloadId`로 같은 archive를 다시 확인하며, 아직 요청하지 않은 `REQUESTED` window만 새 archive를 요청한다. `REQUESTING` 또는 `REQUEST_UNCERTAIN`은 Binance 월간 quota를 중복 소비할 수 있으므로 자동 재요청하지 않는다. Binance가 반환하는 다운로드 링크는 HTTPS Binance 도메인과 현재 확인된 전용 CloudFront 배포 호스트만 허용한다. CSV parser는 API식 camelCase header와 실제 download archive의 사람이 읽는 header/BOM/UTC 문자열 시각/asset이 붙은 금액 형식을 모두 처리한다.

## 목록과 메모

`GET /episodes?page=1&size=10&symbol=BTCUSDT&positionSide=BOTH&outcome=PROFIT`

- 새 프론트 계약은 1-based `page`와 `size`를 사용한다. `size` 기본값은 10이고 허용 범위는 1~100이다.
- 날짜를 보내지 않으면 로그인 사용자가 보유한 전체 에피소드를 조회한다.
- 특정 하루를 선택하면 프론트가 로컬 calendar day 시작을 `from`, 다음 날 시작을 exclusive `to`로 epoch milliseconds로 보낸다. 둘은 한 쌍이어야 하고 `from < to`, 최대 26시간이어야 한다.
- 날짜 필터는 에피소드의 최초 진입 시각인 `openedAt` 기준이다. 날짜를 바꾸면 `page=1`부터 다시 요청한다.
- 정렬은 `openedAt DESC, id DESC`다.
- `symbol`, `positionSide(BOTH|LONG|SHORT)`, `outcome(PROFIT|LOSS|BREAKEVEN)`은 선택 필터다.
- 응답의 모든 페이지 메타데이터는 non-null이다. `totalItems=0`이면 `totalPages=0`이고 `page=1` 빈 응답이 정상이다. `page > totalPages`도 안전한 빈 `items`를 반환한다.
- 서버는 같은 read-only repeatable-read transaction에서 동일한 사용자·날짜·필터로 count와 선택한 한 페이지의 `LIMIT/OFFSET`만 조회한다. 동기화 완료 후 다음 요청의 페이지 구성이 바뀔 수 있다.

```json
{
  "items": [{
    "id": 4102,
    "symbol": "BTCUSDT",
    "positionSide": "BOTH",
    "direction": "LONG",
    "status": "CLOSED",
    "openedAt": "2026-09-18T03:10:02.123Z",
    "closedAt": "2026-09-18T05:24:41.991Z",
    "entryQuantity": 0.03,
    "exitQuantity": 0.03,
    "averageEntryPrice": 60100.25,
    "averageExitPrice": 60500.75,
    "fillCount": 4,
    "realizedPnl": 12.34,
    "commission": 0.42,
    "fundingFee": -0.08,
    "netPnl": 11.84,
    "pnlAsset": "USDT",
    "commissionByAsset": {"USDT": "0.42"},
    "financialsComplete": true,
    "fundingAllocationStatus": "ALLOCATED",
    "outcome": "PROFIT",
    "memo": "돌파 확인 후 진입"
  }],
  "page": 1,
  "size": 10,
  "totalItems": 23,
  "totalPages": 3,
  "hasPrevious": false,
  "hasNext": true
}
```

배포 호환을 위해 `page`가 없는 기존 `from`/`to`/`limit`/`cursor` keyset 모드도 유지한다. Legacy 모드는 기존처럼 `from`/`to`가 필수이고 최대 3 calendar years다. 숫자 page 모드에서 `cursor`나 `limit`을 함께 보내면 `TRADING_INVALID_REQUEST`이며, `size`는 `page` 없이 사용할 수 없다. 숫자 page 모드의 `from`/`to` 한 쌍은 허용된다.

`PATCH /episodes/{episodeId}/memo`는 `{"memo":"..."}`를 받고 최대 4,000자, 성공 시 `204`다. 빈 문자열은 메모 삭제다.

## 상세 이벤트와 차트

`GET /episodes/{episodeId}`는 `INITIAL_ENTRY`, `SCALE_IN`, `PARTIAL_EXIT`, `FINAL_EXIT` 이벤트를 순서대로 제공한다.

- 최초 진입·최종 종료: `5m`, `1h`, `4h`, `1d`, `1w` 각각 최대 240개
- 추가 진입·부분 청산: `5m` 최대 240개
- 캔들은 과거→현재 순이고 체결이 속한 캔들이 마지막이다.
- candle time은 기존 시장 API와 같은 epoch seconds, marker는 정확한 `executedAtEpochMs`와 fill 가격이다.
- marker의 점 렌더링과 위치 계산은 프론트엔드 책임이다.
- marker는 정확하지만 5분 내부 tick 경로와 고가/저가 발생 순서는 복원하지 않는다.
- 위 규칙은 raw `events[].charts` 계약이다. 모든 raw chart는 `continuationStartIndex=candles.length`, `finalExitMarker=null`, `continuationStatus=NONE`이며 미래 캔들을 포함하지 않는다.

```json
{
  "episode": {"id": 4102, "symbol": "BTCUSDT", "status": "CLOSED"},
  "events": [{
    "sequence": 1,
    "type": "INITIAL_ENTRY",
    "allocatedQuantity": 0.02,
    "positionQuantityAfter": 0.02,
    "allocatedRealizedPnl": 0,
    "allocatedCommission": 0.12,
    "fill": {"tradeId": 991, "orderId": 881, "executedAtEpochMs": 1789691402123, "price": 60123.45},
    "charts": {"5m": {
      "timeframe": "5m",
      "marker": {"executedAtEpochMs": 1789691402123, "price": 60123.45},
      "candles": [{
        "openTimeEpochSeconds": 1789691400,
        "closeTimeEpochSeconds": 1789691699,
        "open": 60100, "high": 60180, "low": 60090, "close": 60150, "volume": 120.5
      }]
    }}
  }]
}
```

상세 응답의 기존 `events`는 raw fill/event의 기존 캔들 범위와 의미를 유지한다. 새 `actions`는 표시 전용 additive 배열이며 없을 때도 `null`이 아니라 `[]`다. `charts.*.finalExitMarker`만 종료가 표시 범위에 없을 때 nullable이다.

```json
{
  "episode": {"id": 4102, "symbol": "BTCUSDT", "outcome": "PROFIT"},
  "events": [{"sequence": 10, "type": "PARTIAL_EXIT", "fill": {"orderId": 881}}],
  "actions": [{
    "id": "4102:10-19",
    "sequence": 3,
    "type": "FINAL_EXIT",
    "orderId": 881,
    "fillCount": 10,
    "totalAllocatedQuantity": 0.50,
    "weightedAveragePrice": 60123.45,
    "summedAllocatedRealizedPnl": 42.10,
    "summedAllocatedCommission": 0.28,
    "firstExecutedAtEpochMs": 1789691402100,
    "lastExecutedAtEpochMs": 1789691402999,
    "positionQuantityAfter": 0,
    "aggregated": true,
    "representativeEventSequence": 19,
    "charts": {"5m": {
      "timeframe": "5m",
      "marker": {"executedAtEpochMs": 1789691402999, "price": 60123.45},
      "candles": [],
      "continuationStartIndex": 0,
      "finalExitMarker": null,
      "continuationStatus": "NONE"
    }}
  }]
}
```

- `id`는 `{episodeId}:{firstRawEventSequence}-{lastRawEventSequence}` 형태의 opaque string이며 프론트는 파싱하지 않는다.
- `type`은 `INITIAL_ENTRY | SCALE_IN | PARTIAL_EXIT | FINAL_EXIT`다.
- 같은 episode 안에서 연속된 진입 event 또는 연속된 종료 event이고 `orderId`가 같을 때 한 action으로 묶는다. `INITIAL_ENTRY`로 시작한 동일 주문의 후속 `SCALE_IN` fill은 하나의 `INITIAL_ENTRY` action이다. 이후 별도 주문의 `SCALE_IN`은 별도 action이며, 동일한 후속 진입 주문의 연속 fill끼리는 하나의 `SCALE_IN` action이다. 종료 action은 마지막 `positionQuantityAfter`가 0이면 `FINAL_EXIT`, 0보다 크면 `PARTIAL_EXIT`다.
- 서로 다른 `orderId`는 실행 시각이 같아도 합치지 않는다. flip의 반대편 신규 진입이나 Hedge `LONG`/`SHORT` lane 등 episode 경계도 넘지 않는다.
- 집계 action의 수량은 allocated quantity 합, 가격은 allocated quantity 가중평균, 손익·수수료는 allocated 값의 합이다.
- `representativeEventSequence`는 마지막 raw event를 가리킨다. `INITIAL_ENTRY` 이외의 action `charts`는 그 event의 candle을 재사용하고 marker만 `lastExecutedAtEpochMs`와 `weightedAveragePrice`로 바꾼다. `aggregated=true`면 UI는 raw marker 대신 이 marker를 표시한다.
- `INITIAL_ENTRY` action은 `5m`, `1h`, `4h`, `1d`, `1w` 각각 진입 시점까지의 최대 240봉에 진입 다음 캔들부터 최대 120봉을 덧붙인다. `continuationStartIndex`가 흐림 영역의 첫 index다.
- 종료 episode에서 최종 종료 캔들이 각 timeframe의 120개 연장 범위 안에 있으면 그 캔들까지 포함하고 정확한 최종 종료 action의 시간·가중평균 가격을 `finalExitMarker`로 반환하며 `continuationStatus=FINAL_EXIT_INCLUDED`다. 범위를 넘으면 120봉에서 멈추고 marker 없이 `CAPPED_120`이다. 열린 episode는 현재 존재하는 캔들을 최대 120개까지 붙이고 marker 없이 `OPEN_POSITION_120`이다.
- 나머지 action chart는 `continuationStartIndex=candles.length`, `finalExitMarker=null`, `continuationStatus=NONE`이다. `continuationStatus` 값은 `NONE | FINAL_EXIT_INCLUDED | CAPPED_120 | OPEN_POSITION_120`이다.
- 원본 fills는 `events[].fill`에 그대로 남으며 삭제하거나 집계값으로 대체하지 않는다.

One-way `BOTH`에서 한 fill이 0을 넘어 반대 포지션을 열면 종료와 신규 진입 allocation으로 나눈다. realized PnL은 종료 에피소드에 전액 귀속하고 수수료만 수량 비율로 나눈다. Hedge `LONG`/`SHORT` lane은 독립적이며 over-close를 정상 flip으로 만들지 않는다.

`episode.outcome`의 `PROFIT | LOSS | BREAKEVEN`은 손익 부호만 나타낸다. 현재 수집하는 Binance 자료에는 강제청산 사실을 신뢰성 있게 증명하는 명시적 필드가 없으므로 API는 liquidation 여부나 청산 사유를 제공하지 않으며, 손익 결과로 강제청산을 추론해서도 안 된다.

## 기간 요약과 금융 의미

`GET /summary?from={epochMs}&to={epochMs}`는 실현손익, 수수료, 펀딩, 양수/음수 futures wallet transfer, 순변화와 일별 누적 시계열을 반환한다. Summary만 `from`/`to`가 항상 필수이고 `from` 포함, `to` 미포함, `from < to`, 최대 3 calendar years를 유지한다. 체결 손익·수수료는 fill의 `executedAt`, 펀딩과 futures wallet transfer는 원장 이벤트의 `occurredAt`이 기간에 속하는지를 기준으로 집계한다.

```json
{
  "from": "2026-09-01T00:00:00Z",
  "to": "2026-10-01T00:00:00Z",
  "realizedPnl": 220.5,
  "commission": 10.2,
  "fundingFee": -3.1,
  "deposits": 500,
  "withdrawals": 100,
  "netChange": 607.2,
  "cumulative": [{"time":"2026-09-18T00:00:00Z","netChange":11.84,"cumulativeNetChange":11.84}]
}
```

deposit/withdrawal은 USD-M **futures wallet transfer의 부호 방향**이며 블록체인 온체인 입출금이 아니다. 수수료 원본은 asset별로 보존한다. `commission`과 `netPnl`에는 `pnlAsset`과 같은 수수료만 포함하며 BNB 등 다른 자산은 `commissionByAsset`에 남기고 `financialsComplete=false`로 표시한다. income에는 Hedge position side가 없으므로 동시 활성 에피소드에는 당시 절대 수량 비율로 펀딩을 배분한다. 이는 결정적 추정이며 거래소가 제공한 정확한 position-side 귀속은 아니다.

`GET /ledger?page=1&size=10&eventType=FUTURES_WALLET_TRANSFER`는 전체 보유 원장을 기본으로 숫자 페이지 조회한다. 선택한 하루의 `from`/`to` 규칙과 페이지 메타데이터, legacy 호환 정책은 에피소드 목록과 같고 기간 기준은 `occurredAt`이다. 정렬은 `occurredAt DESC, id DESC`이며 `eventType`은 `FUNDING_FEE | FUTURES_WALLET_TRANSFER | OTHER`다. `FUTURES_WALLET_TRANSFER`를 온체인 입출금 UI와 합치면 안 된다.

```json
{
  "items": [{
    "id": 81,
    "transactionId": 99123,
    "eventType": "FUTURES_WALLET_TRANSFER",
    "incomeType": "TRANSFER",
    "asset": "USDT",
    "symbol": null,
    "amount": 500,
    "occurredAtEpochMs": 1789691402123,
    "occurredAt": "2026-09-18T03:10:02.123Z"
  }],
  "page": 1,
  "size": 10,
  "totalItems": 1,
  "totalPages": 1,
  "hasPrevious": false,
  "hasNext": false
}
```

오류 형식은 `{"code":"...","message":"...","details":{}}`다. 주요 코드는 `TRADING_CONNECTION_NOT_FOUND`, `TRADING_CONNECTION_NOT_ACTIVE`, `TRADING_ENCRYPTION_KEY_UNAVAILABLE`, `TRADING_CREDENTIAL_DECRYPTION_FAILED`, `BINANCE_CREDENTIAL_VALIDATION_FAILED`, `TRADING_INVALID_REQUEST`, `TRADING_INVALID_CURSOR`, `TRADING_SYNC_NOT_FOUND`, `TRADING_EPISODE_NOT_FOUND`다.
