# API 다중 인스턴스 런타임

## 목적

블루/그린 API 인스턴스가 동시에 실행되는 구간에 세션, 정기 작업, 검색 SSE 알림이 서로 다른
인스턴스에서도 일관되게 동작하기 위한 현재 런타임 계약이다.

## Redis 역할

Redis는 서로 다른 장애·메모리 정책을 갖는 두 인스턴스로 분리한다.

- session-event Redis
  - Spring Session 기반 HTTP 세션 공유
  - 차트 검색 SSE 이벤트의 인스턴스 간 Pub/Sub 전달
  - 계정당 전체 API 합산 SSE 연결 4개를 관리하는 만료 가능한 연결 점유 정보
  - 같은 outbound IP를 사용하는 API·batch의 Binance 요청 가중치 예약·사용량 관측·cooldown 공유
- search-idempotency Redis
  - 검색 서버 단계별 중복 실행 잠금과 진행 상태
  - timeout·재호출 시 재사용할 완료 응답 TTL cache
  - OpenAI 경로의 동시 실행과 기술적 재호출 중복 억제

세션 데이터는 `SESSION_REDIS_NAMESPACE` 아래에 저장한다. 검색 이벤트는
`CHART_SEARCH_STREAM_REDIS_CHANNEL` 채널로 발행한다. Pub/Sub 이벤트는 영속 상태가 아니며
PostgreSQL의 검색 요청 상태가 원본이다.

검색 idempotency Redis에는 검색 실행 대기열이나 최종 사용자 상태를 저장하지 않는다. 검색 요청,
단계별 체크포인트와 최종 상태의 원본은 PostgreSQL이고, 실제 실행 대기열은 현재 API 인스턴스의
JVM `TaskExecutor`다. 다른 인스턴스가 DB에서 작업을 claim해 이어받는 worker 구조는 아직 없다.
Redis에는 실행 중 상태와 최근 완료 응답만 TTL과 함께 보관한다. idempotency 저장소에 접근할 수
없을 때 검색 서버는 중복 실행을 허용하지 않고 retryable 503으로 실패하는 fail-closed 정책을
사용한다.

이 정책은 같은 단계의 동시 호출과 timeout 뒤 기술적 재호출을 억제한다. OpenAI 호출 직후 Python
프로세스가 종료되어 Redis 완료 기록을 남기지 못한 극단적인 구간의 exactly-once까지 보장하지는
않는다.

로컬 Redis 실행:

```powershell
docker compose -f compose.local.yaml up -d redis redis-search-idempotency
docker compose -f compose.local.yaml ps
```

로컬 Compose는 두 Redis 포트를 `127.0.0.1`에만 공개하고 AOF와 서로 다른 Docker named
volume을 사용한다.

| 역할 | 로컬 주소 | 기본 maxmemory |
|---|---|---:|
| Spring Session·SSE Pub/Sub | `127.0.0.1:6379` | 2GB |
| 검색 idempotency | `127.0.0.1:6380` | 4GB |

두 인스턴스 모두 `noeviction`으로 두어 메모리 부족 시 기존 세션이나 idempotency 응답을 임의로
제거하지 않는다. 용량 부족은 해당 쓰기를 명시적으로 실패시키며, 검색 idempotency 쓰기 실패는
검색 서버의 fail-closed 503으로 처리한다.

Spring에는 session-event Redis의 `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD`,
`REDIS_DATABASE`를 주입한다. 검색 서버에는 별도의 search-idempotency Redis 접속 설정을
주입한다. Redis 논리 DB 번호만 분리하는 것은 메모리·eviction·프로세스 장애를 격리하지 못하므로
두 역할은 별도 Redis 프로세스로 운영한다.

## 정기 작업 락

API의 다음 정기 작업은 PostgreSQL `shedlock` 테이블을 공유한다.

| 작업 | 실행 주기 | 락 이름 |
|---|---:|---|
| 검색 lease 복구 및 분석 이미지 정리 | 1분 | `weasel:api:chart-search-recovery` |
| 실패한 커뮤니티 파일 삭제 재시도 | 1분 | `weasel:api:community-attachment-deletion-retry` |
| 24시간 이상 미사용 커뮤니티 첨부 정리 | 매일 04:00 KST | `weasel:api:community-unused-attachment-cleanup` |

ShedLock은 DB 시간으로 lease를 관리한다. Binance 일일 배치가 사용하는 PostgreSQL session
advisory lock과 목적은 같지만 구현과 락 저장 방식은 다르다. Binance 락은 전용 JDBC 연결이
유지되는 동안 advisory lock을 소유하고, API 정기 작업은 `shedlock.lock_until` lease를 사용한다.

SSE heartbeat는 각 API 인스턴스가 자신이 보유한 연결에 보내야 하므로 분산 락 대상이 아니다.

## 커뮤니티 파일 삭제 정책

`community_attachment_deletion_task`가 파일 삭제 작업 큐다. 파일 삭제는 DB 커밋 직후 즉시
시도한다. 실패하면 1분 간격으로 두 번 더 시도한다. 최초 시도를 포함해 총 세 번 실패하면
`DEAD` 상태로 전환하고 자동 재시도하지 않는다. 오류와 storage key는 운영 확인을 위해 DB에
남긴다.

미사용 첨부 정리는 게시글에 연결되지 않은 상태로 24시간이 지난 첨부를 매일 04:00 KST에
최대 500개씩 처리한다.

## SSE 인스턴스 전환

각 API 인스턴스는 자신에게 연결된 `SseEmitter`만 JVM 메모리에 보관한다. 검색 상태 변경은
트랜잭션 커밋 후 Redis Pub/Sub으로 전달되고, 모든 API 인스턴스가 수신한 뒤 자신이 보유한
연결에만 전송한다.

연결 직후 서버는 `connected`, `snapshot` 순서로 이벤트를 보낸다. `snapshot`은 PostgreSQL의
최신 상태 최대 50개를 포함한다. Redis 알림 유실이나 배포 재연결은 snapshot과 요청별 상태
조회 API로 복구한다.

서버는 15초마다 comment heartbeat를 보내고 종료 시 `server-restarting` 이벤트를 보낸 뒤
연결을 완료한다. 프론트는 EventSource 자동 재연결을 유지해야 한다.

## SSE 연결 수와 재연결 소유권

SSE는 `USER`와 `ADMIN` 모두 계정당 전체 API 인스턴스 합산 4개의 유효한 구독을 허용한다.
검색 작업의 계정당 동시 실행 2개 및 USER의 최근 60분 검색 20회와는 별개다.
session-event Redis의 `CHART_SEARCH_STREAM_CONNECTION_NAMESPACE:{userId}` hash에 구독 ID별
소유 토큰과 만료 시각을 보관한다. 검색 idempotency Redis는 사용하지 않는다.

Lua 스크립트에서 Redis 시각을 기준으로 만료 항목 정리·한도 검사·점유를 원자적으로 수행한다.
기본 lease는 60초이며 정상 heartbeat(기본 15초)와 상태 이벤트 전송 전에 현재 소유권을 확인하고 갱신한다.
끊긴 연결의 완료·timeout·error·전송 실패, 초기 snapshot 실패, 정상 서버 종료 시 점유를 반납한다.
비정상 서버 종료로 반납하지 못한 점유는 마지막 갱신부터 60초 후 만료된다. 다른 연결이 살아 있어
hash 키가 유지되더라도 항목별 만료를 검사하므로 고아 점유가 계속 남지 않는다.

서버가 발급한 `sse:<UUID>` 이벤트 ID를 `connected`, `snapshot`, `chart-search`,
`server-restarting` 이벤트에 유지한다. 네이티브 `EventSource`는 자동 재연결 시 이 값을
`Last-Event-ID`로 전달한다. 같은 계정의 같은 구독은 한도가 찬 상태에서도 새 소유 토큰으로 인계한다.
이전 소유자의 늦은 release나 heartbeat는 새 점유를 삭제하거나 갱신하지 못한다.
같은 인스턴스의 이전 연결은 인계 후 닫고, 다른 인스턴스의 이전 연결은 다음 전송 또는 heartbeat에서
소유권 상실을 확인하고 닫는다. 따라서 4개는 유효한 구독 소유권 한도이며 전환 직후 이전 HTTP 연결이
정리될 때까지 물리적 연결이 잠시 겹칠 수 있다.

`Last-Event-ID`는 이벤트 재생 위치가 아니라 재연결 구독 식별자로 사용한다. 최신 상태 복원은
기존대로 DB snapshot을 사용한다. 이전 버전의 이벤트 ID, 식별자가 없는 최초 연결 또는 새
`EventSource` 객체는 신규 구독으로 취급한다. 페이지 새로고침은 이전 객체의 ID를 승계하지 않는다.

5번째 신규 연결에는 JSON `429 ACCOUNT_SSE_CONNECTION_LIMIT_EXCEEDED`와
`Retry-After`를 반환한다. 대기 시간은 현재 점유의 가장 가까운 만료 시점까지의 초로,
살아 있는 연결이 갱신되면 그 시점에도 자리가 없을 수 있다.
Redis 오류 시 신규 SSE는 `503 SSE_CONNECTION_REGISTRY_UNAVAILABLE`로 거절하며
소유권 갱신에 실패한 기존 연결은 닫는다. Redis 장애가 연결 한도 해제로 이어지지 않게 한다.
종료 중이거나 연결 초기화 시 소유권을 잃은 경우에는 `503 SSE_CONNECTION_UNAVAILABLE`을 사용한다.
검색 요청·상태 DB와 Redis 세션·Pub/Sub의 기존 장애 영향은 별도로 유지된다.

운영 기본값:

| 환경변수 | 기본값 |
|---|---|
| `CHART_SEARCH_STREAM_MAX_CONNECTIONS_PER_USER` | `4` |
| `CHART_SEARCH_STREAM_CONNECTION_LEASE_MILLIS` | `60000` |
| `CHART_SEARCH_STREAM_CONNECTION_NAMESPACE` | `weasel:chart-search:connections` |
| `CHART_SEARCH_STREAM_HEARTBEAT_INTERVAL_MILLIS` | `15000` |

Blue와 Green은 같은 Redis DB·namespace·한도를 사용한다. heartbeat 주기는 양수이고 lease보다
짧아야 한다. namespace 변경이나 Redis 데이터 유실 시 기존 연결은 다음 갱신에서 닫히고 새 연결이
점유를 다시 획득한다. 배포 중 한도나 namespace를 다르게 주입하지 않는다.
Nginx는 `Last-Event-ID`를 API까지 전달하고 SSE 버퍼링·타임아웃·종료 대기를 이 계약과 맞춘다.

이 연결 인계는 검색 실행 작업을 다른 API로 이전하지 않는다. 종료 대기 중 완료하지 못한 작업은
기존 실행 lease 복구 정책에 따라 실패 처리될 수 있다.

## Health 계약

매매일지의 IP 한도 대기는 `WAITING_RATE_LIMIT`와 재개 시각을 PostgreSQL에 기록한다.
각 API가 due 작업을 executor에 제출하고 실제 worker 실행 시 조건부 DB UPDATE로 한 인스턴스만
claim한다. executor 제출 전에는 DB 대기 상태를 없애지 않는다. 일반 QUEUED/RUNNING 작업의
프로세스 강제 종료 복구까지 추가한 것은 아니다. batch도 API와 동일한 Redis/group 설정을
사용해야 한다. 설정·장애 경계는 [Binance 요청 가중치 제한](../trading-journal/request-weight_ko.md)을 따른다.

- `/actuator/health/liveness`: JVM 생존 상태
- `/actuator/health/readiness`: 트래픽 수신 가능 상태와 PostgreSQL, Redis, 디스크 상태

배포 자동화는 green readiness가 `UP`일 때만 신규 트래픽을 전환한다. Nginx와 실제 blue/green
전환 스크립트는 API 컨테이너 구성이 추가된 뒤 이 계약을 사용한다.

## 모니터링 식별

중앙 수집기는 실행 중인 blue/green을 서로 다른 `instance`로 직접 수집한다. 서비스는 `weasel-api`,
환경은 `MONITORING_ENVIRONMENT`와 일치시키고 `deployment_slot`을 붙인다. JSON 로그에는
`MONITORING_INSTANCE`와 `DEPLOYMENT_SLOT`을 주입한다. 인스턴스별 알림과 대상 제거 절차는
[운영 모니터링 연동 계약](PRODUCTION_MONITORING_ko.md)을 따른다.
