# 검색엔진 multipart request 파트 수신 실패 이슈

## 결론

이미지 검색 E2E 실패의 직접 원인은 프론트엔드나 테스트 이미지가 아니다.

실패 지점은 메인 서버가 검색엔진 서버 `POST /api/v1/searches`를 호출한 뒤, 검색엔진 서버가 multipart `request` 파트를 읽지 못해 `400 Bad Request`를 반환하는 구간이다.

현재 판단:

```text
계약: 합리적
메인 서버 송신 의도: 계약에 맞음
검색엔진 수신 구현: 취약하고 비합리적
```

`multipart/form-data`에서 구조화된 JSON 메타데이터와 이미지 파일을 함께 보내는 계약은 일반적이고 합리적이다.

```text
request: application/json JSON part
image: image/jpeg 또는 image/png file part
```

따라서 이 문제 때문에 계약을 바꿀 필요는 없다. 검색엔진 서버의 multipart 수신부가 Spring 메인 서버의 실제 multipart 요청을 안정적으로 파싱하도록 고쳐야 한다.

## 사용자에게 보이는 증상

프론트엔드 화면:

```text
검색에 실패했습니다.
검색 요청 형식이 잘못되었습니다.
```

메인 서버 DB 최근 실패 row:

```text
status = FAILED
error_code = SEARCH_ENGINE_INVALID_REQUEST
error_message = 검색 요청 형식이 잘못되었습니다.
```

검색엔진 서버 로그:

```text
POST /api/v1/searches HTTP/1.1" 400 Bad Request
```

## 확인된 직접 원인

검색엔진 서버의 현재 수신 로직은 `app/api/analysis.py`에 있다.

```python
form = await http_request.form()
request_part = form.get("request")
if request_part is None:
    raise HTTPException(status_code=400, detail="missing request multipart part")
```

Spring 메인 서버 `SearchEngineClient`로 실제 로컬 검색엔진을 호출하면 검색엔진 응답 본문은 다음과 같다.

```json
{"detail":"missing request multipart part"}
```

즉 검색엔진 서버는 요청 자체를 받았지만, `await http_request.form()` 결과에서 `request` 파트를 찾지 못한다.

## 반례 검증

같은 이미지와 같은 JSON을 사용해 검색엔진 서버에 직접 multipart 요청을 보내면 정상 처리된다.

테스트 이미지:

```text
backend/weasel/testsrc/testImg1-display-target100kb.jpg
```

직접 multipart 요청 결과:

```text
HTTP 200 OK
status = ok
results = 20개 반환
```

따라서 이미지 파일, 검색엔진 알고리즘, 후보 검색 자체가 원인이 아니다.

## 메인 서버 송신 코드

메인 서버는 `SearchEngineClient`에서 multipart body를 만든다.

```java
body.add("request", jsonPart(SearchEngineSearchRequest.from(request)));
body.add("image", imagePart(request, imageContent));

restClient.post()
    .uri("/api/v1/searches")
    .contentType(MediaType.MULTIPART_FORM_DATA)
    .body(body)
```

`request` 파트는 `application/json`으로 직렬화된다.

```java
headers.setContentType(MediaType.APPLICATION_JSON);
headers.setContentDispositionFormData("request", null);
```

Spring 쪽 raw multipart body에는 `Content-Disposition: form-data; name="request"`가 존재한다. 하지만 FastAPI/Starlette/python-multipart 파서에서는 `form.get("request")`로 잡히지 않는 케이스가 발생한다.

## 판단

계약은 비합리적이지 않다.

비합리적인 부분은 검색엔진 서버가 multipart 수신을 `form.get("request")` 단일 경로에만 의존하는 점이다. 계약은 multipart `request` JSON part를 받는 것이지, 모든 클라이언트의 JSON part가 반드시 Starlette의 `form.get("request")` 문자열로 들어온다는 뜻이 아니다.

검색엔진 서버는 최소한 다음 케이스를 안정적으로 처리해야 한다.

```text
request가 일반 form string으로 들어오는 경우
request가 Content-Type: application/json인 part로 들어오는 경우
request가 filename 없는 JSON part로 들어오는 경우
request가 filename 있는 request.json UploadFile part로 들어오는 경우
```

## 검색엔진 서버 수정 요구사항

검색엔진 서버 `POST /api/v1/searches`는 Spring 메인 서버의 multipart 요청을 통합 테스트로 검증해야 한다.

필수 수정 방향:

```text
1. request 파트를 form.get("request") 한 경로로만 읽지 않는다.
2. request 파트가 str, bytes, UploadFile 중 어떤 형태로 들어와도 JSON 문자열로 정규화한다.
3. request 파트를 찾지 못한 경우, multipart 파트 이름과 타입을 로깅해 원인 분석이 가능하게 한다.
4. Spring 메인 서버가 보내는 application/json multipart part를 실제로 받아 200을 반환하는 통합 테스트를 추가한다.
```

성공 기준:

```text
POST /api/v1/searches
request: AnalysisSearchRequest JSON
image: testImg1-display-target100kb.jpg

응답:
HTTP 200 OK
status = ok
results 배열 반환
```

## 중요하지 않은 원인

이번 이슈의 직접 원인은 `localhost`와 `127.0.0.1` 차이가 아니다.

검색엔진 서버까지 요청이 도달하고 있으며, 검색엔진 서버가 multipart `request` 파트를 읽지 못해 400을 반환하는 것이 직접 원인이다. 다만 로컬 환경에서는 혼선을 줄이기 위해 메인 서버 설정을 다음처럼 명시하는 편이 좋다.

```env
SEARCH_ENGINE_LOCAL_BASE_URL=http://127.0.0.1:8000
```

## 최종 해결 내역

이 이슈는 한 가지 문제가 아니라, 로컬 E2E 과정에서 여러 문제가 연속해서 겹쳐 보인 케이스다.

최종적으로 확인된 흐름은 다음과 같다.

```text
Frontend -> Main Server -> Search Engine Server
```

프론트엔드에서 표시된 최종 증상은 계속 같았다.

```text
검색에 실패했습니다.
검색 요청 형식이 잘못되었습니다.
```

하지만 이 메시지는 프론트엔드가 직접 만든 오류가 아니라, 메인 서버가 검색엔진 서버의 400/422 응답을 `SEARCH_ENGINE_INVALID_REQUEST`로 매핑해 사용자에게 보여준 결과다.

### 1. localhost와 127.0.0.1 혼선

초기 확인 대상은 다음 설정이었다.

```env
SEARCH_ENGINE_LOCAL_BASE_URL=http://localhost:8000
```

`localhost`와 `127.0.0.1`은 대부분 같은 로컬 머신을 가리키지만, 환경에 따라 `localhost`가 IPv6 `::1`로 먼저 해석될 수 있다. 검색엔진 서버가 `127.0.0.1:8000`에만 bind되어 있으면 `localhost:8000` 요청이 실패할 수 있다.

다만 이번 장애의 직접 원인은 아니었다. 검색엔진 서버 로그에 실제 `POST /api/v1/searches` 요청이 찍혔고, 400 응답이 반환됐기 때문이다.

정리:

```text
원인 여부: 직접 원인 아님
권장 조치: 로컬에서는 SEARCH_ENGINE_LOCAL_BASE_URL=http://127.0.0.1:8000 으로 명시
```

### 2. 검색엔진 서버가 request multipart part를 읽지 못함

다음으로 확인된 실패는 검색엔진 서버의 multipart 수신부였다.

검색엔진 서버는 기존에 다음 흐름으로 `request` 파트를 읽었다.

```python
form = await http_request.form()
request_part = form.get("request")
if request_part is None:
    raise HTTPException(status_code=400, detail="missing request multipart part")
```

메인 서버 `SearchEngineClient`가 보낸 요청은 raw multipart body 기준으로 `Content-Disposition: form-data; name="request"`를 포함하고 있었다. 하지만 FastAPI/Starlette/python-multipart 파서 결과에서는 `form.get("request")`가 비어 있었고, 검색엔진 서버는 다음 응답을 반환했다.

```json
{"detail":"missing request multipart part"}
```

정리:

```text
원인: 검색엔진 서버가 request JSON part 수신을 form.get("request") 단일 경로에 의존
해결: 검색엔진 서버에서 raw multipart fallback 및 str/UploadFile/raw part 정규화 처리 추가
검증: 직접 multipart 요청은 HTTP 200 OK, status=ok, results 반환
```

이때 확인된 중요한 사실:

```text
프론트엔드 요청 형식 문제 아님
testImg1 이미지 문제 아님
검색엔진 알고리즘 문제 아님
검색엔진 HTTP 입력 계층 문제
```

### 3. 메인 서버 JdkClientHttpRequestFactory multipart 호환 문제

검색엔진 서버 수신부를 보강한 뒤에도 프론트 E2E는 완전히 해결되지 않았다.

검증 결과는 다음과 같았다.

```text
검색엔진 직접 multipart 호출: 200 OK
메인 서버 SearchEngineClient + JdkClientHttpRequestFactory: 400 Bad Request
메인 서버 SearchEngineClient + SimpleClientHttpRequestFactory: 200 OK
```

즉 논리적인 요청 데이터는 같았지만, Spring의 request factory 구현에 따라 실제 wire format이 달라졌고, `JdkClientHttpRequestFactory`가 만든 multipart 요청은 검색엔진 서버에서 여전히 400으로 처리됐다.

최종 메인 서버 수정은 `SearchEngineClient`의 request factory를 바꾸는 것이다.

변경 전:

```java
private JdkClientHttpRequestFactory requestFactory(SearchEngineProperties properties) {
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
    factory.setReadTimeout(properties.timeout());
    return factory;
}
```

변경 후:

```java
private SimpleClientHttpRequestFactory requestFactory(SearchEngineProperties properties) {
    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
    factory.setReadTimeout((int) properties.timeout().toMillis());
    return factory;
}
```

정리:

```text
원인: JdkClientHttpRequestFactory 기반 multipart와 검색엔진 서버 수신 스택 사이의 호환 문제
해결: 메인 서버 SearchEngineClient를 SimpleClientHttpRequestFactory 기반으로 변경
검증: 실제 로컬 검색엔진 127.0.0.1:8000 + testImg1-display-target100kb.jpg smoke test 통과
결과: status=ok, results=20
```

### 4. 서버 재시작 필요

코드 수정 후에도 이미 실행 중인 메인 서버 프로세스는 변경 전 클래스를 사용한다.

따라서 프론트 E2E 확인 전에는 메인 서버를 반드시 재시작해야 한다.

```text
필수 조치:
1. 메인 서버 재시작
2. 프론트에서 동일 이미지로 재검색
```

재시작 후 같은 이미지 검색이 정상 처리되면 이번 multipart 장애는 해결된 것이다.

## 최종 상태

최종 판단:

```text
계약 자체는 합리적이다.
검색엔진 서버 수신부는 보강이 필요했다.
메인 서버 HTTP client 구현도 FastAPI 수신 스택과 호환되는 구현으로 바꿔야 했다.
```

최종 해결 조합:

```text
검색엔진 서버:
- request multipart part 수신 보강
- form parser 실패 시 raw multipart fallback

메인 서버:
- SearchEngineClient request factory를 SimpleClientHttpRequestFactory로 변경
- request part Content-Type은 application/json 유지
- image part는 파일 part로 유지

로컬 실행:
- SEARCH_ENGINE_LOCAL_BASE_URL=http://127.0.0.1:8000 권장
- 메인 서버 재시작 필수
```

