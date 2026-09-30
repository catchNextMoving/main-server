# Image Session Handoff

이 문서는 새 세션에서 이미지 리사이징/저장 정책만 이어서 작업하기 위한 handoff다.

## 목표
```text
조건을 만족하는 차트 분석 이미지의 원본 바이트를 보존한다.
표시용·미리보기용 이미지는 UI와 장기 보관 비용을 위해 압축한다.
```

## 확정 정책
```text
raw original: 기본 영구 저장 안 함; 조건을 만족하면 임시 analysis에 원본 바이트 보존
display: 저장
preview: 저장
analysis: 비동기 검색 job용 임시 저장, 사용 후 best-effort 삭제
```

기본 장기 저장 파일은 2개다.

```text
display -> 사용자가 나중에 다시 볼 이미지
preview -> 채팅 UI 썸네일
```

## Variant 기준
```text
display
- long edge 후보: 1920px -> 1600px -> 1280px
- JPEG quality 후보: 86 -> 82 -> 78 -> 74
- target size: 500KB
- hard max size: 700KB
- 업스케일 금지
- metadata 제거
- 로컬 파일 시스템 저장

preview
- long edge 후보: 512px -> 384px
- JPEG quality 후보: 76 -> 70 -> 64
- target size: 100KB
- hard max size: 150KB
- 업스케일 금지
- metadata 제거
- 로컬 파일 시스템 저장

analysis
- long edge max: 4096px
- 조건을 만족하는 JPEG/PNG 바이트 보존; 방향 변환이나 분석 제한 때문에 필요한 경우에만 변환
- 변환 JPEG quality: 95, fallback 92/90
- hard max size: 기본 8MB
- 업스케일 금지
- analysis-images 임시 고품질 analysis artifact로 저장
- 검색엔진 서버에 multipart/bytes로 전달
- 검색 job이 더 이상 이미지를 필요로 하지 않으면 삭제
```

[분석 이미지 바이트 정책](image-input-policy_ko.md#분석-이미지-바이트-정책)에 검증·방향 정규화·변환·전송·재시도·호환 기준을 정의한다.

## 업로드 검증
```text
허용 MIME: image/png, image/jpeg
max file size: 8MB
max pixel count: 16MP
animated image: 거부
decode 실패: 400
```

## 처리 순서
```text
1. multipart 이미지 수신
2. MIME / 용량 / pixel count 검증
3. 이미지 decode
4. display/preview와 변환 analysis의 EXIF orientation 정규화
5. 생성한 JPEG 변형에서만 metadata 제거
6. display 생성
7. preview 생성
8. 첫 번째 검색 이미지용 analysis 임시 이미지 생성
9. 로컬 파일 시스템에 display/preview 저장
10. chat_attachment 1 row 저장
11. variant 정보는 metadataJson에 저장
12. chart_search_request.analysis_image_json에 analysis 임시 이미지 참조 저장
13. 검색 job이 analysis 이미지를 사용한 뒤 임시 이미지 삭제
```

## DB 저장 방식
사용자 업로드 이미지 1개는 `chat_attachment` 1 row다.

```text
chat_attachment.storageKey -> display 대표 파일
chat_attachment.metadataJson.variants.preview -> preview 파일
chart_search_request.analysis_image_json -> 검색엔진 입력용 임시 이미지 참조
```

예시:

```json
{
  "source": {
    "originalFilename": "chart.png",
    "originalMimeType": "image/png",
    "originalFileSizeBytes": 4823100,
    "originalWidth": 3024,
    "originalHeight": 1728
  },
  "variants": {
    "display": {
      "storageKey": "chat-attachments/2026/05/1/uuid/display.jpg",
      "mimeType": "image/jpeg",
      "width": 1920,
      "height": 1097,
      "fileSizeBytes": 400000,
      "sha256": "..."
    },
    "preview": {
      "storageKey": "chat-attachments/2026/05/1/uuid/preview.jpg",
      "mimeType": "image/jpeg",
      "width": 512,
      "height": 293,
      "fileSizeBytes": 52000,
      "sha256": "..."
    }
  }
}
```

## Storage Key
```text
chat-attachments/{yyyy}/{MM}/{userId}/{attachmentUuid}/display.jpg
chat-attachments/{yyyy}/{MM}/{userId}/{attachmentUuid}/preview.jpg
analysis-images/{yyyy}/{MM}/{userId}/{attachmentUuid}/analysis.{jpg|png}
```

영구 raw/debug 저장은 구현되어 있지 않다. 원본 바이트는 조건을 만족하는 임시 analysis artifact에만 보존한다.

## 설정값
```properties
app.chat.attachment-storage.type=local
app.chat.attachment-storage.display-long-edge=1920
app.chat.attachment-storage.display-jpeg-quality=86
app.chat.attachment-storage.display-target-bytes=512000
app.chat.attachment-storage.display-max-bytes=716800
app.chat.attachment-storage.preview-long-edge=512
app.chat.attachment-storage.preview-jpeg-quality=76
app.chat.attachment-storage.preview-target-bytes=102400
app.chat.attachment-storage.preview-max-bytes=153600
app.chat.attachment-storage.analysis-long-edge=4096
app.chat.attachment-storage.analysis-jpeg-quality=95
app.chat.attachment-storage.analysis-max-bytes=8388608
app.chat.attachment-storage.max-image-bytes=8388608
app.chat.attachment-storage.max-pixel-count=16000000
```

## 다음 구현 작업
1. 온프레미스 배포에서는 블루/그린 컨테이너가 같은 호스트 SSD 경로를 마운트한다.
2. 실제 검색엔진 서버를 띄운 E2E smoke test로 analysis 이미지 전송과 추출 품질을 검증한다. 로컬 HTTP 바이트 일치는 회귀 테스트로 검증한다.
3. 운영 저장 경로의 백업·복구와 누락 임시 파일 정리를 검증한다.

## 주의
전체 검색 흐름과 메타데이터 규칙은 `DOCS/*/search/SESSION_HANDOFF*`와 `chart-search-pipeline*` 기준으로 본다.
