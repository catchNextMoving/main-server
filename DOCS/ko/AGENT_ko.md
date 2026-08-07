# AGENT_CONTEXT

- 프로젝트명: `catchnexttrading`
- 현재 코드베이스: `weasel`
- 이 프로젝트는 다국어 지원을 계획하며, 현재는 한국어(`ko`)와 영어(`en`)를 지원한다.

## 1) 프로젝트 개요
`catchnexttrading`은 사용자가 업로드한 차트 이미지와 유사한 과거 차트 패턴을 찾아주는 서비스다.

사용자는 차트 스크린샷을 업로드하고, 시스템은 차트의 상태와 흐름을 분석한 뒤 Binance 과거 시장 데이터에서 유사한 움직임 구간을 검색한다.

핵심 목표는 단순 매매 알림이 아니다. 차트 데이터를 기반으로 유사한 과거 패턴을 찾고, 해당 패턴 이후 어떤 움직임이 있었는지 참고할 수 있게 하는 것이다.

현재 아키텍처:

- Spring Boot API 서버 (`weasel-api`)
- Spring Boot batch 서버 (`weasel-batch`)
- Spring Boot 공통 core 모듈 (`weasel-core`)
- React 기반 프론트엔드
- Python 기반 데이터 분석 / AI 서버

Spring Boot API 서버는 REST API, 인증, 사용자-facing 비즈니스 로직, 프론트엔드 연동을 담당한다.

Spring Boot batch 서버는 Binance 과거 시장 데이터 수집과 오프라인 job을 담당한다.

공통 core 모듈은 공통 도메인 모델, 영속성 모델, repository, 공유 Flyway migration을 담는다.

Python 서버는 차트 이미지 분석, 패턴 추출, 데이터 분석, 유사도 계산을 담당한다.
필요에 따라 OpenCV, NumPy, PyTorch 같은 라이브러리를 사용할 수 있다.

프론트엔드는 React + TypeScript + Vite 기반이며, 차트 업로드, 검색 요청, 결과 시각화, 상호작용 UI를 담당한다.

서비스 정체성: "Historical Crypto Chart Similarity Search"

## 2) 디렉터리 메모
- `weasel-api/src/main`: API 서버 애플리케이션 코드
- `weasel-batch/src/main`: batch 서버 애플리케이션 코드
- `weasel-core/src/main`: 공통 도메인과 영속성 코드

## 3) 현재 상태
- 완료:
  - 백엔드 멀티모듈 구조 도입: `weasel-api`, `weasel-batch`, `weasel-core`
  - Google OAuth 세션 로그인과 `/api/v1/auth/me` / `/api/v1/auth/logout`
  - 사용자 계정, 토큰 지갑/원장, 한국 PortOne 본인인증 기반 구조
  - 마켓 데이터 스키마, Binance 과거 캔들 수집 기반, 마켓 조회 API
  - 차트 검색 요청 저장, 검색엔진 progressive 호출, SSE/polling 응답 기반 구조
- 진행 중:
  - Binance 배치 운영 안정화와 파생 캔들 집계 확장
  - 프론트 차트 화면과 백엔드 마켓 데이터 API 연동
- 보류 / 대기:
  - PortOne 실제 본인인증 검증은 사업자 등록 및 채널 계약 전까지 보류
  - 전체 테스트는 명시된 `TEST_DB_*`를 우선 사용하고 로컬 Gradle 실행에서는 루트 `.env`의 `DB_LOCAL_*`를 자동으로 사용한다. 해당 PostgreSQL은 실행 중이어야 한다.
  - 검색 품질의 최종 검증은 분석 서버 live 연동과 검색 feature 데이터 상태에 의존한다.

## 4) 개발 규칙
- 기존 코드 스타일과 패턴을 우선한다.
- 요청 범위를 벗어난 리팩터링은 명시적 합의 없이 진행하지 않는다.
- 가능하면 코드 변경과 함께 테스트를 추가하거나 갱신한다.
- 중요한 결정의 근거는 PR 또는 commit message에 남긴다.
- 커밋 메시지는 영어 prefix를 반드시 쓰고, 커밋 내용은 한글로 작성한다.
  예: `feat: 이미지 리사이징 저장 정책 추가`

## 5) 문서 작성 규칙
- 문서는 현재 상태, 확정된 정책, 구조, 다음 작업을 중심으로 작성한다.
- 단순 변경 이력은 필요한 맥락이 아니면 기록하지 않는다.
- `SESSION_HANDOFF`는 다음 작업자가 바로 이어받는 데 필요한 현재 상태, 보류 사유, 남은 작업만 간결하게 담는다.
- 구현 세부사항은 관련 도메인 문서에 정리하고 handoff에 중복하지 않는다.
- 코드나 DB 구조 자체가 이미 명확히 말해주는 내용은 문서에서 반복 설명하지 않는다.

## 6) Agent 작업 원칙
- 요구사항이 불명확하면 추측하지 말고 먼저 질문한다.
- 변경 전 영향 범위를 확인하고, 변경 후 검증 결과를 공유한다.
- 막히거나 실패하면 원인과 대안 1~2개를 제시한다.
