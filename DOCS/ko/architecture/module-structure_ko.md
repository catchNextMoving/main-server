# 모듈 구조

백엔드 소스와 테스트는 Kotlin 2.3.21로 작성하며 Spring Boot 4.1.2, JDK 25, Gradle Kotlin DSL을 사용한다. 소스는 `src/main/kotlin`, 테스트는 `src/test/kotlin`에 둔다. Spring 및 JPA 플러그인으로 프록시와 엔티티 생성자를 지원하고, Jackson Kotlin 모듈로 JSON 생성자 바인딩을 지원한다.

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

Docker 없는 검증에는 `smallTest`, Spring과 실제 인프라 통합 검증에는 `mediumTest`, 명시적으로 활성화하는
라이브 smoke/E2E에는 `largeTest`를 사용한다. `test`는 전체 테스트 선택 계약을 유지한다. 상세 의존성 기준과
CI 계약은 [백엔드 테스트 전략](testing_ko.md)을 따른다.
