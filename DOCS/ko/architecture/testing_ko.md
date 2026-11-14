# 백엔드 테스트 전략

## 분류

백엔드 테스트는 클래스 이름이 아니라 실행 의존성을 기준으로 세 크기로 분류한다.

| 크기 | JUnit 분류 | 의존성 |
|---|---|---|
| 소형 | `medium`, `large` 태그 없음 | Spring Context, DB, Redis, Docker, 외부 실행 서버 없음 |
| 중형 | `@Tag("medium")` | Spring Context 또는 실제 PostgreSQL, Redis, Flyway, JDBC, JPA 인프라 |
| 대형 | `@Tag("large")` | 라이브 외부 서버, 실제 배포 환경, smoke/E2E 흐름 |

프로세스 내부에서만 실행하는 HTTP stub은 외부 관리 리소스에 의존하지 않으므로 소형으로 본다.
`DataSource`, `JdbcTemplate`, `StringRedisTemplate`을 mock하는 테스트도 소형이다. Spring 테스트 annotation,
직접 Flyway/DB 연결 또는 live-test 표식이 있는데 중형·대형 태그가 없으면 분류 검증이 실패한다.

현재 중형 범위는 API Spring Boot repository/concurrency/context 테스트, API Flyway migration 테스트,
Spring MVC security slice와 standalone MockMvc controller contract 테스트, Batch Spring Boot 인프라 테스트다. 대형 테스트는
실제 일별 파이프라인, 일별 파이프라인 벤치마크, 저장된 피처 기준값 비교, 로컬 차트 이미지 fixture 전달을 검증한다.
각 테스트에 명시된 환경변수 또는 fixture 경로를 제공해야 실행된다.

## Gradle 작업

운영 프로필의 보안·JSON 로그 계약은 `:weasel-api:productionMonitoringTest`가 별도 JVM에서 실행한다. 로깅 설정은 JVM 전역 상태이므로 다른 프로필의 캐시된 Spring 컨텍스트와 격리한다. `mediumTest`와 `test`가 이 작업을 자동으로 포함한다.

```text
.\gradlew.bat smallTest
.\gradlew.bat mediumTest
.\gradlew.bat largeTest
.\gradlew.bat test
.\gradlew.bat verifyTestClassification
```

- `smallTest`는 태그가 없는 기본 집합에서 `medium`, `large`를 제외해 실행한다. Docker와 인프라 환경변수
  없이 실행되어야 한다.
- `mediumTest`는 `medium` 태그만 실행한다. PostgreSQL과 Redis가 미리 실행 중이어야 하고 테스트 접속
  환경변수가 설정되어야 한다.
- `largeTest`는 `large` 태그만 실행한다. 대형 테스트는 명시적으로 활성화한다. 현재 smoke 테스트는
  `WEASEL_LIVE_SMOKE=true`, 준비된 로컬 사용자 계정, 실제 Binance 접근도 필요하다.
- `test`는 기존 전체 Gradle 계약을 유지해 모든 분류를 선택한다. 명시적인 opt-in이 없는 환경 조건부
  대형 테스트는 skip될 수 있지만, 중형 테스트에는 계속 실제 인프라가 필요하다.
- `verifyTestClassification`은 Spring/인프라/live 테스트가 실수로 소형 집합에 들어가는 것을 정적으로
  차단한다. 모든 테스트 작업이 이 검증에 의존한다.

API는 명시적인 `TEST_DB_*`를 우선하고 루트 `.env`의 `DB_LOCAL_*`를 다음 순서로 모든 테스트 작업에
전달한다. Batch 테스트에는 이에 대응하는 `DB_LOCAL_*`가 전달된다. CI의 명시적 환경변수가 우선한다.

## 인프라 생명주기

현재는 Testcontainers를 도입하지 않는다. main PR CI가 job마다 `pgvector/pgvector:pg18` 한 개와
`redis:8.2-alpine` 한 개를 시작하고 모든 중형 테스트가 이 인스턴스와 Spring test context cache를
공유한다. 클래스별 컨테이너를 추가하면 시작 비용이 늘고 인프라 설정 방식이 이원화된다. 격리된 병렬 job이나
개발자 관리 인프라가 더 큰 유지보수 부담이 되면 Testcontainers를 다시 검토하되, 테스트별 생성이 아니라
suite/JVM 범위 공유 컨테이너로 구성한다.

## CI 정책

- `develop` 대상 PR: 서비스 컨테이너 없이 `smallTest`만 실행
- `main` 대상 PR: 공유 PostgreSQL·Redis와 함께 `smallTest mediumTest` 실행
- 대형 테스트: 준비된 라이브 환경에서 수동, 정기 또는 배포 후 실행

develop Workflow는 중복 commit status를 만들지 않고 GitHub Actions check만 사용한다. main Workflow는
`ci/pull-request-test/main`을 기록하며, 소형·중형 Gradle 작업을 함께 실행한 단계가 성공해야만
`success`가 된다. main 머지 후 릴리스 Workflow는 이 정확한 상태를 계속 요구하고 테스트를 반복하지 않는다.
