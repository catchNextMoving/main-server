# 모듈 구조

## 목적
백엔드는 실행 애플리케이션과 공통 코어 모듈을 분리한다.

## 모듈
- `weasel-api`
  - Spring Boot API 서버.
  - REST controller, security 설정, OAuth 로그인 흐름, 요청/응답 DTO, 사용자-facing 애플리케이션 서비스를 담당한다.
- `weasel-batch`
  - Spring Boot batch 서버.
  - Binance 데이터 다운로드, ZIP/CSV 처리, 적재 job, 수동/스케줄 실행을 담당한다.
- `weasel-core`
  - 공통 도메인과 영속성 모듈.
  - JPA entity, repository, 공통 domain service, enum, Flyway migration을 담당한다.

## 의존 방향
```text
weasel-api   -> weasel-core
weasel-batch -> weasel-core
```

`weasel-core`는 `weasel-api`나 `weasel-batch`에 의존하지 않는다.

## 실행 서버
현재 실행 가능한 백엔드 애플리케이션은 2개다.

- API 서버: `wcwdfu.weasel.WeaselApplication`
- Batch 서버: `wcwdfu.weasel.batch.WeaselBatchApplication`

## 현재 빌드 검증
모듈 연결과 패키징만 확인할 때는 테스트를 제외하고 조립한다.

```text
./gradlew assemble -x test
```

현재 테스트는 별도 PostgreSQL 테스트 DB 설정을 요구할 수 있다.
