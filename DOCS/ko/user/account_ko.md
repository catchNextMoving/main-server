# USER_ACCOUNT

## 목적
사용자 계정 도메인을 정리한다.

코드 위치:

```text
weasel-core/src/main/java/wcwdfu/weasel/user/account
```

## 주요 클래스
- `domain/UserAccount.java`
  - 사용자 핵심 계정 정보.
  - Google 식별자, 이메일, 닉네임, 이름, 프로필 이미지, 상태, 권한, 마지막 로그인 시각을 저장한다.
- `domain/UserStatus.java`
  - `ACTIVE`: 정상 계정.
  - `DORMANT`: 장기 비활성 휴면 계정.
  - `SUSPENDED`: 운영 정책상 정지된 계정.
  - `DELETED`: 탈퇴 또는 삭제 처리된 계정.
- `domain/UserRole.java`
  - `USER`, `ADMIN`.
- `infra/UserAccountRepository.java`
  - `googleSub` 기준 사용자 조회.
- `service/UserAccountService.java`
  - Google OAuth 로그인 성공 시 사용자 upsert.
  - 신규 사용자 생성 시 기본 토큰 지갑을 함께 생성한다.

## DB 테이블
- `user_account`

주요 제약:
- `google_sub` unique
- `email` unique
- `status` check: `ACTIVE`, `DORMANT`, `SUSPENDED`, `DELETED`
- `role` check: `USER`, `ADMIN`

## 인증과의 관계
`auth` 패키지는 OAuth 로그인 흐름만 담당한다.

실제 사용자 생성/갱신은 `UserAccountService.upsertGoogleUser(...)`가 담당한다.

## 현재 API
- `GET /api/v1/auth/me`
  - 로그인된 사용자의 기본 프로필, 토큰 잔액, 본인인증 상태를 반환한다.

## 남은 작업
- 휴면 계정 전환 정책.
- 탈퇴/삭제 정책.
- 정지 계정 로그인/사용 제한 정책.
- `/me` 응답에 계정 `role`, `status`를 노출할지 결정.
