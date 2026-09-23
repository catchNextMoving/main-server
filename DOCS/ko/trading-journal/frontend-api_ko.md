# Binance USD-M 거래일지 프론트엔드 API 계약

## 범위와 보안

모든 경로는 `/api/v1/trading-journal` 아래에 있고 로그인 세션과 SPA CSRF 계약을 사용한다. MVP 시장은 Binance USDⓈ-M Futures다. API key와 secret은 응답·로그에 포함하지 않고 AES-256-GCM 암호문으로만 저장한다. `TRADING_JOURNAL_ENCRYPTION_KEY`는 base64 32-byte 값이어야 하며 누락·복호화 실패 시 연결/동기화를 안전하게 거부한다.

사용자는 Binance에서 **거래 및 출금 권한을 끈 조회 전용 key**를 발급해야 한다. 서버는 USD-M 계정 조회와 Wallet `apiRestrictions.enableReading=true`를 모두 확인한다. 거래·출금 권한은 요구하지 않으며 사용자는 Binance 콘솔에서도 해당 권한이 꺼져 있는지 확인해야 한다.

현재 연결 모델은 사용자당 `BINANCE + USD_M_FUTURES` 연결을 최대 1개 허용한다. 같은 사용자가 다시 연결하면 기존 연결의 자격 증명을 교체한다. Binance USDⓈ-M 잔고 조회의 `accountAlias`로 계정을 식별하므로, 다른 API key를 사용하더라도 활성 연결이 다른 캐넥트 계정에 있으면 등록을 거절한다. 식별값과 기존 소유자 정보는 API 응답에 포함하지 않는다. 연결, 동기화 상태, 에피소드 목록·상세·메모·중요·숨김, 원장은 모두 로그인한 `userAccountId`의 연결 ID로 범위를 제한하며 다른 사용자의 ID를 전달해도 조회하거나 수정할 수 없다.

## 연결과 동기화

- `POST /connection`: `{"apiKey":"...","apiSecret":"..."}`로 연결한다.
- 이미 다른 캐넥트 계정에 연결된 바이낸스 계정이면 `409 TRADING_BINANCE_ACCOUNT_ALREADY_CONNECTED`와 `details={}`를 반환한다. 기존 연결의 식별값을 확인할 수 없으면 중복 여부를 추측하지 않고 `503 TRADING_BINANCE_ACCOUNT_VERIFICATION_UNAVAILABLE`로 등록을 중단한다.
- `GET /connection`: `exchange`, `marketType`, API key 원문을 포함하지 않는 SHA-256 fingerprint, `status`, `lastSyncedAt`, `connectedAt`, 실행 중인 `activeSyncId`, `journalTier`, `limits`를 반환한다.
- `DELETE /connection`: `204`. 암호문을 즉시 파기하고 계정 점유를 해제하되 이미 가져온 fills, 원장, 에피소드, 메모는 보존한다.
- `POST /sync`: `202`와 sync 상태를 반환한다.
- `GET /sync/{syncId}`: `QUEUED | RUNNING | COMPLETED | FAILED`와 `completedWindows`, `totalWindows`, `windows`를 조회한다. 각 window는 `kind(TRADE|INCOME|DEPOSIT|WITHDRAWAL)`, 범위, 상태, 시도 횟수, 공개 오류 코드를 포함한다.

```json
{
  "syncId": "a5ae3d91-8bba-421c-a524-dce37a6c152b",
  "type": "INITIAL",
  "status": "QUEUED",
  "from": "2023-09-20T02:00:00Z",
  "to": "2026-09-20T02:00:00Z",
  "importedFills": 0,
  "importedLedgerEvents": 0,
  "importedDeposits": 0,
  "importedWithdrawals": 0,
  "errorCode": null
}
```

최초 동기화는 현재 거래일지 등급의 보존 시작 시각을 고정한다. 체결·income은 1년 이하 archive window로, 실제 입금·출금은 Binance Wallet API 제한보다 짧은 89일 window로 나눈다. Wallet window 안에서는 `limit=1000`과 `offset`을 사용해 빈 페이지가 나올 때까지 조회한다. 요청 결과가 불명확한 archive는 월간 quota 중복 소비를 막기 위해 자동 재요청하지 않고 `REQUEST_UNCERTAIN`으로 남긴다. 모든 저장은 거래소 식별자 unique key로 멱등이다.

체결의 심볼이 `market_symbol`에 등록되지 않았으면 해당 행은 저장하지 않고, 연결 ID·로그용으로 안전하게 변환한 심볼·건너뛴 행 수를 심볼별 경고 로그에 남긴다. 이 경고만으로 동기화가 실패하거나 누락분이 자동 복구되지는 않으므로, 발생 시 시장 심볼 등록 상태와 해당 거래 기간의 재수집 필요성을 확인해야 한다. API 자격 증명과 체결 식별자는 로그에 남기지 않는다.

실패한 최초 동기화를 다시 실행하면 새 window 묶음을 만들지 않고 현재 정책 범위를 완전히 덮는 가장 최근 `FAILED` 초기 job을 재개한다. `IMPORTED` window는 건너뛰고, `POLLING` window는 저장된 `downloadId`로 같은 archive를 다시 확인하며, 아직 요청하지 않은 `REQUESTED` window만 새 archive를 요청한다. `REQUESTING` 또는 `REQUEST_UNCERTAIN`은 Binance 월간 quota를 중복 소비할 수 있으므로 자동 재요청하지 않는다. Binance가 반환하는 다운로드 링크는 HTTPS Binance 도메인과 현재 확인된 전용 CloudFront 배포 호스트만 허용한다. CSV parser는 API식 camelCase header와 실제 download archive의 사람이 읽는 header/BOM/UTC 문자열 시각/asset이 붙은 금액 형식을 모두 처리한다.

## 거래일지 등급과 보존 정책

거래일지 등급은 검색 기능의 `AccountTier`와 독립적이다. 역할이 `ADMIN`이거나 현재 시각에 유효한 거래일지 `PAID` entitlement가 있으면 유료 정책을 적용하고, 그 외에는 무료 정책을 적용한다.

- `FREE`, `PAID`, `ADMIN`: 모두 UTC 기준 최근 3 calendar years, 체결 최대 50,000개, 금융 이벤트 최대 100,000개
- 금융 이벤트 한도는 futures income ledger와 실제 wallet deposit/withdrawal을 합친 개수다.
- 동기화가 끝날 때 기간과 개수 한도를 적용한 뒤 에피소드를 다시 만든다. 한 에피소드와 flip 양쪽이 공유하는 fill 묶음은 일부만 남기지 않는다.
- `important=true` 에피소드가 속한 공유-fill 연결 컴포넌트 전체는 기간과 fill 한도에서 제외해 장기 보존한다. 이 fills는 일반 fill 한도를 소비하지 않는다.
- 중요 에피소드의 활성 구간과 symbol에 해당하는 `FUNDING_FEE`만 금융 이벤트 기간·개수 한도에서 제외한다. 입출금, wallet transfer, 무관 원장은 보호하지 않는다. rebuild 뒤 중요 에피소드의 `fundingFee`, `netPnl`, `outcome`이 유지된다.
- 중요 에피소드 개수는 모든 등급에서 무제한이다. 상태 변경은 사용자와 연결을 잠가 동시 전환을 직렬화한다.
- `important=false`로 해제한 오래된 에피소드는 즉시 삭제하지 않고 다음 sync retention에서 일반 정책을 적용한다. `hidden`과 `important`는 독립이므로 둘 다 `true`일 수 있다.
- backfill로 더 오래된 최초 fill이 추가돼 canonical `openingFillId`가 바뀌면, 같은 symbol·position lane·direction에서 실제 fill이 겹치는 기존 episode의 메모·중요·숨김을 새 canonical episode로 이관한다. reconstruction 결과에 없는 derived episode는 제거하며 flip 반대편과 Hedge lane의 상태는 합치지 않는다.

관리자는 `GET|PUT /api/v1/admin/trading-journal/users/{userId}/entitlement`로 `FREE|PAID`, `validFrom`, nullable `validUntil`, `source`를 조회·설정한다. 설정이 없으면 `configuredTier`, 기간, source, `updatedByUserId`, `updatedAt`은 `null`이며 응답에는 항상 `effectiveJournalTier`와 현재 `limits`가 포함된다. `FREE` PUT은 유료 entitlement를 명시적으로 초기화한다.

## 목록과 메모

`GET /episodes?page=1&size=10&symbol=BTCUSDT&positionSide=BOTH&outcome=PROFIT&important=true&visibility=VISIBLE`

- 새 프론트 계약은 1-based `page`와 `size`를 사용한다. `size` 기본값은 10이고 허용 범위는 1~100이다.
- 날짜를 보내지 않으면 로그인 사용자가 보유한 전체 에피소드를 조회한다.
- 특정 하루를 선택하면 프론트가 로컬 calendar day 시작을 `from`, 다음 날 시작을 exclusive `to`로 epoch milliseconds로 보낸다. 둘은 한 쌍이어야 하고 `from < to`, 최대 26시간이어야 한다.
- 날짜 필터는 에피소드의 최초 진입 시각인 `openedAt` 기준이다. 날짜를 바꾸면 `page=1`부터 다시 요청한다.
- 정렬은 `openedAt DESC, id DESC`다.
- `symbol`, `positionSide(BOTH|LONG|SHORT)`, `outcome(PROFIT|LOSS|BREAKEVEN)`, boolean `important`는 선택 필터다.
- `visibility`는 `VISIBLE | HIDDEN | ALL`이고 기본값은 `VISIBLE`이다. 따라서 기존 요청은 `hidden=false`만 반환한다. 숨김 목록은 `HIDDEN`, 숨김을 포함한 전체는 `ALL`을 사용한다.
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
    "memo": "돌파 확인 후 진입",
    "important": true,
    "hidden": false
  }],
  "page": 1,
  "size": 10,
  "totalItems": 23,
  "totalPages": 3,
  "hasPrevious": false,
  "hasNext": true
}
```

배포 호환을 위해 `page`가 없는 기존 `from`/`to`/`limit`/`cursor` keyset 모드도 유지한다. Legacy 모드는 기존처럼 `from`/`to`가 필수이고, `important=true`로 정책 cutoff 이전을 조회할 때도 한 요청 범위는 최대 3 calendar years다. cursor에는 `important`와 `visibility`가 함께 서명되므로 필터를 바꿔 재사용할 수 없다. 숫자 page 모드의 `important=true` 무날짜 요청은 장기 보존한 중요 episode 전체를 조회한다. 숫자 page 모드에서 `cursor`나 `limit`을 함께 보내면 `TRADING_INVALID_REQUEST`이며, `size`는 `page` 없이 사용할 수 없다. 숫자 page 모드의 `from`/`to` 한 쌍은 허용된다.

`PATCH /episodes/{episodeId}/memo`는 `{"memo":"..."}`를 받고 최대 4,000자, 성공 시 `204`다. 빈 문자열은 메모 삭제다.

`PATCH /episodes/{episodeId}`는 중요/숨김 상태의 부분 업데이트다. 두 필드는 독립이며 적어도 하나를 보내야 한다.

```json
{"important": true, "hidden": true}
```

```json
{
  "episodeId": 4102,
  "important": true,
  "hidden": true,
  "importantUsage": {"current": 17, "limit": null, "unlimited": true}
}
```

모든 등급에서 `importantUsage.limit=null`, `unlimited=true`다. 필드가 없는 `{}`는 `400 TRADING_INVALID_REQUEST`, 존재하지 않거나 타 사용자 episode는 `404 TRADING_EPISODE_NOT_FOUND`다. 현재 정책 cutoff 이전의 non-important episode는 `important=true`로 되살릴 수 없고 동일한 `404`를 반환하지만, `hidden`만 바꾸는 요청은 중요 episode로 되살리지 않으므로 허용한다. cutoff 이전이어도 이미 중요한 episode는 목록·상세·메모·차트 접근, 숨김 변경, `important=false` 해제가 가능하다.

날짜 그룹의 숨김 개수는 목록 응답을 비대하게 만들지 않도록 별도 endpoint로 조회한다.

`GET /episodes/hidden-counts?from=&to=&symbol=&positionSide=&outcome=&important=&groupTimeZone=Asia/Seoul`

```json
{
  "groupTimeZone": "Asia/Seoul",
  "counts": [{"date": "2026-09-21", "count": 3}]
}
```

`symbol`, `positionSide`, `outcome`, `important`와 날짜 조건은 목록과 같다. `visibility`는 받지 않고 항상 숨김 episode만 센다. `groupTimeZone`은 IANA zone ID이며 기본값은 `Asia/Seoul`이다. `date`는 `openedAt`을 해당 zone으로 변환한 local calendar date이므로 프론트도 같은 zone으로 그룹 키를 만들어야 한다. UTC 날짜로 그룹하는 화면은 `groupTimeZone=UTC`를 명시한다.

## 상세 이벤트와 차트

`GET /episodes/{episodeId}`는 `INITIAL_ENTRY`, `SCALE_IN`, `PARTIAL_EXIT`, `FINAL_EXIT` 이벤트를 순서대로 제공한다.

표시용 `actions[].charts`만 사용하는 화면은 `GET /episodes/{episodeId}?includeEventCharts=false`를 요청할 수 있다. 이때 모든 원본 `events[].fill`과 표시용 `actions[].charts`는 유지되고 `events[].charts`만 빈 객체 `{}`로 반환된다. 서버도 생략된 원본 차트 조회를 수행하지 않는다. 매개변수를 생략하면 기존과 같이 원본 이벤트 차트를 포함한다.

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

`GET /wallet-transactions?page=1&size=10&from=&to=&direction=`는 실제 Binance crypto 입출금을 숫자 페이지로 조회한다. `direction`은 `DEPOSIT | WITHDRAWAL`이며 정렬과 날짜 범위 규칙은 원장 페이지와 같다. 응답 항목은 `id`, `direction`, `recordId`, `asset`, `amount`, nullable `withdrawalFee`, `network`, `statusOriginal`, `statusNormalized`, nullable `txId`, `occurredAt`, nullable `completedAt`이다. 주소와 address tag는 저장·응답·로그에 포함하지 않는다. 이 endpoint의 실제 입출금과 `/ledger`의 `FUTURES_WALLET_TRANSFER`는 서로 다른 개념이다.

오류 형식은 `{"code":"...","message":"...","details":{}}`다. 보존 범위 이전을 요청하면 `TRADING_JOURNAL_POLICY_RANGE_EXCEEDED`와 함께 `journalTier`, `historyYears`, `maxFills`, `maxLedgerEvents`, `earliestAllowedAt`을 반환한다. 연결 충돌은 `TRADING_BINANCE_ACCOUNT_ALREADY_CONNECTED`(409), 기존 연결 식별 불가는 `TRADING_BINANCE_ACCOUNT_VERIFICATION_UNAVAILABLE`(503)다. 그 밖의 주요 코드는 `TRADING_CONNECTION_NOT_FOUND`, `TRADING_CONNECTION_NOT_ACTIVE`, `TRADING_ENCRYPTION_KEY_UNAVAILABLE`, `TRADING_CREDENTIAL_DECRYPTION_FAILED`, `BINANCE_CREDENTIAL_VALIDATION_FAILED`, `TRADING_INVALID_REQUEST`, `TRADING_INVALID_CURSOR`, `TRADING_SYNC_NOT_FOUND`, `TRADING_EPISODE_NOT_FOUND`다.
