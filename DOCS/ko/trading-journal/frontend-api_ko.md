# Binance USD-M 거래일지 프론트엔드 API 계약

## 범위와 보안

모든 경로는 `/api/v1/trading-journal` 아래에 있고 로그인 세션과 SPA CSRF 계약을 사용한다. MVP 시장은 Binance USDⓈ-M Futures다. API key와 secret은 응답·로그에 포함하지 않고 AES-256-GCM 암호문으로만 저장한다. `TRADING_JOURNAL_ENCRYPTION_KEY`는 base64 32-byte 값이어야 하며 누락·복호화 실패 시 연결/동기화를 안전하게 거부한다.

사용자는 Binance에서 **거래·출금·자금 이동 권한을 모두 끈 조회 전용 key**를 발급해야 한다. 서버는 USD-M 계정 조회와 Wallet `apiRestrictions`의 읽기 권한 및 쓰기 권한 플래그를 확인한다. 연결할 때와 동기화 시작 시 검사하며, 실행 중에도 각 수집 구간·archive 폴링·최근 체결 대조·재구성 전에 다시 검사한다. 확인 응답이 불완전하거나 검사에 실패하면 안전하게 중단한다.

현재 연결 모델은 사용자당 `BINANCE + USD_M_FUTURES` 연결을 최대 1개 허용한다. 같은 사용자가 다시 연결하면 기존 연결의 자격 증명을 교체한다. Binance USDⓈ-M 잔고 조회의 `accountAlias`로 계정을 식별하므로, 다른 API key를 사용하더라도 활성 연결이 다른 캐넥트 계정에 있으면 등록을 거절한다. 식별값과 기존 소유자 정보는 API 응답에 포함하지 않는다. 연결, 동기화 상태, 에피소드 목록·상세·메모·중요·숨김, 원장은 모두 로그인한 `userAccountId`의 연결 ID로 범위를 제한하며 다른 사용자의 ID를 전달해도 조회하거나 수정할 수 없다.

## 연결과 동기화

연결 응답과 모든 `Sync` 응답(동기화 시작·과거 수집 재시도·상태 폴링)은 숫자 `storedFills`, `storedFinancialEvents`를 제공한다. 각각 현재 연결에 보관된 전체 체결 수와 선물 income 원장·실제 Wallet 입출금의 합계다. 기간·심볼·숨김·중요 필터와 무관하며 자료가 없으면 0이다. 연결 해제 후에도 남은 자료를 포함하고, 중복 수집·보존 정리·삭제 결과를 반영한다. 과거 완료 작업을 조회해도 현재 보관량을 반환한다. 이번 작업의 `imported*` 건수와 구분하며 `limits.maxFills`, `limits.maxLedgerEvents`는 그대로 유지한다.

## 기간별 매매 통계

`GET /summary`는 기존 손익·누적 시계열과 함께 `tradeStatistics: { total, longTrades, shortTrades }`를 반환한다. 각 그룹은 숫자 `tradeCount`, `winningTradeCount`, `losingTradeCount`, `breakevenTradeCount`, `incompleteFinancialTradeCount`와 `winRate`를 가진다. `winRate`는 `winningTradeCount / tradeCount * 100`을 소수 둘째 자리까지 반올림한 0~100 숫자이며 거래가 없으면 `null`이다. 본전도 분모에 포함한다.

통계는 `[from,to)`에 최종 청산된 `CLOSED` 포지션 1개를 1회로 센다. 열린 포지션은 제외하고, 숨김·중요 거래와 기간 이전에 개설한 포지션의 기간 내 청산은 포함한다. 목록의 심볼·방향·결과 필터와 독립적이며 실제 `direction`으로 롱·숏을 분류하므로 `positionSide=BOTH`도 올바른 그룹에 포함된다. 수수료·펀딩이 반영된 `netPnl` 부호로 승·패·본전을 판정하고, 다른 자산 수수료를 반영하지 못한 건수는 `incompleteFinancialTradeCount`로 제공한다. 전체는 롱+숏, 거래 수는 승+패+본전과 같다. 날짜 생략·epoch milliseconds·보관기간 제한은 기존 summary 계약을 따른다.

V53이 기존 자료를 집계하고 원본 변경과 같은 트랜잭션에서 보관 건수·UTC 일별 통계를 유지한다. 통계 조회는 완전한 UTC 날짜의 집계와 양끝 부분 날짜의 원본을 조합하며 summary 전체를 동일한 읽기 스냅샷으로 조회한다. 기존 금융 합계·누적 시계열은 원본 조회 방식을 유지한다.

## 연결과 동기화 상세

- `POST /connection`: `{"apiKey":"...","apiSecret":"..."}`로 연결한다.
- 쓰기 권한이 켜져 있으면 연결과 동기화 시작을 거절한다: `422 BINANCE_API_KEY_UNSAFE_PERMISSIONS`, `details.enabledPermissions`에는 Binance의 활성 권한 필드명 배열이 담긴다. 프론트는 "바이낸스에서 거래/출금/자금 이동 권한을 끈 뒤 다시 등록하거나 동기화하세요"를 안내한다. 검사 대상은 `enableWithdrawals`, `enableSpotAndMarginTrading`, `enableFutures`, `enableMargin`, `enableInternalTransfer`, `permitsUniversalTransfer`, `enableVanillaOptions`, `enableFixApiTrade`, `enablePortfolioMarginTrading`이다. 핵심 권한 필드가 누락된 응답은 `BINANCE_API_KEY_PERMISSIONS_INVALID`로 거절한다.
- 이미 다른 캐넥트 계정에 연결된 바이낸스 계정이면 `409 TRADING_BINANCE_ACCOUNT_ALREADY_CONNECTED`와 `details={}`를 반환한다. 기존 연결의 식별값을 확인할 수 없으면 중복 여부를 추측하지 않고 `503 TRADING_BINANCE_ACCOUNT_VERIFICATION_UNAVAILABLE`로 등록을 중단한다.
- `GET /connection`: `exchange`, `marketType`, API key 원문을 포함하지 않는 SHA-256 fingerprint, `status`, `lastSyncedAt`, `connectedAt`, 실행 중인 `activeSyncId`, 최근 사용자 요청의 `lastSyncId`, 별도 과거 수집의 `historyBackfill`, `journalTier`, `limits`를 반환한다. `historyBackfill`은 없으면 `null`, 있으면 `{syncId,status,remainingWindows,retryAt}`다. `resumableSyncId`는 이전 클라이언트용 월 대기 ID이며 새 UI의 상태 복원에 사용하지 않는다.
- `DELETE /connection`: `204`. 암호문을 즉시 파기하고 계정 점유를 해제하되 이미 가져온 fills, 원장, 에피소드, 메모는 보존한다.
- `POST /sync`: `202`와 sync 상태를 반환한다. 최초 전체 수집 이후에는 최근 내역 갱신을 요청하며, 대기 중인 과거 수집을 재개하지 않는다.
- `POST /sync/history`: 실패한 별도 과거 수집을 수동 재시도하거나 재개 가능 시각 이후 실행을 요청한다. 월 대기 기한 이전에는 `409 TRADING_HISTORY_NOT_DUE`와 `details.retryAt`을 반환한다. 대기 작업이 없으면 `404 TRADING_HISTORY_NOT_PENDING`, 다른 동기화가 실행 중이면 `409 TRADING_SYNC_ALREADY_RUNNING`이다. 정상 월간 재개에는 이 호출이 필요하지 않다.
- `GET /sync/{syncId}`: `QUEUED | RUNNING | WAITING_RATE_LIMIT | WAITING_QUOTA | PARTIALLY_COMPLETED | COMPLETED | FAILED`와 `completedWindows`, `totalWindows`, `windows`를 조회한다. 각 window는 `kind(TRADE|INCOME|DEPOSIT|WITHDRAWAL)`, 범위, 상태, 시도 횟수, 공개 오류 코드를 포함한다.

`WAITING_RATE_LIMIT`는 실패가 아니라 서버가 요청 예산을 기다리는 상태다. 동일한 `syncId`가 유지되고 `activeSyncId`에도 포함된다. `retryAt`(UTC ISO 시각)은 다음 재개 시도 시점이며 그때 즉시 완료된다는 뜻은 아니다. 이 상태에서도 프론트는 기존 상태 폴링을 유지하고 “바이낸스 요청 한도 대기 중 / 자동 재개 예정”으로 표시한다. 재시도 버튼으로 새 동기화를 만들지 않는다. `errorCode`는 `BINANCE_RATE_LIMIT_WAIT`, `BINANCE_IP_BANNED`, `BINANCE_RATE_LIMIT_COORDINATOR_UNAVAILABLE` 중 하나다. 기존 `TRADING_SYNC_WORKER_BUSY` 대기 작업도 자동 재개되지만 새 실행 공간 대기는 `QUEUED`다. `retryAt`은 월 대기와 부분완료 상태에서도 반환하며, 나머지 상태에서는 `null`이다. 큐 크기나 앞 순번은 반환하지 않는다.

연결 등록이나 동기화 시작 전 검사에서 한도 대기가 발생하면 아직 작업이 생성되지 않았을 수 있다. 이 경우 HTTP `503`과 `code`, `details.retryAt`을 반환하므로 안내한 시각 이후 사용자가 다시 시도한다. 이는 쓰기 권한 경고가 아니다. 서버의 공유 제한기·배포 설정은 [요청 가중치 제한](request-weight_ko.md)을 따른다.

`QUEUED`는 접수 후 대기뿐 아니라 archive 준비 대기·배포 중 반환도 포함한다. 계속 같은 `syncId`를 폴링하며 새 작업을 만들지 않는다. 재배포/강제 종료 후에도 저장된 진행 상태에서 자동 재개한다. 종료 중 새 연결·동기화 접수의 `503 TRADING_SYNC_WORKER_DRAINING`은 활성 서버에서 재시도할 수 있고 API key 권한 오류가 아니다.

`PARTIALLY_COMPLETED`는 실패나 실행 중 상태가 아니라 이번 실행의 종료다. `completedAt`이 있고, `retryAt`은 한도에 도달한 요청 시각 기준 다음 UTC 월 1일이다. 마무리 작업 중 월이 바뀌어도 재개를 한 달 더 늦추지 않는다. 폴링을 종료하고 목록·요약·연결 상태를 다시 조회한다. 재접속 시 `activeSyncId`가 있으면 그 작업을 폴링하고, 없으면 `lastSyncId`로 최근 사용자 실행 결과를 복원한다. `historyBackfill.status=WAITING_QUOTA`는 별도 대기 안내로 표시하며 최신 동기화 버튼을 막지 않는다. 예: “수집 가능한 내역 반영 완료 · 과거 구간 10개는 10월 1일 이후 자동 수집 예정”. 실제 시각은 서버 값에서 사용자 시간대로 변환한다. `remainingWindows`는 연수/거래 건수가 아니라 체결·원장·입출금 수집 구간 수다. 과거 작업이 `QUEUED/RUNNING/WAITING_RATE_LIMIT`면 실제 실행 중이므로 `activeSyncId`를 따른다.

동기화 실행 중 권한이 켜지면 다음 검사 지점에서 추가 수집을 중단하고 작업을 `FAILED`로 표시한다. `GET /sync/{syncId}`의 `errorCode=BINANCE_API_KEY_UNSAFE_PERMISSIONS`와 `enabledPermissions`로 이유를 전달한다. 이미 저장된 데이터와 재개 가능한 window는 유지하며, Binance에서 해당 권한을 끈 뒤 동기화를 다시 요청하면 재검사 후 재시도한다. 권한 검사는 각 Binance 요청과 원자적으로 묶을 수 없으므로, 권한 변경 직후부터 다음 검사 전까지의 짧은 구간은 실시간 차단을 보장하지 않는다.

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
  "errorCode": null,
  "enabledPermissions": []
}
```

최초 동기화는 현재 거래일지 등급의 보존 시작 시각을 고정한다. 체결·income은 1년 이하 archive window로, 실제 입금·출금은 Binance Wallet API 제한보다 짧은 89일 window로 나눈다. Wallet window 안에서는 `limit=1000`과 `offset`을 사용해 빈 페이지가 나올 때까지 조회한다. 요청 결과가 불명확한 archive는 월간 quota 중복 소비를 막기 위해 자동 재요청하지 않고 `REQUEST_UNCERTAIN`으로 남긴다. 유효한 헤더만 있고 데이터 행이 없는 CSV/ZIP archive도 정상 수집으로 `IMPORTED` 처리한다. `IMPORTED`는 해당 기간에 거래가 있었다는 뜻이 아니라 원본을 읽었다는 뜻이다. 빈 파일이나 필수 CSV 헤더가 없는 archive는 `BINANCE_ARCHIVE_INVALID`로 실패하며 해당 window를 `IMPORTED` 또는 전체 동기화를 `COMPLETED`로 기록하지 않는다. 모든 저장은 거래소 식별자 unique key로 멱등이다.

최근 89일 안에서 시작하는 증분 동기화는 월간 archive 요청 한도를 소모하지 않도록 income을 페이지별 REST API로 가져온다. 사용자 요청 동기화는 에피소드 재구성 직전에 최근 체결을 별도 대조하며, 과거 전용 job은 이 최근 REST 작업을 반복하지 않는다. 기본적으로 종료 시각 이전 7일을 다시 보고, 증분 동기화에 더 오래된 미동기화 구간이 있으면 그 시작보다 7일 앞부터(최대 최근 89일) 확인한다. 심볼 없는 `allOrders`에서 실제 체결된 주문의 심볼을 찾고 기존 저장 체결의 심볼도 합친 뒤, 각 심볼의 `userTrades`를 조회한다. 응답이 1,000건 상한에 닿으면 시간 구간을 분할하고, 더 나눌 수 없으면 누락된 페이지를 완료로 취급하지 않고 실패시킨다. 가져온 체결은 `(연결, 심볼, 거래소 체결 ID)`로 중복을 제거해 빠진 건만 보충한다. 89일보다 오래된 증분 구간은 기존 archive 경로를 사용하며, Binance REST의 과거 3개월 제한 밖 누락 체결을 이 대조로 복구할 수는 없다. `completedWindows=totalWindows`가 되어도 최근 체결 대조와 에피소드 재구성이 끝나기 전까지 동기화 `status`는 `RUNNING`이다.

체결의 심볼이 `market_symbol`에 등록되지 않았으면 해당 행은 저장하지 않고, 연결 ID·로그용으로 안전하게 변환한 심볼·건너뛴 행 수를 심볼별 경고 로그에 남긴다. 이 경고만으로 동기화가 실패하거나 누락분이 자동 복구되지는 않으므로, 발생 시 시장 심볼 등록 상태와 해당 거래 기간의 재수집 필요성을 확인해야 한다. API 자격 증명과 체결 식별자는 로그에 남기지 않는다.

실패한 최초 동기화 또는 백필을 다시 실행하면 새 window 묶음을 만들지 않고 현재 정책 범위를 완전히 덮는 가장 최근 `FAILED` job을 재개한다. `IMPORTED` window는 건너뛰고, `POLLING` window는 저장된 `downloadId`로 같은 archive를 다시 확인하며, 아직 요청하지 않은 `REQUESTED` window만 새 archive를 요청한다. `REQUESTING` 또는 `REQUEST_UNCERTAIN`은 Binance 월간 quota를 중복 소비할 수 있으므로 자동 재요청하지 않는다. Binance가 반환하는 다운로드 링크는 HTTPS Binance 도메인과 현재 확인된 전용 CloudFront 배포 호스트만 허용한다. CSV parser는 API식 camelCase header와 실제 download archive의 사람이 읽는 header/BOM/UTC 문자열 시각/asset이 붙은 금액 형식을 모두 처리한다.

유료·관리자의 6년 백필은 기존 보관 시작 이전의 부족한 기간만 요청한다. 모든 수집 구간은 최근 종료 시각부터 실행한다. Binance 체결·income archive는 각각 한 번에 최대 1년, UTC 월별 최대 5회 요청을 로컬에서 예약하므로 신규 6년 최초 동기화는 한 달에 완료할 수 없다. 로컬 한도에 도달하면 이미 가져온 연속 구간으로 에피소드를 재구성하고 현재 job을 `PARTIALLY_COMPLETED`로 종료한다. 미완료 구간만 별도 `BACKFILL/WAITING_QUOTA` job으로 복사하며 완료 구간, 다운로드 ID, 시도 이력, 월 사용량은 보존한다. 다음 UTC 월 1일부터 DB worker가 실행 가능한 대기 작업을 선점한다. 실행 시 DB 연결 행 잠금과 활성 작업 확인으로 한 계정의 최근 갱신/과거 수집 동시 실행과 여러 API 인스턴스의 중복 claim을 막는다. worker가 부족하면 DB 대기를 유지하며 메모리 대기열에 쌓지 않는다. API가 중지돼 있었다면 기동 후 기한이 지난 대기 작업을 다시 찾는다.

`POST /sync`는 이 과거 대기를 건드리지 않고 최근 체결·income·Wallet 이동을 별도 job으로 갱신한다. 최근 89일 이내의 증분은 REST를 사용하며 오래된 새 공백은 archive와 월 한도 대상이다. 과거 전용 job은 최근 REST 갱신을 수행하지 않고 과거 구간과 에피소드만 반영한다. 실패한 과거 job은 자동 무한 재시도하지 않으며 `POST /sync/history`로 재시도한다. 바이낸스 웹 다운로드 등 외부 사용량은 로컬에서 알 수 없다. 수집되지 않은 과거 구간이 추가되면 기존 에피소드·손익 집계가 재구성될 수 있다. `V50`은 기존 월 대기 job도 같은 부분완료/별도 과거 작업 구조로 전환하며 원본 거래와 월 사용량을 초기화하지 않는다.

## 거래일지 등급과 보존 정책

거래일지 등급은 검색 기능의 `AccountTier`와 독립적이다. 역할이 `ADMIN`이거나 현재 시각에 유효한 거래일지 `PAID` entitlement가 있으면 유료 정책을 적용하고, 그 외에는 무료 정책을 적용한다.

- `FREE`: UTC 기준 최근 3 calendar years, 체결 최대 50,000개, 금융 이벤트 최대 100,000개
- `PAID` 및 `ADMIN`: UTC 기준 최근 6 calendar years, 체결 최대 150,000개, 금융 이벤트 최대 300,000개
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

간편보기와 상세보기는 동일한 목록 API·페이지·필터를 사용한다. 간편보기는 `includePreview`를 생략하거나 `false`로 보내고, 캔들 카드가 있는 상세보기만 `includePreview=true`로 보낸다. 보기 전환 시 날짜·필터·페이지를 초기화할지는 프론트 상태 관리이며 간편보기에는 목록용 캔들 조회가 없다. 별도 간편보기 endpoint나 중복된 요약 DTO는 필요하지 않다.

간편보기 한 행은 `symbol`, `marketType`, `direction`(`LONG`/`SHORT` → 롱/숏), `status`와 `outcome`(진행중/이익/손실/본전), `openedAt → closedAt`, `averageEntryPrice → averageExitPrice`, `netPnl` + `pnlAsset`, `important`, `hidden`으로 구성할 수 있다. 헤지 여부를 나타내는 `positionSide`의 `BOTH`를 롱/숏 표시로 사용하지 않는다. 열린 episode는 `closedAt`, `averageExitPrice`, `outcome`이 `null`이며, `netPnl`이 있어도 최종 확정 손익으로 표시하지 않는다. 이미지처럼 종료·종료가·Net PnL 칸을 `-`로 보이는 것은 프론트 표시 규칙이다. 명목금액이 필요하면 `entryNotional`을 사용할 수 있지만 실제 투입금으로 표시하지 않는다.

- 새 프론트 계약은 1-based `page`와 `size`를 사용한다. `size` 기본값은 10이고 허용 범위는 1~100이다.
- 날짜를 보내지 않으면 로그인 사용자가 보유한 전체 에피소드를 조회한다.
- 특정 하루를 선택하면 프론트가 로컬 calendar day 시작을 `from`, 다음 날 시작을 exclusive `to`로 epoch milliseconds로 보낸다. 둘은 한 쌍이어야 하고 `from < to`, 최대 26시간이어야 한다.
- 날짜 필터는 에피소드의 최초 진입 시각인 `openedAt` 기준이다. 날짜를 바꾸면 `page=1`부터 다시 요청한다.
- 정렬은 `openedAt DESC, id DESC`다.
- `symbol`, `positionSide(BOTH|LONG|SHORT)`, `outcome(PROFIT|LOSS|BREAKEVEN)`, boolean `important`는 선택 필터다.
- `visibility`는 `VISIBLE | HIDDEN | ALL`이고 기본값은 `VISIBLE`이다. 따라서 기존 요청은 `hidden=false`만 반환한다. 숨김 목록은 `HIDDEN`, 숨김을 포함한 전체는 `ALL`을 사용한다.
- 모든 현재 episode의 `marketType`은 `USD_M_FUTURES`다. 현물 거래는 아직 이 거래일지의 수집 대상이 아니다. `entryNotional`은 누적 진입 수량 × 가중평균 진입가로 계산한 **포지션 명목 노출액**이다. 레버리지 사용 시 실제 투입금보다 클 수 있으므로 증거금이나 실제 투입금으로 표시하지 않는다. 금액 단위는 USD-M 심볼의 호가 자산(일반적으로 `pnlAsset`)이며, 진입가가 없으면 `null`이다.
- `leverage`와 `entryInitialMargin`은 각각 **진입 당시** 배율과 실제 초기 투입 증거금이다. 현재 과거 체결 동기화 데이터에는 이 두 값이 없으므로 정확한 값을 알 수 없으면 둘 다 `null`이다. 현재 계정의 레버리지로 과거 명목금액을 나눠 추정하지 않는다. 프론트는 `null`을 배율·투입금 숫자로 표시하지 않는다.
- 카드 캔들은 `includePreview=true`일 때만 조회한다. 기본값 `false`에서는 `preview=null`이며 기존 목록의 캔들 조회 비용이 없다. 상세 응답도 `preview=null`이다.
- 종료 episode의 `preview`는 최초 진입·최종 종료가 실제 저장된 최대 120봉 안에 함께 들어가고 두 시점 사이에 캔들 누락이 없는 가장 짧은 주기 `5m → 1h → 4h → 1d → 1w`를 선택한다. 저장된 캔들이 이를 충족하지 않으면 다음 주기로 내려가고 어느 주기도 충족하지 않으면 `null`이다. 열린 episode는 최근 `5m` 최대 120봉을 제공하며 최초 진입이 화면 밖이면 `entryMarker=null`, `exitMarker=null`이다. 캔들 자체가 없으면 `preview=null`이다. marker는 실제 최초 진입/최종 종료 fill의 시각·가격이며, 카드의 `averageEntryPrice`/`averageExitPrice`와 다를 수 있다.
- 응답의 모든 페이지 메타데이터는 non-null이다. `totalItems=0`이면 `totalPages=0`이고 `page=1` 빈 응답이 정상이다. `page > totalPages`도 안전한 빈 `items`를 반환한다.
- 서버는 같은 read-only repeatable-read transaction에서 동일한 사용자·날짜·필터로 count와 선택한 한 페이지의 `LIMIT/OFFSET`만 조회한다. 동기화 완료 후 다음 요청의 페이지 구성이 바뀔 수 있다.

```json
{
  "items": [{
    "id": 4102,
    "symbol": "BTCUSDT",
    "marketType": "USD_M_FUTURES",
    "positionSide": "BOTH",
    "direction": "LONG",
    "status": "CLOSED",
    "openedAt": "2026-09-18T03:10:02.123Z",
    "closedAt": "2026-09-18T05:24:41.991Z",
    "entryQuantity": 0.03,
    "entryNotional": 1803.0075,
    "leverage": null,
    "entryInitialMargin": null,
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
    "hidden": false,
    "preview": null
  }],
  "page": 1,
  "size": 10,
  "totalItems": 23,
  "totalPages": 3,
  "hasPrevious": false,
  "hasNext": true
}
```

배포 호환을 위해 `page`가 없는 기존 `from`/`to`/`limit`/`cursor` keyset 모드도 유지한다. Legacy 모드는 기존처럼 `from`/`to`가 필수이고, `important=true`로 정책 cutoff 이전을 조회할 때도 한 요청 범위는 현재 정책의 최대 보관 연수(FREE 3년, PAID/ADMIN 6년)다. cursor에는 `important`와 `visibility`가 함께 서명되므로 필터를 바꿔 재사용할 수 없다. 숫자 page 모드의 `important=true` 무날짜 요청은 장기 보존한 중요 episode 전체를 조회한다. 숫자 page 모드에서 `cursor`나 `limit`을 함께 보내면 `TRADING_INVALID_REQUEST`이며, `size`는 `page` 없이 사용할 수 없다. 숫자 page 모드의 `from`/`to` 한 쌍은 허용된다.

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

연간 잔디 UI는 `GET /episodes/calendar?year=2026&groupTimeZone=Asia/Seoul&symbol=&positionSide=&outcome=&important=&visibility=`를 사용한다. `year`는 필수(1970~9998)이며 나머지 필터는 목록과 같다. `visibility` 기본값은 `VISIBLE`이다. `days`는 해당 연도의 365/366개 local date를 오름차순으로 모두 반환하며 데이터가 없는 날은 `episodeCount=0`, `netPnlByAsset={}`다. 손익은 서로 다른 자산을 합산하지 않고 자산별로 제공한다. 정책 cutoff 이전의 일반 episode와 미래 날짜는 집계하지 않으며 `fromEpochMs`, `toEpochMs`가 `null`이다. `important=true`면 보존된 과거 중요 episode를 조회할 수 있다.

```json
{
  "year": 2026,
  "groupTimeZone": "Asia/Seoul",
  "days": [
    {"date": "2026-07-10", "fromEpochMs": 1783609200000, "toEpochMs": 1783695600000,
      "episodeCount": 2, "netPnlByAsset": {"USDT": -0.82}}
  ]
}
```

날짜를 누르면 같은 필터로 `GET /episodes?page=1&size=10&from={day.fromEpochMs}&to={day.toEpochMs}`를 호출한다. 현재 보기가 상세보기일 때만 `includePreview=true`를 덧붙인다. `to`는 exclusive이며 DST와 조회 당시 보존 정책 cutoff를 반영한 범위이므로 프론트가 날짜 경계를 다시 계산할 필요가 없다. 클릭 사이에 cutoff가 이동해 하루 범위의 일부만 정책 안에 남으면 목록 서버가 현재 cutoff로 시작을 다시 조정한다. 하루 전체가 정책 밖이면 기존 정책 범위 오류다. `fromEpochMs`/`toEpochMs`가 `null`인 날은 선택하지 않는다. 다른 영역에서 날짜 선택을 해제하고 `from`/`to` 없이 목록을 다시 요청하는 것은 프론트 상태 관리다.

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

`GET /summary/symbols`는 요청 파라미터 없이 **현재 보유한 전체 거래일지 데이터**에서 종료된 에피소드만 심볼·손익 자산별로 집계한다. 숨김·중요 상태와 무관하게 모두 포함하며 날짜 필터는 없다. `grossProfit`은 양수 `netPnl`의 합계, `grossLoss`는 음수 `netPnl` 절댓값의 합계, `netPnl`은 부호를 포함한 합계(`grossProfit - grossLoss`)다. `closedEpisodeCount`에는 본전 거래도 포함된다. 손익 자산이 다르면 같은 심볼이라도 별도 항목으로 내려오며 환산하지 않는다. `incompleteFinancialEpisodeCount`가 0보다 크면 다른 자산으로 낸 수수료가 해당 `netPnl`에 포함되지 않은 에피소드가 있다는 뜻이다. 동기화의 에피소드 재구성과 집계 갱신은 같은 트랜잭션에서 이루어지며, 조회는 이미 저장된 심볼별 합계만 읽는다. 기존 보유 에피소드도 DB 마이그레이션 때 집계된다. 종료 거래가 없으면 `items=[]`다.

```json
{
  "items": [{
    "symbol": "BTCUSDT",
    "pnlAsset": "USDT",
    "closedEpisodeCount": 3,
    "grossProfit": 13,
    "grossLoss": 4,
    "netPnl": 9,
    "incompleteFinancialEpisodeCount": 0
  }]
}
```

`GET /summary?from={epochMs}&to={epochMs}`는 실현손익, 수수료, 펀딩, 양수/음수 futures wallet transfer, 순변화와 일별 누적 시계열을 반환한다. `GET /summary`처럼 날짜 둘 다 생략하면 현재 계정 정책의 보관 시작 시각(FREE 3년, PAID/ADMIN 6년 전)부터 요청 시각까지 전체를 조회한다. 이는 **현재 보관된 데이터 전체에 대한 조회**이며, 아직 동기화되지 않은 과거 구간까지 수집한다는 뜻은 아니다. 날짜를 지정할 때는 둘 다 필수이고 `from` 포함, `to` 미포함, `from < to`, 현재 정책의 최대 보관 연수를 적용한다. 한쪽 날짜만 보내면 `TRADING_INVALID_REQUEST`다. 체결 손익·수수료는 fill의 `executedAt`, 펀딩과 futures wallet transfer는 원장 이벤트의 `occurredAt`이 기간에 속하는지를 기준으로 집계한다.

`deposits`와 `withdrawals`는 각 futures wallet transfer의 부호를 **개별 건마다 먼저 구분**한 총액이다. 같은 날 +500과 -300이 있으면 입금 500, 출금 300, 순변화 +200이지 입금 200·출금 0이 아니다. `cumulative`는 차트용 **일별 요약**이며 개별 자금 이동 목록이 아니다.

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

`GET /ledger?page=1&size=10&eventType=FUTURES_WALLET_TRANSFER`는 전체 보유 원장을 기본으로 숫자 페이지 조회한다. **자금 이동 표에는 이 endpoint의 `items`를 사용한다. 같은 날 발생한 입금과 출금도 상계하거나 합치지 않고 각각 독립 항목으로 반환한다.** 선택한 하루의 `from`/`to` 규칙과 페이지 메타데이터, legacy 호환 정책은 에피소드 목록과 같고 기간 기준은 `occurredAt`이다. 정렬은 `occurredAt DESC, id DESC`이며 `eventType`은 `FUNDING_FEE | FUTURES_WALLET_TRANSFER | OTHER`다. `FUTURES_WALLET_TRANSFER`를 온체인 입출금 UI와 합치면 안 된다.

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
  }, {
    "id": 80,
    "transactionId": 99122,
    "eventType": "FUTURES_WALLET_TRANSFER",
    "incomeType": "TRANSFER",
    "asset": "USDT",
    "symbol": null,
    "amount": -300,
    "occurredAtEpochMs": 1789691401123,
    "occurredAt": "2026-09-18T03:10:01.123Z"
  }],
  "page": 1,
  "size": 10,
  "totalItems": 2,
  "totalPages": 1,
  "hasPrevious": false,
  "hasNext": false
}
```

`GET /wallet-transactions?page=1&size=10&from=&to=&direction=`는 실제 Binance crypto 입출금을 숫자 페이지로 조회한다. `direction`은 `DEPOSIT | WITHDRAWAL`이며 정렬과 날짜 범위 규칙은 원장 페이지와 같다. 응답 항목은 `id`, `direction`, `recordId`, `asset`, `amount`, nullable `withdrawalFee`, `network`, `statusOriginal`, `statusNormalized`, nullable `txId`, `occurredAt`, nullable `completedAt`이다. 주소와 address tag는 저장·응답·로그에 포함하지 않는다. 이 endpoint의 실제 입출금과 `/ledger`의 `FUTURES_WALLET_TRANSFER`는 서로 다른 개념이다.

오류 형식은 `{"code":"...","message":"...","details":{}}`다. 보존 범위 이전을 요청하면 `TRADING_JOURNAL_POLICY_RANGE_EXCEEDED`와 함께 `journalTier`, `historyYears`, `maxFills`, `maxLedgerEvents`, `earliestAllowedAt`을 반환한다. 연결 충돌은 `TRADING_BINANCE_ACCOUNT_ALREADY_CONNECTED`(409), 기존 연결 식별 불가는 `TRADING_BINANCE_ACCOUNT_VERIFICATION_UNAVAILABLE`(503)다. 그 밖의 주요 코드는 `TRADING_CONNECTION_NOT_FOUND`, `TRADING_CONNECTION_NOT_ACTIVE`, `TRADING_ENCRYPTION_KEY_UNAVAILABLE`, `TRADING_CREDENTIAL_DECRYPTION_FAILED`, `BINANCE_CREDENTIAL_VALIDATION_FAILED`, `TRADING_INVALID_REQUEST`, `TRADING_INVALID_CURSOR`, `TRADING_SYNC_NOT_FOUND`, `TRADING_EPISODE_NOT_FOUND`다.
