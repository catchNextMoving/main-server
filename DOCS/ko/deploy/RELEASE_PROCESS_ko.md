# 운영 릴리스 절차

## 브랜치와 배포 기준

- `develop`은 기능과 수정사항을 통합하는 개발 브랜치다.
- `main`은 운영에 릴리스할 수 있는 검증된 코드만 보관한다.
- `main` 릴리스 PR의 수동 머지는 최종 배포 승인으로 간주한다.
- 릴리스 PR이 머지되면 Workflow가 merge commit에 annotated tag를 생성하고 운영 배포를 시작한다.
- `main`과 릴리스 태그에 직접 커밋하거나 force push하지 않는다.

일반적인 흐름은 다음과 같다.

```text
feature/* 또는 fix/*
        ↓ PR
     develop
        ↓ 릴리스 PR
       main
        ↓ 사용자 수동 머지
annotated tag 자동 생성
        ↓
이미지 게시 → digest 확보 → 중앙 배포
        ↓ 운영 확인
   GitHub Release 게시
```

## PR 자동 테스트

`.github/workflows/develop-pull-request-test.yml`은 `develop` 대상 PR에서 Docker 없이 소형 테스트를
실행하고, `.github/workflows/pull-request-test.yml`은 `main` 대상 릴리스 PR에서 소형·중형 테스트를
실행한다. 중형 테스트는 중앙 배포와 동일한
`pgvector/pgvector:pg18`, `redis:8.2-alpine` 이미지와 Java 21을 사용한다. 대형 live smoke/E2E는 준비된
환경에서 수동·정기 또는 배포 후 실행한다. 상세 분류와 로컬 실행 계약은
`DOCS/ko/architecture/testing_ko.md`를 따른다.

main PR 머지 후 배포 Workflow에서는 같은 테스트를 다시 실행하지 않는다. 사용자는 PR 테스트 성공과
review를 확인하고 운영 배포 의사가 있을 때만 main 릴리스 PR을 머지한다.

`.github/workflows/release-metadata-validation.yml`은 main 대상 PR에서만 PR 제목의 릴리스 버전 형식과
동일한 원격 태그의 존재 여부를 검사한다. main PR 소형·중형 테스트와 릴리스 정보 검증이 모두 성공한 경우에만
수동으로 머지한다. PR 제목만 수정하면 릴리스 정보 검증만 다시 실행하며 전체 테스트는 반복하지 않는다.

develop PR은 중복 commit status 없이 GitHub Actions check만 사용한다. main PR의
`ci/pull-request-test/main`은 소형·중형 테스트가 모두 성공한 경우에만 `success`가 된다. main PR이
머지된 뒤 배포 Workflow는 이 commit의 최신 `ci/pull-request-test/main` 상태가
`success`인지 확인한다. 상태가 실패, 대기 또는 누락이면 annotated tag를 만들기 전에 중단한다. 따라서
배포 Workflow에서 테스트를 반복하지 않으면서도 main 대상 테스트를 통과하지 않은 커밋의 자동배포를
차단한다.

현재 저장소 요금제에서 branch protection을 사용할 수 없다면 PR 테스트 성공 여부를 확인한 뒤
수동으로 머지하는 운영 규칙을 지킨다.

## 버전 정책

릴리스 버전은 Semantic Versioning을 사용한다.

- `MAJOR`: 이전 버전과 호환되지 않는 변경
- `MINOR`: 이전 버전과 호환되는 기능 추가
- `PATCH`: 이전 버전과 호환되는 버그 수정
- 베타: 정식 버전 앞에 `-beta.N`을 붙인 사전 릴리스

현재 베타 단계의 첫 운영 릴리스는 `v0.1.0-beta.1`로 시작한다. 베타 수정본은
`v0.1.0-beta.2`, `v0.1.0-beta.3`처럼 번호를 증가시키고 정식 출시 시 `v0.1.0`을 사용한다.
일반 개발 빌드는 다음 릴리스 후보를 나타내는 `0.1.0-SNAPSHOT`을 사용하며 운영 이미지로 게시하지
않는다.

API와 Batch는 같은 저장소와 source SHA로 함께 릴리스하므로 동일한 버전을 사용한다. 게시한 버전
태그를 이동, 삭제하거나 다른 커밋에 재사용하지 않는다.

## 1. main 릴리스 PR

사용자가 현재 대화에서 `develop`을 `main`으로 릴리스하는 PR을 명시적으로 요청해야 한다. 이 요청은
릴리스 PR의 검토, 필요한 문서 정리, 커밋, push와 PR 생성을 허용하지만 PR 머지 또는 GitHub Release
게시를 자동으로 허용하지 않는다. 사용자가 릴리스 PR을 직접 머지하면 해당 버전의 annotated tag 생성과
운영 배포는 자동으로 진행된다.

Codex는 다음을 확인한다.

1. 작업 트리가 안전하고 `develop`과 원격 브랜치가 동기화되어 있는지 확인한다.
2. `main...develop` 변경 범위와 포함될 커밋을 검토한다.
3. 운영 환경변수, Secret, 외부 서비스 계약과 관련 문서가 현재 구현과 일치하는지 확인한다.
4. Flyway migration이 Blue/Green 전환 중 구버전과 신버전에서 호환되는지 검토한다.
5. 릴리스 버전을 정하고 `release: vX.Y.Z` 또는 `release: vX.Y.Z-beta.N` 형식의 PR을 `develop → main`으로 생성한다.
6. 기존 원격 태그와 비교해 버전이 충돌하거나 역행하지 않는지 자동 검사한다.
7. PR 자동 테스트 결과와 review가 끝나기 전에는 머지하지 않는다.

기능 PR은 필요에 따라 squash할 수 있지만 `develop → main` 릴리스 PR은 commit ancestry를 유지하도록
merge commit 방식으로 머지한다. 릴리스 준비 중 `develop`에 다른 변경이 계속 들어와 범위가 바뀔 수
있다면 잠시 머지를 중단하거나 별도의 `release/vX.Y.Z` 브랜치를 사용한다.

## 2. main 머지와 자동 운영 배포

릴리스 PR 제목이 배포 버전을 결정한다. 다음 형식만 허용한다.

```text
release: vMAJOR.MINOR.PATCH
release: vMAJOR.MINOR.PATCH-beta.N
```

사용자가 PR을 머지하면 `.github/workflows/publish-and-deploy.yml`이 다음을 연속 수행한다.

1. PR이 실제로 merge되었고 제목에 유효한 릴리스 버전이 있는지 확인한다.
2. PR head commit의 `ci/pull-request-test/main` 상태가 `success`인지 확인한다.
3. merge commit이 `main`에 포함되어 있고 PR head를 직접 부모로 가지는지 확인한다. 따라서 squash 또는 rebase로 머지하면 배포 전에 실패한다.
4. 같은 태그가 없으면 merge commit에 annotated tag를 생성해 push한다.
5. 같은 태그가 같은 commit에 이미 있으면 Workflow 재실행으로 간주하고 계속한다.
6. 같은 태그가 다른 commit에 있거나 lightweight tag이면 실패한다.
7. 태그 버전을 Gradle과 Docker 이미지에 적용해 게시하고 중앙 배포를 호출한다.

Workflow는 다음 값을 같은 릴리스 버전으로 연결한다.

| 대상 | 예시 |
|---|---|
| Git 태그 | `v0.1.0-beta.1` |
| Gradle 프로젝트 버전 | `0.1.0-beta.1` |
| API 이미지 태그 | `ghcr.io/catchnextmoving/weasel-api:v0.1.0-beta.1` |
| Batch 이미지 태그 | `ghcr.io/catchnextmoving/weasel-batch:v0.1.0-beta.1` |
| 불변 소스 이미지 태그 | `ghcr.io/catchnextmoving/weasel-api:<source SHA>` |
| 실제 중앙 배포 주소 | `ghcr.io/...@sha256:<digest>` |

중앙 배포에는 사람이 읽는 이미지 태그가 아니라 Workflow가 빌드한 정확한 digest를 전달한다.

## 3. 배포 확인과 GitHub Release

소스 저장소의 Workflow 성공은 중앙 Workflow 호출이 접수되었다는 의미다. 다음 결과는 별도로 확인한다.

1. API 이미지와 Batch 이미지 게시 성공
2. 중앙 `weasel-api` Blue/Green 배포 성공
3. 중앙 `weasel-batch` 단일 인스턴스 이미지 반영 성공
4. 운영 readiness와 핵심 기능 smoke test 성공

사용자가 운영 동작을 확인한 뒤 GitHub Release 게시를 별도로 요청한다. main PR 머지와 자동배포만으로
GitHub Release까지 게시하지 않는다. GitHub Release에는 자동 생성된 태그와 주요 변경사항을 연결하며,
`-beta.N` 버전은 GitHub의 `Pre-release`로 게시한다.

## 실패와 롤백

- 태그 생성 이후 Workflow가 실패하거나 운영 문제가 발생해도 이미 push한 태그를 이동하거나 재사용하지 않는다.
- 배포 자동화는 직전 정상 이미지 digest로 롤백한다.
- 코드 수정은 `main`에서 `hotfix/*` 브랜치를 만들고 PR을 통해 `main`에 반영한 뒤 새로운 PATCH 버전으로 배포한다.
- `main`의 hotfix는 `develop`에도 다시 반영한다.
- Flyway migration이 적용된 뒤 애플리케이션만 롤백할 수 있도록 migration은 가능한 한 expand-contract 방식으로 작성한다.

예를 들어 `v0.2.0`에서 문제가 발생하면 이전 digest로 롤백하고 수정본은 `v0.2.1`로 릴리스한다.
