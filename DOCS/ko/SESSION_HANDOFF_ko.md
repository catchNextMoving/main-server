# SESSION_HANDOFF

## 현재 상태

- `weasel-api`, `weasel-batch`, `weasel-core`는 Kotlin 2.3.21, Spring Boot 4.1.2, JDK 25와 Gradle Kotlin DSL을 사용한다.
- API는 인증·계정·채팅·차트 검색·시장 조회·커뮤니티·매매일지를 담당한다. Batch는 Binance 일일 수집, 파생봉 집계, 검색 피처 생성과 과거 누락 구간 복구를 담당한다.
- Kotlin 전환은 기존 API 계약, 실행 JAR 이름, 운영 환경변수와 Flyway SQL을 유지한다. CI와 Docker 런타임도 Java 25를 사용한다.
- `develop` PR은 소형 테스트, `main` 릴리스 PR은 PostgreSQL·Redis를 사용하는 소형·중형 테스트를 실행한다. 상세 실행 조건은 [테스트 전략](architecture/testing_ko.md)을 따른다.

## 남은 확인

- Kotlin 전환을 통합한 최종 커밋의 PR 테스트와 리뷰를 완료한다. 운영 릴리스는 별도 main 릴리스 PR과 사용자 머지를 거친다.
- 소스 Workflow의 성공은 중앙 배포 완료를 의미하지 않는다. API Blue/Green 전환, Batch 이미지 반영, 운영 핵심 기능과 다음 예약 배치 결과를 각각 확인한다.
- PortOne 실연동은 사업자 등록·채널 계약과 실제 인증정보가 준비된 뒤 검증한다.
- 검색 품질과 외부 검색엔진 연동은 준비된 환경에서 실제 이미지 입력부터 결과까지 확인한다.

## 구현 계약

- [모듈 구조](architecture/module-structure_ko.md)
- [배치 수집과 복구](batch/binance-market-data-ingestion_ko.md)
- [검색 인수인계](search/SESSION_HANDOFF_ko.md)
- [중앙 자동배포](deploy/CENTRAL_DEPLOYMENT_ko.md)
- [운영 릴리스 절차](deploy/RELEASE_PROCESS_ko.md)
