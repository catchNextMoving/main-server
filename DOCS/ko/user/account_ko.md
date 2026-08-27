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
  - Google 식별자, 이메일, 서비스 닉네임, Google 이름, 결제 연락처, 프로필 이미지, 상태, 권한, 마지막 로그인 시각을 저장한다.
  - 닉네임 변경은 마지막 변경 후 7일이 지난 뒤 가능하다.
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
- `nickname`: 공백을 포함할 수 있는 1~15자이며 대소문자를 구분하지 않고 유일하다. 신규 가입 시 이메일의 `@` 앞부분을 최대 15자까지 사용하고, 이미 사용 중이면 15자 범위에서 숫자 suffix를 붙인다.
- `contact_phone_e164`: nullable, 국가별 번호 체계 검증을 통과하고 E.164로 정규화된 비인증 결제 연락처.
- `nickname_changed_at`: 사용자가 마지막으로 닉네임을 변경한 시각. 초기 기본값은 변경 횟수에 포함하지 않는다.
- `status` check: `ACTIVE`, `DORMANT`, `SUSPENDED`, `DELETED`
- `role` check: `USER`, `ADMIN`

## 인증과의 관계
`auth` 패키지는 OAuth 로그인 흐름만 담당한다.

실제 사용자 생성/갱신은 `UserAccountService.upsertGoogleUser(...)`가 담당한다.
Google 재로그인 시 이메일, 이름, 프로필 이미지는 갱신하지만 서비스 닉네임은 덮어쓰지 않는다.

## 현재 API
- `GET /api/v1/auth/me`
  - 로그인된 사용자의 기본 프로필, 결제 연락처, 닉네임 다음 변경 가능 시각, 토큰 잔액, 본인인증 상태를 반환한다.
- `PATCH /api/v1/auth/me`
  - `nickname`과 `phoneNumber` 중 하나 이상을 수정한다.
  - 닉네임은 7일에 한 번 변경할 수 있다. 중복 닉네임은 `409 NICKNAME_ALREADY_EXISTS`로 거절하며 변경 주기를 소비하지 않는다. 연락처 변경에는 별도 본인인증을 요구하지 않는다.

`contact_phone_e164`는 KG이니시스 결제 요청에 전달하는 구매자 연락처다. PortOne 본인인증으로
저장하는 `identity_verification_detail_kr.phone_e164`와 목적과 신뢰 수준이 다르므로 서로 대체하거나
인증된 값으로 간주하지 않는다.

## 남은 작업
- 휴면 계정 전환 정책.
- 탈퇴/삭제 정책.
- 정지 계정 로그인/사용 제한 정책.
