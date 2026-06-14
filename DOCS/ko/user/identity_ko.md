# USER_IDENTITY

## 목적
사용자 본인인증 도메인을 정리한다.

코드 위치:

```text
weasel-api/src/main/java/wcwdfu/weasel/user/identity
weasel-core/src/main/java/wcwdfu/weasel/user/identity
```

## 주요 클래스
- `domain/UserIdentityVerification.java`
  - 본인인증 공통 정보.
  - `jurisdictionCode`, `verificationType`, `status`, `provider`, `providerRef`를 저장한다.
- `domain/IdentityVerificationDetailKr.java`
  - 한국 본인인증 상세 정보.
  - `phoneE164`, `phoneHash`, `ciHash`, `diHash`, `carrier`를 저장한다.
- `service/KrIdentityVerificationService.java`
  - API 모듈 서비스.
  - PortOne 한국 본인인증 완료 처리.
  - `ciHash` 기준 기존 인증 이력 확인.
  - 신규 동일인 인증이면 `TRIAL_GRANT +3` 지급.
- `infra/PortOneIdentityVerificationClient.java`
  - API 모듈 인프라.
  - PortOne REST API로 인증 결과를 조회한다.
- `service/IdentityHashService.java`
  - API 모듈 서비스.
  - `CI`, `DI`, 전화번호를 HMAC-SHA256으로 해시한다.

## DB 테이블
- `user_identity_verification`
- `identity_verification_detail_kr`

주요 제약:
- `user_identity_verification.provider, provider_ref` unique
- `identity_verification_detail_kr.verification_id` unique
- `identity_verification_detail_kr.ci_hash` unique
- `identity_verification_detail_kr.phone_hash` index

## 한국 본인인증 정책
- 동일인 판정 기준은 `ci_hash`다.
- 무료 체험 중복 방지 기준도 `ci_hash`다.
- CI 1개당 무료 체험 토큰은 최초 1회만 지급한다.
- `phone_hash`는 조회/감사용 보조값이며 unique 제약을 걸지 않는다.
- 프론트의 인증 성공 결과를 신뢰하지 않고, 백엔드가 PortOne REST API로 인증 결과를 직접 조회한다.
- 본인인증 준비 단계에서 `PENDING` 인증건을 생성하고, 완료 단계에서 현재 로그인 사용자와 인증건 소유자를 대조한다.

## API
### 본인인증 준비
```text
POST /api/v1/identity-verifications/kr/portone/prepare
```

응답:

```json
{
  "storeId": "...",
  "channelKey": "...",
  "identityVerificationId": "identity-verification-..."
}
```

### 본인인증 완료
```text
POST /api/v1/identity-verifications/kr/portone/complete
```

요청:

```json
{
  "identityVerificationId": "identity-verification-..."
}
```

## 환경변수
```properties
PORTONE_API_SECRET=...
PORTONE_STORE_ID=...
PORTONE_IDENTITY_CHANNEL_KEY=...
IDENTITY_HASH_SECRET=...
```

## 남은 작업
- PortOne 실제 응답 필드 최종 검증. 사업자 등록 및 PortOne 채널 계약 전까지 보류한다.
- 본인인증 실패/만료의 도메인 응답 세분화.
- 무료 체험 지급 리스크 판단 로직.
- 글로벌 확장 시 국가별 상세 테이블 추가.
