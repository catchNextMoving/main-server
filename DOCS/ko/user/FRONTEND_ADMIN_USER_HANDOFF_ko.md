# 프론트 전달 프롬프트

기존 `/admin/users`를 사용자 통계·목록 화면으로 확장해줘. 백엔드 계약은 `DOCS/ko/user/admin-user-directory_ko.md`를 참고해.

- `GET /api/v1/admin/users/statistics`의 `loginUserCountLast7Days`, `loginUserCountLast30Days`, `newUserCountLast7Days`, `totalUserCount`를 통계 카드로 표시하고 `asOf`를 조회 기준 시각으로 안내해. 접속 통계 표기는 **최근 7일/30일 로그인 유저**로 해.
- 기존 `GET /api/v1/admin/users?query=&page=1&size=20` 목록에 `status`, `createdAt`, `lastLoginAt`, `searchRequestCount`, `communityPostCount`, `communityCommentCount`를 표시해. 검색 횟수는 실패·취소 포함 접수 건수이고, 글·댓글은 삭제된 내용이 제외된 수야.
- 최근 7일/30일 로그인 유저 정보는 목록 API의 `lastLoginFrom`·`lastLoginTo`로 조회해. 통계 `asOf`를 끝으로, 7일/30일 전을 시작으로 전달하고 페이지 이동 중 같은 기간을 유지해. 검색과 기간은 함께 적용되고 합계·페이지 수도 필터 기준이야. 현재 페이지의 사용자만 프론트에서 걸러내지 마.
- 기존 검색·페이지 이동·두 요금제·매매일지 권한 관리와 관리자 접근 제어, 관리자 화면의 언어·표시 정책을 유지하고 로딩·오류·빈 목록·0건 표시를 지원해.

전체 통계는 목록 검색과 무관하며 관리자·테스트·탈퇴 상태 계정도 포함해. 최근 활동 시각 기록이나 접속 추적, 이용 횟수순 정렬은 추가하지 마. 기존 관리자 화면 테스트와 새 계약 테스트를 갱신해.
