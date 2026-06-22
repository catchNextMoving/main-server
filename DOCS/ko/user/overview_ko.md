# 사용자 도메인 개요

## 목적
사용자 도메인 문서의 인덱스 문서입니다.

## 상세 문서
- `DOCS/ko/user/account_ko.md`
  - 사용자 계정, Google OAuth 사용자 upsert, 계정 상태와 권한.
- `DOCS/ko/user/identity_ko.md`
  - 한국 PortOne 본인인증, CI 기반 동일인 판정, 무료 체험 중복 방지.
- `DOCS/ko/user/credit_ko.md`
  - 토큰 지갑, 토큰 원장, 무료 지급, 검색 차감, 결제 충전 기록.
- `DOCS/ko/payment/payment_ko.md`
  - 결제, 충전, 취소, 환불 도메인 설계 방향.

## 관련 문서
- `DOCS/ko/auth/AUTH_AND_TRIAL_POLICY_ko.md`
- `DOCS/ko/auth/front/FRONTEND_AUTH_INTEGRATION_ko.md`
- `DOCS/ko/SESSION_HANDOFF_ko.md`

## 현재 핵심 정책
- 신규 회원의 최초 토큰 잔액은 0이다.
- 무료 체험 토큰 3개는 회원가입 즉시 지급하지 않는다.
- 한국 본인인증 완료 후 `identity_verification_detail_kr.ci_hash`가 최초인 경우에만 `TRIAL_GRANT +3`을 지급한다.
- 무료 체험 지급 정책은 CI 1개당 1회로 확정한다.
- `phone_hash`는 조회와 감사 보조값이며, 동일인 판정 기준으로 사용하지 않는다.
- 결제 거래 기록과 토큰 원장 기록은 분리한다.
