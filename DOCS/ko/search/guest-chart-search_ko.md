# 비회원 랜딩페이지 검색 API

비회원 검색은 이미지 한 장을 받아 최종 결과를 한 HTTP 응답으로 반환한다.
계정, 채팅방, 메시지, 검색 요청/결과 DB 레코드를 생성하지 않는다.
회원용 작업실 검색의 저장·SSE·polling 계약은 기존 경로를 따른다.

## 호출 순서

1. `GET /api/v1/public/chart-search/session`으로 비회원 쿠키와 CSRF 쿠키를 준비한다.
2. `POST /api/v1/public/chart-search`에 multipart `image` 파일 한 장을 보낸다.
3. 최종 응답을 현재 화면 메모리에 표시한다. 결과 조회·복원 API는 없다.

두 호출 모두 쿠키를 포함한다(`credentials: include`). POST에는 기존 SPA 계약의
`X-XSRF-TOKEN` 헤더가 필요하다. `Content-Type`은 FormData의 boundary를 브라우저가 지정하게 한다.
초기화는 검색 한도를 소비하거나 서버 HTTP 세션을 만들지 않는다. 응답은 `Cache-Control: no-store`다.

### 초기화 응답

```json
{
  "cookieMaxRequests": 10,
  "ipMaxRequests": 10,
  "windowSeconds": 3600,
  "timeoutSeconds": 120,
  "maxImageBytes": 8388608,
  "maxPixelCount": 16000000
}
```

`WEASEL_GUEST`는 무작위 UUID, HttpOnly, SameSite=Lax, Path=/, Max-Age=86400인 쿠키다.
Secure는 기존 세션 쿠키 설정을 따른다(운영 true, local false). 유효한 기존 쿠키는 재발급하지 않는다.
쿠키는 계정 인증 수단이 아니며, IP 제한을 독립적으로 검사한다.

### 검색 요청

파일 파트 이름은 `image`다. PNG/JPEG만 허용하며 실제 디코딩 형식, 크기, 픽셀 수를 검사한다.
APNG와 여러 파일은 거절한다. 기본 파일 상한은 8 MiB, 픽셀 상한은 16,000,000이다.

현재 API는 이미지 전용이다. 프롬프트, 검색 엔진 선택, resultLimit, 이전 검색 컨텍스트를 받지 않는다.
Spring은 `/input-pattern`에 `symbol`, `interval`, `sourceChart`를 보내지 않으며 후보 시장 필터 `market_types`는 빈 배열로 보낸다. 이미지에서 종목·거래소·시장을 식별하고 DB 조회 여부를 결정하는 곳은 검색 서버다.
서버가 등록된 기본 검색 엔진과 FREE tier를 선택하고, fixed_window/l2, 결과 20개,
EXACT_TIMEFRAME, ANY_SYMBOL, ANY_ASSET_CLASS, instrument/product scope ANY를 적용한다.
가중치 및 결과 변환은 기존 회원 검색의 기본 계약을 공유한다.

### 최종 응답

검색 결과가 없을 때의 예시다. 입력 패턴의 일부 필드만 표시했다.

```json
{
  "requestId": "guest-<UUID>",
  "status": "NOT_FOUND",
  "inputPattern": {
    "symbol": "MAGMAUSDT",
    "exchange": null,
    "timeframe": "1d",
    "extractionMethod": "image_fallback"
  },
  "resultSet": {
    "status": "not_found",
    "resultCount": 0,
    "chartPreviewLimit": 4,
    "results": []
  },
  "errorCode": null,
  "missingFields": [],
  "warnings": []
}
```

- `SUCCEEDED`: 결과가 존재한다. `inputPattern`과 `resultSet`은 기존 검색의 표시 계약을 재사용한다.
- `NOT_FOUND`: 검색은 완료했으나 결과가 없다. 분석된 `inputPattern`은 유지한다.
- `NEEDS_INPUT`: 현재 이미지로 검색을 완료할 수 없다. 이미지 교체가 필요하면
  `errorCode=IMAGE_REPLACEMENT_REQUIRED`, `missingFields=["image"]`, `inputPattern=null`이다.
  메타데이터 부족은 `errorCode=SEARCH_NEEDS_INPUT`과 정규화된 missingFields를 반환한다. `/results`에서 메타데이터를 추가로 요청하면 앞 단계에서 받은 `inputPattern`을 유지한다.
  별도의 이어하기 API는 없다. 더 명확한 이미지로 다시 검색한다.

warnings는 `[{"code":"..."}]`이며 엔진 내부 진단 문구는 노출하지 않는다.
requestId는 로그 상관관계용 문자열이다. 회원 검색의 숫자 ID 또는 조회 가능한 영구 ID로 취급하지 않는다.
`inputPattern.extractionMethod`는 검색 서버가 반환한 `database`, `database_with_image_tail`, `image_fallback` 중 하나다. Spring은 이 값을 그대로 전달한다. searchContext와 effective options hash는 서버 내부에서만 사용한다.

### 오류 응답

오류 형식은 기존 `{code, message, details}`다. UI는 code를 한국어/영어로 해석한다.

| HTTP | code | 의미 |
|---|---|---|
| 400 | GUEST_SEARCH_SESSION_REQUIRED | 초기화 API를 호출하고 사용자가 다시 제출해야 함 |
| 400 | GUEST_SEARCH_INVALID_CLIENT_ADDRESS | 신뢰된 프록시 경로의 주소 형식 오류 |
| 400 | CHAT_INVALID_REQUEST / INVALID_REQUEST | 파일 형식·크기·픽셀 또는 multipart 입력 오류 |
| 413 | INVALID_REQUEST 또는 서버 기본 오류 | 프록시/servlet 업로드 상한 초과 |
| 422 | INVALID_REQUEST / IMAGE_ANALYSIS_FAILED / PATTERN_EXTRACTION_FAILED | 입력을 처리했으나 검색 불가 |
| 429 | GUEST_SEARCH_RATE_LIMIT_EXCEEDED | 쿠키 또는 IP의 최근 1시간 한도 초과 |
| 429 | GUEST_SEARCH_ALREADY_RUNNING | 같은 비회원 식별자의 검색이 실행 중 |
| 503 | SEARCH_CAPACITY_EXCEEDED | 전체 비회원 실행 슬롯 부족 |
| 503 | GUEST_SEARCH_LIMITER_UNAVAILABLE | 제한 Redis 접근 불가 |
| 503 | SEARCH_ENGINE_UNAVAILABLE / UNKNOWN_SEARCH_ERROR | 엔진 또는 응답 계약 오류 |
| 504 | SEARCH_ENGINE_TIMEOUT | 검색 대기 예산 소진 또는 엔진 응답 시간 초과 |

한도/동시 실행/용량 오류에는 `Retry-After` 헤더와 `details.retryAfterSeconds`가 있다.
429에는 해당하는 경우 windowSeconds, cookieMaxRequests, ipMaxRequests도 포함된다.
자동으로 검색 POST를 재전송하지 않는다. CSRF 없는 POST는 보안 필터에서 403으로 차단된다.

## 실행과 저장

Spring은 요청 처리 중 메모리에서 `input-pattern → results`를 호출한다.
기존 SearchEngineClient의 multipart/오류 변환 및 단계별 멱등 키 형식을 재사용하되 비회원 호출은 자동 재시도하지 않는다.
분석 이미지 원본 바이트를 전달하며 표시용 파일·첨부 레코드를 만들지 않는다.
servlet이 만든 multipart 임시 파일은 요청 수명에 따라 정리된다.

Spring은 결과·이미지·중간 컨텍스트를 Redis에 저장하지 않는다.
Python 검색엔진의 기존 멱등 응답 캐시는 별개이며 이 기능에서 변경하지 않는다.
검색 대상 시장 데이터와 엔진 레지스트리는 기존 DB를 읽는다.

공유 대기 예산은 기본 120초다. 단계마다 남은 예산으로 connect/read timeout을 정하고 다음 호출 전에 확인한다.
응답을 기다리는 동안 servlet 요청 스레드를 사용하며 별도 비회원 대기열은 없다.
전체 비회원 동시 실행 기본 2개로 자원 사용을 제한한다. Python 계산의 강제 취소를 보장하지 않으며,
브라우저가 떠나도 서버 작업은 완료 또는 timeout까지 진행할 수 있다. 재시작 후 검색 복구는 제공하지 않는다.

## 요청 제한과 Redis 수명

쿠키별 10회와 IP별 10회를 각각 최근 3600초 구간에서 검사한다.
같은 네트워크의 여러 사용자는 IP 한도를 공유한다. IP 값은 정규화 후 SHA-256으로 변환해 키에 사용한다.

Lua에서 한도 확인, 요청 시각 기록, 쿠키별 실행 잠금, 전체 실행 슬롯 예약을 원자적으로 처리한다.
쿠키·IP 제한 키에는 요청 ID와 접수 시각만 들어가며, 마지막 접수 후 3600초에 만료된다.
오래된 항목은 다음 검사에서 제외·정리된다. 차단된 요청은 기간을 연장하거나 횟수를 추가하지 않는다.
실행 잠금은 정상 종료 시 해제하고 프로세스 유실을 대비해 기본 150초(대기 예산+30초)에 만료된다.

성공, 결과 없음, NEEDS_INPUT, 입력/이미지 분석 오류는 접수 1회로 계산한다.
엔진 호출 전 이미지 검증 실패, 용량 거절, 엔진 장애·timeout·응답 계약 오류는 예약을 복구한다.
정리 중 Redis 장애가 나면 즉시 복구를 보장할 수 없으며 기존 키가 만료된다.
제한 Redis에 접근할 수 없으면 새 검색은 503으로 거절한다.

## 운영 설정

| 환경 변수 | 기본값 |
|---|---|
| GUEST_SEARCH_COOKIE_MAX_REQUESTS | 10 |
| GUEST_SEARCH_IP_MAX_REQUESTS | 10 |
| GUEST_SEARCH_WINDOW_SECONDS | 3600 |
| GUEST_SEARCH_MAX_CONCURRENT | 2 |
| GUEST_SEARCH_TIMEOUT_SECONDS | 120 |
| GUEST_SEARCH_TRUSTED_PROXIES | 비어 있음 |

배포 전 `GUEST_SEARCH_TRUSTED_PROXIES`에 API에 직접 연결하는 실제 Nginx/프록시의 주소 또는 좁은 CIDR을 설정한다.
프레임워크가 전달 주소를 래핑하더라도 원래 연결 상대를 기준으로 신뢰를 판단한다.
신뢰된 상대의 X-Forwarded-For만 오른쪽부터 확인하고 첫 비신뢰 주소를 사용한다.
설정이 비어 있으면 전달 헤더를 무시하므로 프록시 뒤의 모든 방문자가 프록시 IP 한도를 공유할 수 있다.
공개 API 포트에 직접 접근해 프록시 헤더를 위조하는 구성을 허용하지 않는다.

프록시의 이 경로 응답 대기시간과 프런트 요청 timeout은 검색 예산보다 길게 설정한다.
기본 120초 예산에서는 150초 이상을 출발점으로 삼고 실제 네트워크/검색 지연을 확인한다.
기존 프런트 공통 15초 timeout을 그대로 적용하면 완료 전에 연결이 종료된다.
