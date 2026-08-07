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
