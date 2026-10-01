# 이미지 입력 정책

## 목적
차트 이미지 검색 요청에서 필요한 검증과 누락 정보 처리 흐름을 정의합니다.

## 분석 이미지 바이트 정책

첫 번째 검색 첨부 이미지에는 표시용·미리보기용 JPEG와 별도로 임시 analysis artifact를 만든다. JPEG/PNG 디코딩 검증을 통과하고 EXIF 방향 변환이 필요하지 않으며, 긴 변이 `analysis-long-edge`(기본 4096px) 이하이고 용량이 `analysis-max-bytes`(기본 8MiB) 이하이면 업로드 바이트를 그대로 보존한다. 제한과 같은 값도 허용한다. PNG 투명도, metadata, 기존 JPEG 압축을 유지한다.

선언한 MIME과 디코딩한 실제 형식이 일치해야 한다. 미지원 형식, MIME 불일치, animated PNG, 디코딩 실패, `max-image-bytes`(기본 8MiB)를 넘는 업로드, `max-pixel-count`(기본 16,000,000픽셀)를 넘는 이미지는 거절한다. 픽셀을 디코딩하기 전에 헤더의 크기를 검증한다. 업로드 제한은 변환 기준이 아니라 거절 기준이다.

JPEG APP1 EXIF와 PNG `eXIf`의 방향 값 2–8은 미러링을 포함하여 픽셀 방향을 정규화한다. 이런 이미지나 업로드 제한 내에서 분석 크기·용량 제한만 초과한 이미지는 JPEG 변환 경로를 사용한다. 방향 정규화 후 업스케일 없이 축소하고, 투명 영역은 흰 배경에 합성하며, 설정 품질(기본 95, fallback 92/90)로 인코딩한다. 긴 변 fallback 후보 3072/2560/2048도 설정한 분석 크기 상한을 넘지 않는다. 분석 용량 제한에 맞는 후보가 없으면 업로드를 거절한다. 변환한 분석 이미지에서만 metadata가 제거된다. 표시용·미리보기용의 크기·압축·방향 정규화·metadata 제거 정책은 각각 적용한다.

보존한 PNG는 `analysis-images/{yyyy}/{MM}/{userId}/{attachmentUuid}/analysis.png`, JPEG와 변환 이미지는 `analysis.jpg`로 저장한다. `analysis_image_json`에는 실제 파일명·MIME·바이트 수·크기·SHA-256을 기록한다. 검색 job은 참조된 바이트를 multipart `image` part로 재인코딩 없이 전달하며, HTTP 재시도에서도 동일한 바이트와 단계별 idempotency key를 사용한다. 영구 raw/debug 저장을 활성화하지 않는다.

기존 `analysis.jpg` 참조는 migration 없이 처리한다. analysis 참조가 없거나 논리적으로 삭제되었으면 display fallback을 사용한다. 참조가 있는 파일이 디스크에서 갑자기 없어지면 압축된 display로 바꾸지 않고 로딩 실패로 처리한다. 완료·추가 입력·실패·취소·복구 시 기존 analysis best-effort 삭제 경로를 유지한다. 일반 검색 기록에서는 display/preview를 유지하고, 이미지 거절이나 채팅 삭제 시 해당 파일도 정리한다. 저장 실패 시 이미 작성한 파일을 정리한다.

회귀 테스트는 로컬 HTTP 수신 서버에서 원본·저장 파일·multipart 이미지 바이트를 최초 요청과 두 번의 재시도까지 비교한다. 선택적인 로컬 원본 파일 검증은 실제 검색엔진을 실행하거나 캔들 추출 품질을 검증하지 않는다.

```powershell
.\gradlew.bat :weasel-api:largeTest --tests '*ChartSearchAnalysisImageDeliveryTest' '-PanalysisImageFixtureDir=C:\path\to\charts' --console=plain
```

해당 디렉터리에 `test1.jpg`, `test2.jpg`가 있어야 한다. 테스트 파일은 로컬에서 읽으며 저장소에 추가하지 않는다. 이 속성이 없으면 선택적 테스트를 건너뛴다.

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
