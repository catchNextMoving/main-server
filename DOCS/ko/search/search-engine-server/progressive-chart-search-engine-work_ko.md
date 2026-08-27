# Progressive 차트 검색 구현 상태

이 문서는 Spring 메인서버와 Python 검색 서버의 progressive 검색 구현 상태와 남은 활성화 절차를 정리한다. 상세 요청·응답 형식은 `search-engine-server-contract_ko.md`를 기준으로 한다.

## 책임 분리

- Spring 메인서버: 인증, 검색 요청·체크포인트 저장, 채팅 메시지, SSE/polling, 단계별 검색 서버 호출을 담당한다.
- Python 검색 서버: 이미지 분석, input pattern/context 생성, 유사 구간 검색과 랭킹, 단계별 Redis 멱등성을 담당한다.
- 프론트는 Python 검색 서버와 직접 통신하지 않는다.

## 구현된 endpoint

```http
POST /api/v1/searches/input-pattern
Content-Type: multipart/form-data
Idempotency-Key: chart-search:{requestId}:input-pattern

POST /api/v1/searches/results
Content-Type: application/json
Idempotency-Key: chart-search:{requestId}:results
```

기존 통합 `POST /api/v1/searches`는 호환용으로 유지하며 progressive V2와 멱등성 필수 계약 대상에서는 제외한다.

## Python 검색 서버 구현 상태

- `input_pattern`, `search_context`, `result_set` progressive 응답
- 실제 보정된 `effective_search_options`와 canonical SHA-256 반환
- `featureVersion`, `contextSchemaVersion`, `effectiveSearchOptionsHash` 검증
- Redis Lua 기반 원자적 `IN_PROGRESS -> COMPLETED` 전이
- execution token fencing과 payload/image hash 충돌 검증
- 400/409/503 machine code 및 `Retry-After`
- 검색 전용 Redis 6380 fail-closed 연동
- 클라이언트 연결 종료 후에도 worker 연산과 Redis 완료 기록 유지
- 완료 응답 1시간 재사용, 실행 상태 60초 TTL

검색 서버의 기본 rollout flag는 둘 다 `false`다.

```text
PROGRESSIVE_RESPONSE_V2_ENABLED=false
SEARCH_IDEMPOTENCY_REQUIRED=false
```

## Spring 메인서버 구현 상태

- 두 progressive 호출에 안정적인 단계별 `Idempotency-Key` 전송
- effective options/hash DTO 수신
- `input_pattern`, `search_context`, effective options/hash DB 체크포인트 저장
- `/results`에 저장된 effective options를 그대로 전달
- 최상위 effective hash와 context hash 일치 검증
- 구조화된 400/409/503 machine code 파싱
- `REQUEST_IN_PROGRESS`, `IDEMPOTENCY_STORE_UNAVAILABLE`, 불확정 통신 오류의 동일 key 제한 재시도
- key 재사용, version/context/options 불일치 및 일반 5xx의 즉시 실패

Spring의 단계별 시도 횟수는 최초 호출 포함 최대 3회다. 별도 DB 작업 큐나 다른 API 인스턴스의 검색 인계는 현재 범위에 포함하지 않는다.

## 상태 전이

```text
RUNNING / ANALYZING_IMAGE
  -> /input-pattern
  -> 체크포인트 저장
  -> RUNNING / INPUT_PATTERN_READY
  -> /results
  -> SUCCEEDED / COMPLETED
```

`needs_clarification`은 `NEEDS_INPUT`으로, `not_found`는 결과 0건의 정상 완료로 처리한다. 계약 위반과 재시도 소진은 `FAILED`로 저장한다.

## 활성화 순서

1. Python을 두 flag가 꺼진 상태로 배포한다.
2. Spring 변경을 배포한다.
3. `PROGRESSIVE_RESPONSE_V2_ENABLED=true`를 활성화한다.
4. effective options/hash 체크포인트와 `/results` 검증을 통합 확인한다.
5. `SEARCH_IDEMPOTENCY_REQUIRED=true`를 활성화한다.

flag 활성화 전후에 기존 통합 endpoint가 영향을 받지 않는지도 함께 확인한다.

## 현재 남은 외부 확인

- 실제 Python 프로세스와 Spring을 함께 띄운 progressive V2 smoke test
- V2 확인 후 두 rollout flag 활성화
- 운영 검색 데이터에서 10/20/30 결과 제한 확인

검색 시간이 길어지거나 실패 작업 자동 인계 요구가 생기기 전까지 DB worker, heartbeat, 실행 generation은 도입하지 않는다.
