# 중앙 자동배포 연동

`main` 브랜치 반영 시 `.github/workflows/publish-and-deploy.yml`이 다음 순서로 실행된다.

1. PostgreSQL과 Redis를 포함한 테스트 환경에서 전체 Gradle 테스트를 실행한다.
2. 테스트 성공 후 `weasel-api`와 `weasel-batch` 실행 JAR을 빌드한다.
3. `linux/amd64` 운영 이미지를 GHCR에 게시한다.
4. 두 이미지의 정확한 `sha256` digest를 확보한다.
5. 중앙 배포 인증이 설정된 경우 각 서비스에 대해 `catchNextMoving/deployment`의 `deploy-service.yml`을 호출한다.

## 이미지와 중앙 서비스 식별자

| 중앙 서비스 | GHCR 이미지 |
|---|---|
| `weasel-api` | `ghcr.io/catchnextmoving/weasel-api` |
| `weasel-batch` | `ghcr.io/catchnextmoving/weasel-batch` |

중앙 Workflow에는 태그가 아니라 `ghcr.io/...@sha256:<digest>` 형식의 불변 이미지 주소를 전달한다. `source_repository`와 `source_sha`에는 각각 GitHub Actions의 현재 저장소와 `main` 커밋 SHA를 전달한다.

## 중앙 호출 활성화

다음 GitHub Actions 설정이 모두 존재할 때만 중앙 배포 호출이 활성화된다.

- Repository Variable `CNT_DEPLOY_APP_ID`
- Repository Secret `CNT_DEPLOY_APP_PRIVATE_KEY`

둘 중 하나라도 없으면 테스트와 이미지 게시는 정상적으로 수행하고 중앙 배포 호출만 건너뛴다. 중앙 Workflow 또는 App 구성이 준비되지 않은 동안에는 위 Variable과 Secret을 등록하지 않는다.

GitHub App `catchnext-deployment-dispatcher`는 `catchNextMoving/deployment` 저장소에 설치하고 Repository permission `Actions: write`를 부여한다. 호출 대상은 다음과 같다.

```text
POST /repos/catchNextMoving/deployment/actions/workflows/deploy-service.yml/dispatches
ref: main
```

## 역할 경계

이 저장소는 테스트, 애플리케이션 이미지 생성, GHCR 게시 및 중앙 Workflow 호출까지만 담당한다. 운영 Docker Compose, PostgreSQL migration 실행 순서, Nginx 전환, health 판정, Blue/Green 및 롤백은 중앙 `deployment` 저장소가 담당한다.

- `weasel-api`: Blue/Green 배포 대상
- `weasel-batch`: 단일 인스턴스 교체 대상이며 Blue와 Green에서 동시에 실행하지 않는다.
