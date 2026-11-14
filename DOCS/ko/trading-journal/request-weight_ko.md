# Binance 공용 요청 가중치 제한

## 적용 범위

매매일지의 USD-M 계정 확인·계정 식별·아카이브 생성/폴링·최근 체결/주문/원장 조회, Wallet 권한 확인·입출금 조회, 배치의 선물/현물 `exchangeInfo`는 `weasel-core`의 공용 제한기를 사용한다. 프론트 상태 폴링은 로컬 DB 조회이므로 Binance 가중치를 소모하지 않는다. CloudFront 다운로드와 `data.binance.vision` 공개 데이터 파일은 REST 가중치 예산에 넣지 않는다. 아직 병합되지 않은 별도 현물 거래 수집 기능에는 해당 API 경로를 등록·연결해야 한다.

한 공인 outbound IP를 사용하는 모든 API·배치 인스턴스는 같은 Redis 서버·논리 DB·`BINANCE_RATE_LIMIT_EGRESS_GROUP`·예산·lease 설정을 사용해야 한다. IP 자동 탐지는 하지 않는다. Blue/Green도 같은 그룹을 유지한다. 다른 IP에는 다른 그룹을 준다. 미등록 REST 경로는 비용을 0으로 가정하지 않고 거절한다.

## 처리 방식

1. HTTP 전송 전에 Redis Lua가 `TIME` 기준으로 만료 항목 정리·사용량 검사·가중치 예약을 원자적으로 수행한다. 다른 프로세스도 같은 예산을 소비한다.
2. 기본 USD-M 예산은 rolling 60초에 2,160이다. 문서상 2,400보다 10% 낮고, Binance 고정 분 경계보다 보수적이다. 동시에 가중치 1,000짜리 요청 두 개는 가능하지만 세 번째는 기다린다. 5~30짜리 요청은 남은 예산에 들어가면 실행된다. 스레드 개수가 늘어도 예산은 늘지 않는다.
3. 모든 HTTP 응답의 사용량 헤더를 읽는다. 헤더값에 아직 응답을 받지 못한 다른 요청의 예약을 더하고, 그 관측 이후의 신규 예약도 추가해 사용량 상한을 유지한다. 낮은/늦은 응답이 기존 높은 관측을 덮어쓰지 않는다. 이 중복 포함은 안전을 위한 과대계산일 수 있으므로 최대 처리량을 보장하지 않는다.
4. 정상/오류 응답을 받은 요청과 헤더 관측은 수신 후 60초 유지한다. 응답 유실·timeout·프로세스 중단의 예약은 기본 최대 120초 유지한다. timeout을 이유로 환불하지 않는다. 월 quota 확인 등 **HTTP를 보내기 전** 로컬 실패만 예약을 취소한다. API HTTP timeout은 request lease보다 짧아야 한다.
5. 429/418이면 공유 cooldown을 설정한다. `Retry-After`의 초 또는 HTTP 날짜를 사용하고, 누락/잘못된 값은 429에서 60초, 418에서 문서상 최대 ban 기간 3일을 기다린다. 다른 endpoint와 다른 인스턴스도 대기한다. 기존 in-flight 요청을 취소하는 기능은 아니다.
6. Redis에 접근할 수 없거나 인스턴스 간 정책이 다르면 신규 전송을 허용하지 않는다. private JVM 카운터로 우회하지 않는다.

## 서로 다른 Binance 제한

| 요청 | 요청당 비용 | 공유 예산/60초 |
|---|---:|---:|
| USD-M 체결·income archive 생성 | 각각 1,000 | 같은 futures 예산 2,160 |
| archive 상태/링크 조회 | 10 | 같은 futures 예산 |
| 계정·잔고·userTrades·allOrders | 5 | 같은 futures 예산 |
| income REST | 30 | 같은 futures 예산 |
| futures exchangeInfo | 1 | 같은 futures 예산 |
| spot exchangeInfo | 20 | spot 예산 5,400 |
| SAPI 권한·입금 조회 | 각각 1 | endpoint별 IP 예산 10,800 |
| SAPI 출금 이력 | 18,000 | 모든 계정을 합친 보수적인 예산 162,000 |

SAPI는 IP endpoint당 12,000/분, UID endpoint당 180,000/분으로 별도 제한이다. 출금 이력은 UID별로 분리하지 않고 해당 IP 그룹의 **모든 계정을 합쳐 9요청/rolling 60초 이하**로 제한한다. 이는 다른 API key로 같은 UID를 부르는 상황에도 이 서비스 내부 사용량이 한도를 넘지 않게 하는 보수적인 선택이며, 사용자별 최대 처리량은 낮아진다. 10요청/초 제한도 이 정책에서는 넘지 않는다. UID 헤더를 futures 사용량에 합산하지 않는다.

월별 5회 archive 생성 한도는 연결/종류별 DB 사용 이력으로 별도 처리한다. IP 예약이 거절되면 월 이력을 만들지 않는다. HTTP 429/418로 명확히 거절된 생성 요청만 해당 로컬 월 예약을 취소한다. 생성 요청을 보냈으나 timeout이나 응답 이후 Redis 장애로 결과를 알 수 없으면 `REQUEST_UNCERTAIN`을 유지하고 자동 중복 생성하지 않는다. 이때 월 예약도 유지한다. Binance 웹 등 외부 archive 사용량은 알 수 없다.

## 동기화 재개와 프론트

동기화 요청은 작업과 수집 구간을 하나의 DB 트랜잭션으로 등록한다. API 인스턴스당 worker는 1개이며 메모리 대기열은 없다. 기본 1초 간격으로 실행 가능한 `QUEUED`, 기한이 지난 `WAITING_RATE_LIMIT/WAITING_QUOTA`, lease가 만료된 `RUNNING`을 DB에서 하나만 선점한다. 연결·작업 행의 `FOR UPDATE SKIP LOCKED`와 연결별 활성 작업 unique 제약으로 중복 실행을 막는다. 작업을 미리 선점해 메모리에 쌓지 않는다.

실행 중 IP 예산/cooldown/Redis 장애를 만나면 `WAITING_RATE_LIMIT`와 `retryAt`을 DB에 남기고 worker를 반환한다. 실행 공간을 기다리는 일반 작업은 `QUEUED`를 유지하며 rate limit 대기로 위장하지 않는다. `WAITING_RATE_LIMIT`도 연결별 활성 작업 unique 제약에 포함된다.

동일 sync ID·고정된 수집 기준 시각·기존 window를 재사용한다. `IMPORTED`는 건너뛰고 `POLLING`은 기존 download ID를 사용한다. 완료된 REST history 페이지는 `trading_sync_http_checkpoint`에 parsing 필드만 임시 저장한다. 요청 hash에는 timestamp/signature/자격 증명을 넣지 않고 Wallet 주소/tag는 저장하지 않는다. 중단된 페이지 루프를 재개할 때 완료 페이지는 DB에서 읽으므로 첫 페이지 재요청으로 예산을 반복 소비하지 않는다. 권한 확인, archive 생성/상태는 캐시하지 않는다.

체크포인트는 완료·월 quota 대기·연결 해제 시 정리하며 실패 작업의 것은 재시도용으로 유지한다. terminal/quota 상태의 7일 지난 항목은 시간별 정리한다. 레코드 접근 권한과 백업 보호는 일반 매매일지 DB 데이터와 동일하게 관리한다. 완전히 종료되지 않은 조회에 대한 임시 데이터가 DB 공간을 추가 사용한다.

작업 소유자·실행 token·lease·수집 기준 시각은 DB에 저장한다. 기본 lease는 120초이며 각 외부 요청 전과 데이터 저장 시 갱신한다. 저장·체크포인트·일지 재구성은 실행 token과 미만료 lease를 확인하고 작업 행 잠금을 같은 트랜잭션 안에서 유지한다. 장시간 DB 재구성은 잠금 해제 직전에 lease를 다시 갱신한다. 소유권 확인에 실패한 worker는 추가 호출을 중단하며, 이전 token의 DB 결과 저장은 거절한다. 권한·연결 상태는 재개 시 다시 검사한다. 프론트 계약은 [frontend API](frontend-api_ko.md)를 따른다.

종료 신호로 Spring context가 닫히면 해당 인스턴스는 즉시 draining 상태가 되어 신규 선점을 중단한다. 진행 중 HTTP 응답과 체크포인트 저장은 허용하고 다음 외부 요청 전에 작업을 반환한다. 정상 반환은 같은 작업을 즉시 재개 가능하게 하고, 강제 종료는 lease 만료 후 다른 worker가 재선점한다. 실행 인프라 오류는 10초 후 재시도로 돌려 다른 대기 작업을 막지 않는다. 종료 중 연결/동기화 접수는 `503 TRADING_SYNC_WORKER_DRAINING`이다. 트래픽 전환 자체는 draining 신호가 아니며 종료 신호 전의 Blue/Green은 공용 DB와 Redis 예산으로 함께 실행할 수 있다.

Archive가 아직 준비되지 않았으면 기존 download ID와 누적 확인 횟수를 유지하고 `QUEUED/available_at`에 다음 확인 시각을 남겨 worker를 반환한다. 기본 확인 간격은 10초, 최대 확인 횟수는 자동 재개를 합쳐 60회다. 사용자가 실패 작업을 명시적으로 재시도하면 확인 횟수를 초기화한다. 원본 조회는 재실행될 수 있으며 중복 방지와 체크포인트로 안전하게 반영한다. 외부 archive 생성 결과가 불명확한 `REQUESTING/REQUEST_UNCERTAIN`은 자동 재생성하지 않는다. 정확히 한 번의 외부 요청을 보장하는 구조는 아니다.

월간 archive 한도는 IP 한도와 별개다. 현재 실행은 `PARTIALLY_COMPLETED`로 종료하고 미완료 구간만 별도 `BACKFILL/WAITING_QUOTA` job에 남긴다. `archive_retry_at` 이후 공용 worker가 선점하며, 사용자 `POST /sync`는 이 월 대기를 재개하지 않고 최근 내역을 갱신한다. 최근 작업이 활성 상태이면 같은 연결의 월간 대기 작업은 선점하지 않는다.

첫 V51 적용에서 구 worker 종료가 필요한 조건은 기존 매매일지 작업이 남아 있는 경우다. 구 worker는 실행 소유권을 검사하지 않으므로 동기화 접수를 차단하고 모든 구 worker를 종료한 뒤 V51을 적용한다. 사용자와 기존 작업이 없고 구·신 버전이 함께 살아 있는 동안 동기화 요청도 발생하지 않는 환경에서는 기존 Blue/Green 절차로 배포할 수 있으며, 구 인스턴스를 먼저 종료할 필요가 없다. 사용자 유무와 별개로 테스트용 작업도 확인한다.

V51은 기존 `RUNNING`을 `QUEUED`로 돌리며 window·download ID·quota 이력·HTTP 체크포인트를 보존한다. 구 작업에서 별도 기준 시각이 없으면 요청 종료 시각을 사용한다. 구 등록 과정이 작업 행 저장 직후 중단돼 window가 없으면 저장된 요청 범위에서 복원한다. 기존 작업이 남아 있다면 Green의 자동 Flyway 실행보다 구 worker 종료가 먼저여야 한다. 이후 같은 작업 계약을 사용하는 버전 간에는 Blue/Green 인계가 가능하다. 향후 상태·스키마 변경도 구·신 버전 호환성을 별도로 확인한다.

## 배포 설정과 운영

| 환경변수 | 기본값 | 용도 |
|---|---|---|
| `BINANCE_RATE_LIMIT_EGRESS_GROUP` | `default` | 동일 공인 IP 그룹 식별자(문자·숫자·`_`·`-`) |
| `BINANCE_FUTURES_WEIGHT_BUDGET` | `2160` | 1,000~2,400; 모든 인스턴스 동일 |
| `BINANCE_SPOT_WEIGHT_BUDGET` | `5400` | 20~6,000; 모든 인스턴스 동일 |
| `BINANCE_REQUEST_WEIGHT_LEASE` | `60s` | 30초~5분, HTTP timeout보다 크게 설정 |
| `TRADING_JOURNAL_WORKER_POLL_INTERVAL` | `1000` | DB 선점 검사 간격(ms) |
| `TRADING_JOURNAL_EXECUTION_LEASE` | `120s` | 작업 소유권; HTTP timeout + 5초보다 길게 설정 |
| `TRADING_JOURNAL_SHUTDOWN_AWAIT_SECONDS` | `25` | 실행기 종료 대기(초); 실제 종료 유예를 함께 확보 |
| `TRADING_JOURNAL_ARCHIVE_POLL_INTERVAL` | `10s` | Archive 다음 확인까지 대기 |
| `TRADING_JOURNAL_ARCHIVE_POLL_ATTEMPTS` | `60` | 재개를 합친 archive 최대 확인 횟수 |
| `REDIS_HOST/PORT/PASSWORD/DATABASE` | 기존 Redis 설정 | API·batch 모두 동일한 session-event Redis |

API와 batch 모두 `REDIS_SSL_ENABLED`, connection/command timeout 설정을 지원한다. batch에도 Redis 연결 설정을 전달해야 한다. Redis Lua 키는 `weasel:binance:{egressGroup}:...`로 Cluster hash slot을 공유한다. Redis는 기존 AOF·noeviction 정책을 유지하고 제한기 namespace/counter/cooldown을 임의로 지우지 않는다. 데이터 유실/그룹 교체는 최근 사용량과 ban 기록을 잃으므로 운영자가 기존 요청 및 ban 종료를 확인한 뒤 재개해야 한다. 새 API 시작 시 Spring Flyway가 미적용 migration을 V51까지 적용하며, 첫 전환은 위 조건을 따른다. 적용 성공과 readiness를 확인한 뒤 트래픽을 전환한다. 상세 주입·전환 절차는 [중앙 자동배포 연동](../deploy/CENTRAL_DEPLOYMENT_ko.md#매매일지-binance-제한기-배포)을 따른다.

성공/오류 HTTP 로그는 endpoint 경로, scope, 상태, 명세 비용, 관측 사용량, 예약 사용량 상한을 기록한다. 대기 로그에는 retryAt이 추가된다. API key/secret, 서명 URL, CSV URL/본문은 기록하지 않는다. 과거 헤더를 수집하지 않은 로그에서 실제 사용량을 복원할 수는 없다.

제한기는 모든 Binance 제한을 완벽히 추정하거나 429를 0건으로 보장하지 않는다. 같은 IP의 다른 서비스/수동 요청은 헤더를 받기 전까지 알 수 없고, Binance 정책 변경·다른 시간 구간 제한·WAF도 별도다. 실제 제한은 `exchangeInfo.rateLimits`와 최신 공식 문서로 운영자가 확인하며 자동 갱신하지 않는다. 같은 IP의 다른 클라이언트도 이 공용 gate를 사용해야 예방 효과가 완전해진다. Redis 전체 페이지 스캔은 현재 적용 endpoint의 분당 제한 범위에 한정되며 처리량 증가 시 Redis 지연을 모니터링한다.

## 근거

- [USD-M general info](https://developers.binance.com/en/docs/products/derivatives-trading-usds-futures/general-info): IP 사용량 헤더, 429/418, 동적 rateLimits
- [USD-M account](https://developers.binance.com/en/docs/catalog/core-trading-derivatives-trading-usd-s-m-futures/api/rest-api/account): archive·income·계정 비용
- [USD-M trade](https://developers.binance.com/en/docs/catalog/core-trading-derivatives-trading-usd-s-m-futures/api/rest-api/trade): userTrades·allOrders 비용
- [USD-M market data](https://developers.binance.com/en/docs/catalog/core-trading-derivatives-trading-usd-s-m-futures/api/rest-api/market-data): exchangeInfo 비용·REQUEST_WEIGHT 2,400/분 예시
- [Wallet general info](https://developers.binance.com/en/docs/products/wallet/general-info): SAPI endpoint별 IP/UID 예산과 헤더, Retry-After
- [Wallet capital](https://developers.binance.com/en/docs/catalog/core-trading-wallet/api/rest-api/capital): 입출금 비용
