# AGENT_CONTEXT 해석본

- 프로젝트명: `catchnexttrading`
- 이 코드베이스: `weasel`
- 이 프로젝트는 다국어 지원을 전제로 한다. 현재 지원 언어는 한국어(`ko`)와 영어(`en`)다.

## 1) 프로젝트 개요
`catchnexttrading`은 사용자가 업로드한 차트 이미지와 유사한 과거 차트 패턴을 찾는 서비스다.

사용자가 차트 스크린샷을 업로드하면, 시스템은 차트의 상태와 흐름을 분석하고, 과거 Binance 마켓 데이터에서 비슷한 움직임을 보인 구간을 검색한다.

핵심 목표는 단순한 매매 알림을 제공하는 것이 아니다.  
차트 데이터에서 유사한 과거 패턴을 찾아, 해당 패턴 이후 어떤 움직임이 이어졌는지 참고할 수 있게 하는 것이다.

현재 아키텍처는 다음과 같다.

- Spring Boot API 서버: `weasel-api`
- Spring Boot batch 서버: `weasel-batch`
- 공용 backend core 모듈: `weasel-core`
- React 기반 frontend
- Python 기반 데이터 분석 / AI 서버

Spring Boot API 서버는 REST API, 인증, 사용자-facing 비즈니스 로직, frontend 연동을 담당한다.

Spring Boot batch 서버는 과거 Binance 마켓 데이터 수집과 기타 offline job을 담당한다.

공용 core 모듈은 공통 domain model, persistence model, repository, Flyway migration을 포함한다.

Python 서버는 차트 이미지 분석, 패턴 추출, 데이터 분석, 유사도 계산을 담당한다.  
OpenCV, NumPy, PyTorch 같은 라이브러리를 사용할 수 있다.

Frontend는 React + TypeScript + Vite로 구성되어 있으며, 차트 업로드, 검색 요청, 결과 시각화, interaction UI를 담당한다.

서비스 정체성: "Historical Crypto Chart Similarity Search"

## 2) 디렉터리 메모
- `weasel-api/src/main`: API 서버 애플리케이션 코드
- `weasel-batch/src/main`: batch 서버 애플리케이션 코드
- `weasel-core/src/main`: 공용 domain 및 persistence 코드

## 3) 현재 상태 (수시로 갱신)
완료:

- Backend multi-module 구조: `weasel-api`, `weasel-batch`, `weasel-core`
- Google OAuth session login 및 `/api/v1/auth/me`, `/api/v1/auth/logout`
- User account, credit wallet/ledger, 한국 PortOne 본인인증 기반
- Market data schema, Binance 과거 candle ingestion 기반, market read API
- Chart search orchestration 기반:
  - chat/search request persistence
  - search-engine HTTP client
  - progressive `/input-pattern`, `/results` 호출
  - SSE/polling response
  - 임시 고품질 analysis image handoff

진행 중:

- Binance batch 운영 안정화 및 파생 candle aggregation 확장
- Frontend chart와 backend market data API 연동
- Search-engine live integration 검증 및 fixed-window feature generation 안정화

Blocked / Pending:

- 실제 PortOne 인증은 사업자 등록 및 channel 계약 대기 중
- 전체 테스트는 명시된 `TEST_DB_*` 환경변수를 우선 사용하고, 로컬 Gradle 실행에서는 루트 `.env`의 `DB_LOCAL_*`를 자동으로 사용한다. 해당 PostgreSQL 인스턴스는 실행 중이어야 한다.
- 전체 검색 품질은 Python search-engine의 이미지 분석, feature extraction, ranking, live smoke test 구현에 의존

## 4) 개발 규칙
- 기존 코드 스타일과 패턴을 우선한다.
- 명시적 합의 없이 범위 밖 refactor를 하지 않는다.
- 가능하면 코드 변경과 함께 테스트를 추가하거나 갱신한다.
- unused import, 죽은 helper, 오래된 branch, 기타 미사용 코드는 나중으로 미루지 말고 제거한다.
- module/service 간 로직 중복을 피한다. 같은 동작이 여러 곳에서 필요하면 shared utility/helper로 추출하되, 추상화 범위는 작고 기존 패턴과 일관되게 유지한다.

## 5) 커밋 규칙
- commit message는 영어 prefix와 한국어 본문을 사용한다.
  - 예: `feat: <한국어 요약>`
- commit에 추가 설명이 필요하면 chronological work log가 아니라 주요 내용 요약 형태로 여러 `-m` paragraph를 사용한다.
- 작업 내역을 여러 commit으로 나누는 것이 맞으면, 응집도 있는 변경 단위끼리 분리해서 commit한다.

## 6) 문서 규칙
- 문서는 현재 상태, 확정된 정책, 구조, 다음 작업에 집중한다.
- "X를 추가/이동/이름 변경했다" 같은 일상적인 변경 이력은 필요한 맥락이 아니면 기록하지 않는다.
- `SESSION_HANDOFF`는 간결하게 유지하고, 현재 상태, 보류 사유, 다음 사람이 이어받기 위해 필요한 남은 작업만 담는다.
- 구현 상세는 handoff에 중복하지 말고 관련 domain 문서에 둔다.
- 코드나 DB 구조 자체로 이미 의미가 드러나는 경우, 같은 설명을 문서에서 반복하지 않는다.

## 7) Agent 작업 원칙
- 요구사항이 불명확하면 추정하지 말고 먼저 질문한다.
- 변경 전 영향 범위를 확인하고, 변경 후 검증 결과를 공유한다.
- 막히거나 실패하면 원인과 1~2개의 대안을 제시한다.
- 임시방편에서 멈추지 않는다. 먼저 root cause와 관련 contract/specification을 파악한 뒤 근본 동작을 수정한다.
- 임시 workaround가 불가피하면 명확히 표시하고, 이후 proper fix를 follow-up으로 남긴다.

## 8) 언어 메모
이 프로젝트의 협업과 작업 논의는 대부분 한국어로 진행된다.

원문 `AGENT.md`가 영어로 작성된 이유는 AI agent가 작업 전에 일관되게 파싱하고 해석하기 쉽게 하기 위해서다.
