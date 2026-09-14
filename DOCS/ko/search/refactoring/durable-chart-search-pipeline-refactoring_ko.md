# 차트 검색 멱등성 및 다중 인스턴스 실행 정책

## 목적

progressive 차트 검색의 두 검색 서버 호출을 기술적으로 재호출하더라도 OpenAI 분석과 검색 연산이 불필요하게 중복되지 않도록 한다. 동시에 현재 검색 시간이 짧다는 전제에 맞춰 API 프로세스가 종료된 작업을 다른 인스턴스가 자동 인계하는 DB worker 구조는 도입하지 않는다.

현재 확정된 책임은 다음과 같다.

- Spring API: 사용자 요청 상태, progressive 체크포인트, 실행 lease, SSE 상태를 PostgreSQL에 저장한다.
- Python 검색 서버: 단계별 `Idempotency-Key`와 search-idempotency Redis로 중복 실행을 차단하고 완료 응답을 재사용한다.
- API 프로세스가 비정상 종료된 검색: 다른 API가 이어서 실행하지 않고 기존 lease 만료 복구가 `FAILED`로 종료한다.
- 계획된 블루/그린 전환: 짧은 graceful drain을 적용하되 무기한 대기하지 않는다. 제한 시간 안에 끝나지 않은 검색은 실패하고 사용자가 다시 요청한다.

## 현재 실행 구조

```text
사용자 검색 요청
  -> PostgreSQL에 chart_search_request 생성 및 실행 owner/lease 예약
  -> transaction commit 후 현재 API의 TaskExecutor에 등록
  -> /input-pattern 호출
       Idempotency-Key: chart-search:{requestId}:input-pattern
  -> input_pattern + search_context + effective options/hash 저장
  -> /results 호출
       Idempotency-Key: chart-search:{requestId}:results
       저장한 effective options를 그대로 전달
  -> result_set 저장 및 SUCCEEDED 전환
```

DB에 요청과 체크포인트는 남지만 실제 실행 대기열은 현재 API 프로세스의 `TaskExecutor`다. PostgreSQL 작업 claim worker 또는 별도 검색 worker 모듈은 현재 구조에 포함하지 않는다.

`/input-pattern`의 HTTP 200 `needs_clarification` / `image_replacement_required` 응답은 정상적인 재첨부 요청이다. 체크포인트·`/results`·검색 재시도 없이 `NEEDS_INPUT` / `IMAGE_REPLACEMENT_REQUIRED`로 종료하고 lease를 해제한다. DB commit 이후 기존 Redis Pub/Sub으로 재첨부 상태를 전달한다. 이미지 정리 실패는 검색 재시도와 분리해 처리하며 상세 정책은 [이미지 입력 정책](../../image/image-input-policy_ko.md)을 따른다.

## PostgreSQL 체크포인트

`chart_search_request`는 `/input-pattern` 성공 후 다음 값을 저장한다.

- `input_pattern_json`
- `search_context_json`
- `effective_search_options_json`
- `effective_search_options_hash`

`effective_search_options_json`은 사용자가 보낸 원본 설정이 아니라 Python이 실제 보정하여 적용한 옵션이다. `/results.search_options`에는 이 값을 그대로 사용한다. 원본 사용자 설정인 `search_settings_json`은 덮어쓰지 않는다.

Python V2 rollout이 아직 비활성화되어 effective options가 응답되지 않는 동안에는 Spring이 최초 요청 옵션을 체크포인트로 저장하여 기존 계약과 호환한다. V2 필드가 하나라도 응답되면 다음 조건을 모두 검증한다.

- `effective_search_options`와 `effective_search_options_hash`가 함께 존재해야 한다.
- 최상위 `effective_search_options_hash`와 `search_context.effectiveSearchOptionsHash`가 같아야 한다.
- `/results`는 저장된 `search_context`와 effective options를 변경하지 않고 전송해야 한다.

최종 hash의 canonical 재계산과 feature/context 버전 검증은 Python 검색 서버가 수행한다.

## 검색 서버 멱등성 계약

대상은 progressive endpoint 두 개뿐이다.

```http
POST /api/v1/searches/input-pattern
Idempotency-Key: chart-search:{requestId}:input-pattern

POST /api/v1/searches/results
Idempotency-Key: chart-search:{requestId}:results
```

기존 통합 `/api/v1/searches`는 이 계약 대상이 아니다.

검색 서버는 별도 search-idempotency Redis에서 Lua script로 실행권을 원자적으로 획득하고 execution token fencing을 적용한다.

- 최초 동일 key/payload: `IN_PROGRESS` 실행권 획득 후 연산한다.
- 실행 중 동일 key/payload: HTTP 409 `REQUEST_IN_PROGRESS`와 `Retry-After`를 반환한다.
- 완료된 동일 key/payload: 저장된 HTTP 200 응답을 반환한다.
- 동일 key의 다른 payload 또는 이미지: HTTP 409 `IDEMPOTENCY_KEY_REUSED`를 반환한다.
- Redis 조회·기록 실패: 연산을 실행하거나 성공 응답을 반환하지 않고 HTTP 503 `IDEMPOTENCY_STORE_UNAVAILABLE`을 반환한다.

현재 TTL은 다음과 같다.

| 상태 | TTL | 목적 |
|---|---:|---|
| `IN_PROGRESS` | 60초 | 실행 중 중복 호출 차단 |
| `COMPLETED` | 1시간 | 기술적 재호출에 완료 응답 재사용 |

검색 단계가 통상 10초 이내에 끝나는 현재 조건에서는 Redis heartbeat를 사용하지 않는다. OpenAI 요청이 전달된 직후 Python 프로세스가 종료되고 Redis 완료 기록도 남기지 못하는 극단적 구간의 exactly-once는 보장하지 않는다.

## Spring 재시도 정책

각 progressive 단계는 동일한 request body, 이미지 bytes, `Idempotency-Key`를 유지하며 최초 호출을 포함해 최대 3회 시도한다.

| 상황 | 처리 |
|---|---|
| `REQUEST_IN_PROGRESS` | `Retry-After`만큼 기다린 뒤 동일 key로 재호출 |
| `IDEMPOTENCY_STORE_UNAVAILABLE` | `Retry-After`만큼 기다린 뒤 동일 key로 재호출, 3회 소진 시 실패 |
| 연결 종료·read timeout처럼 결과를 알 수 없는 통신 오류 | 짧게 기다린 뒤 동일 key로 재호출 |
| idempotency key 누락·불일치·재사용 | 즉시 실패 |
| feature/context/options 불일치 | 즉시 계약 오류로 실패 |
| 일반 검색 서버 5xx | 자동 재실행하지 않고 실패 |

일반 5xx를 자동 재시도하지 않는 이유는 Python이 실패 응답을 완료 cache하지 않으므로 OpenAI 처리 이후 발생한 오류라면 재호출이 외부 호출을 반복할 수 있기 때문이다. 반면 Redis 장애 503은 fail-closed 정책상 검색 연산이 시작되지 않았으므로 제한적 재시도가 안전하다.

`Retry-After`는 초 단위 값을 사용하며 Spring은 최대 30초로 제한한다. 헤더가 없으면 1초를 사용한다.

## 오류 매핑

검색 서버 오류 body는 다음 구조다.

```json
{
  "status": "error",
  "error": {
    "code": "REQUEST_IN_PROGRESS",
    "message": "The same search stage is already running."
  }
}
```

Spring은 대문자 machine code를 파싱하고 `SEARCH_ENGINE_UNAVAILABLE`, `SEARCH_ENGINE_TIMEOUT`, `IMAGE_ANALYSIS_FAILED`, `PATTERN_EXTRACTION_FAILED`, `INVALID_REQUEST`, `UNKNOWN_SEARCH_ERROR` 중 하나의 공개 도메인 코드로 변환한다. 메인서버 실행기 대기열 포화는 별도 공개 코드 `SEARCH_CAPACITY_EXCEEDED`로 변환한다. 원본 machine code와 진단 메시지는 내부 장애 분석용으로만 유지하고 사용자 응답에는 노출하지 않는다.

## Redis 역할 분리

Redis는 논리 DB 번호만 나누지 않고 프로세스와 메모리 한도를 분리한다.

| Redis | 포트 | 용도 | 로컬 메모리 한도 |
|---|---:|---|---:|
| session-event Redis | 6379 | Spring Session, SSE Pub/Sub | 2GB |
| search-idempotency Redis | 6380 | Python 단계 실행권과 완료 응답 | 4GB |

두 Redis 모두 AOF와 `noeviction`을 사용한다. search-idempotency Redis에는 검색 실행 대기열을 저장하지 않는다. Redis Pub/Sub은 SSE 이벤트 전달용이며 검색 실행 인계 수단이 아니다.

## execution lease와 블루/그린

Spring execution lease와 Python Redis TTL은 서로 다른 범위의 안전장치다.

- Spring execution lease: API 프로세스가 사라진 `PENDING`/`RUNNING` 요청을 찾아 실패 상태로 정리한다.
- Python `IN_PROGRESS` TTL: Python 단계의 실행권이 영구적으로 남지 않게 한다.
- Python completed TTL: 같은 Spring 단계의 기술적 재호출에서 완료 응답을 재사용한다.

현재 Spring은 `/input-pattern` 체크포인트 저장 시 execution lease를 갱신한다. 별도의 검색 heartbeat나 다른 인스턴스의 단계 인계는 하지 않는다. 따라서 블루/그린 중 기존 API가 제한 시간 안에 검색을 마치면 정상 완료되고, 프로세스가 먼저 종료되면 lease 복구 후 실패한다. SSE 재연결 시 프론트는 현재 REST 스냅샷을 다시 읽어 최종 상태를 동기화한다.

## 호환 배포 순서

1. Python을 `PROGRESSIVE_RESPONSE_V2_ENABLED=false`, `SEARCH_IDEMPOTENCY_REQUIRED=false`로 배포한다.
2. Spring DTO, 체크포인트, header, 오류 parser와 재시도를 배포한다.
3. Python의 `PROGRESSIVE_RESPONSE_V2_ENABLED=true`를 활성화한다.
4. `/input-pattern` 체크포인트와 `/results` options/hash 검증을 통합 확인한다.
5. Python의 `SEARCH_IDEMPOTENCY_REQUIRED=true`를 활성화한다.

두 Python flag 활성화는 Spring 코드 배포와 통합 확인 후 수행한다.

## 검증 기준

- 두 progressive 호출이 정해진 단계별 `Idempotency-Key`를 전송한다.
- 409 `REQUEST_IN_PROGRESS`가 동일 key로 재호출되고 완료 응답을 받을 수 있다.
- 503 Redis 장애는 최대 시도 횟수 후 machine code를 보존해 실패한다.
- 잘못된 key와 버전/options 불일치는 재시도하지 않는다.
- effective options/hash/context가 DB에 저장되고 `/results`에 그대로 전달된다.
- 최상위 hash와 context hash가 다르면 `/results`를 호출하지 않는다.
- 기존 통합 endpoint의 요청과 응답은 변경하지 않는다.

## 응답 시간 재검토 보류

로컬 전체 연동 확인에서 변경 이후 검색 응답이 이전보다 느리게 느껴지는 현상이 관찰됐다. 다만 현재 자료만으로 멱등성 Redis 연동이나 PostgreSQL 체크포인트가 원인인 성능 회귀라고 확정하지 않는다.

현재 확인된 실행 기록은 다음과 같다.

- 새 계약이 적용된 최근 성공 3건의 실행 시간은 `6.546초`, `8.370초`, `7.542초`이며 평균은 약 `7.486초`다.
- 그 이전 성공 6건은 `4.905초`부터 `8.145초` 범위이며 평균은 약 `6.116초`다.
- 두 집단은 입력 이미지와 검색 옵션이 동일하지 않아 직접적인 전후 비교 기준으로 사용할 수 없다.
- 동일 이미지와 동일 옵션으로 실행된 최근 2건도 `6.546초`와 `8.370초`로 약 `1.824초` 차이가 있어 검색 처리 자체의 실행 편차가 확인된다.
- 최근 요청의 DB queue 시간은 `0.025초`부터 `0.068초`로 전체 지연의 주요 원인으로 보기 어렵다.
- Python 호출 기록에는 `409` 또는 `503`이 없어 `Retry-After` 대기나 장애 재시도로 인한 지연은 확인되지 않았다.
- 완료된 멱등성 응답을 Redis에서 재사용한 호출은 로컬 측정에서 `/input-pattern` 약 `127ms`, `/results` 약 `79ms`였다. 이 값은 신규 검색 실행 시간이 아니라 완료 응답 재조회 시간이다.

따라서 현재 결론은 **소폭의 지연 가능성은 있으나 원인과 재현 조건이 확인되지 않은 상태**다. 추측만으로 timeout, Redis TTL, 체크포인트 또는 재시도 정책을 변경하지 않는다.

재검토할 때는 먼저 다음 단계별 시간을 같은 요청 식별자와 함께 기록한다.

- `/input-pattern` 검색 서버 처리 시간
- input-pattern 체크포인트 DB 저장 시간
- `/results` 검색 서버 처리 시간
- 완료 상태 DB 저장 시간
- 요청 수락부터 각 SSE 이벤트 전달까지의 시간
- 단계별 재시도 횟수와 멱등성 응답 재사용 여부

측정 코드를 추가한 뒤 동일 이미지와 동일 옵션으로 충분히 예열하고 최소 10회 반복해 중앙값과 편차를 비교한다. 같은 코드와 입력에서 멱등성 계약 활성화 전후도 비교해 Redis/DB 부가 비용과 Python 검색 시간의 변동을 분리한다. 특정 단계의 회귀가 재현될 때만 해당 단계를 최적화한다.

이 성능 검토는 현재 기능 계약과 통합 동작을 유지한 채 후속 작업으로 보류한다.

## 현재 범위 밖의 후속 선택지

검색 시간이 길어지거나 실패한 검색을 자동 인계해야 할 요구가 생기면 다음을 별도 설계한다.

- PostgreSQL 기반 작업 claim과 retry 상태
- 실행 generation/fencing token
- 다른 API 인스턴스의 단계별 재개
- 배포 drain 시 명시적 작업 반납

이는 현재 멱등성 Redis 연동의 필수 조건이 아니며, 현 단계에서는 도입하지 않는다.
