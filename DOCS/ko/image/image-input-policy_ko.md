# 이미지 입력 정책

## 목적
차트 이미지 검색 요청에서 필요한 검증과 누락 정보 처리 흐름을 정의합니다.

## 메타데이터 정책
이미지 검색은 이미지와 선택적 설명만으로 시작할 수 있습니다. 메타데이터는 선택된 검색 범위 옵션이 해당 값을 필요로 할 때만 필수입니다.

시스템은 이미지, 사용자 텍스트, 차트 컨텍스트, 추가 사용자 입력에서 아래 값을 확보할 수 있습니다.

- `symbol` 예: `BTCUSDT`
- `timeframe` 예: `1h`, `4h`, `1d`
- `asset_class` 예: crypto, equity, forex
- `instrument_type` 예: spot_pair, perpetual_future, common_stock
- `product_form` 예: cash, derivative, unknown

## 검색 범위 옵션
프론트는 `contentJson.searchPreferences`에 아래 검색 범위 옵션을 보낼 수 있습니다.

```text
timeframeMode: ANY_TIMEFRAME | EXACT_TIMEFRAME | SAME_TIME_UNIT
symbolMode: ANY_SYMBOL | SAME_SYMBOL_ONLY
assetScope: ANY_ASSET_CLASS | SAME_ASSET_CLASS
instrumentTypeScope: ANY | SAME_INSTRUMENT_TYPE
productFormScope: ANY | SAME_PRODUCT_FORM
```

Spring API는 확정된 값을 검색엔진 요청의 `search_options.filters`로 전달합니다.

```text
timeframe_mode
symbol_mode
asset_scope
instrument_type_scope
product_form_scope
```

## 검증 규칙
- `ANY_SYMBOL`, `ANY_TIMEFRAME`, `ANY_ASSET_CLASS`, `ANY`는 검색 전 메타데이터 확정을 요구하지 않는다.
- `SAME_SYMBOL_ONLY`는 query `symbol`이 필요하다.
- `EXACT_TIMEFRAME`은 query `timeframe`이 필요하다.
- `SAME_TIME_UNIT`은 query timeframe의 시간 단위가 필요하다.
- `SAME_ASSET_CLASS`는 query 자산군이 필요하다.
- `SAME_INSTRUMENT_TYPE`은 query 상품 유형이 필요하다.
- `SAME_PRODUCT_FORM`은 query 현물·파생 상위 형태가 필요하다.
- 선택된 범위 옵션에 필요한 메타데이터가 없거나 불확실하면 검색 범위를 조용히 전체로 넓히지 않는다. `needs_clarification` 또는 대응 누락 필드 오류를 반환한다.

## 차트 인식 불가 이미지
- 검색엔진의 로컬 검증에서 캔들 구조를 인식하지 못하면 HTTP 200 `status=needs_clarification`, `warnings[].code=image_replacement_required`, `missing_fields=["image"]`를 반환한다. warning message가 있더라도 내부 진단 정보일 뿐 사용자 표시 계약이 아니며, 프론트는 구조화된 코드를 현재 언어로 변환한다.
- 메인서버는 이를 `NEEDS_INPUT` / `IMAGE_REPLACEMENT_REQUIRED`로 전달하고 `/results` 호출과 검색 재시도를 중단한다. 진행 가능한 체크포인트나 결과를 보관하지 않는다.
- 비동기 검증 전에는 이미지가 이미 저장되어 있으므로, 거절된 검색 이미지의 표시본·미리보기와 분석 임시본을 삭제한다. 요청·메시지·첨부 메타데이터 행은 참조 무결성과 정리 재시도를 위해 남기며 이미지 바이트는 보관하지 않는다.
- 거절 여부는 첨부 메타데이터에 저장하고 첨부 조회와 대화 이력 표시를 즉시 차단한다. 파일 삭제 실패 시 거절 상태를 유지하고 기존 주기적 정리에서 삭제만 재시도한다. 삭제 확인 전에는 완료 표시를 남기지 않는다.
- 사용자가 새 이미지를 첨부해 새 검색을 시작한다. 일반 메타데이터 부족 응답은 이 삭제 정책의 대상이 아니다.

## 누락 정보 처리 흐름
필수 정보가 누락된 경우:

1. 사용자에게 입력 폼 또는 입력 요청을 반환한다.
2. 누락된 필드만 요청한다.
3. 사용자 입력을 받는다.
4. 형식과 허용값을 검증한다.
5. 검증 통과 후 검색을 진행한다.

## 충돌 처리
- 사용자 입력과 이미지 추출값이 충돌하면 검색 전에 사용자 확인을 요구한다.
- 사용자가 확인한 값을 최종 입력값으로 사용한다.

## UX/응답 정책
- 오류와 누락 메시지는 명확하고 바로 행동 가능해야 한다.
- 메타데이터 누락을 일반 실패 메시지로 처리하지 않는다.
- 요청/응답 UI에서 현재 선택된 검색 범위를 명확히 표시한다.

## 로깅/추적
- 메타데이터 출처가 이미지 추출인지 사용자 입력인지 기록한다.
- 누락 필드 fallback 발생 이력을 기록한다.
