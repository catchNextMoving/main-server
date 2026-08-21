# Image Session Handoff

This document is the handoff for continuing only image resizing/storage policy work in a new session.

## Goal
```text
Compress uploaded chart images without hurting search quality.
Separate UI display cost from long-term stored image quality.
```

## Decisions
```text
raw original: not stored by default
display: stored
preview: stored
analysis: temporarily stored for the async search job, then deleted best-effort after use
```

Default long-term stored files per upload: 2.

```text
display -> image the user can view later
preview -> chat UI thumbnail
```

## Variant Policy
```text
display
- long edge candidates: 1920px -> 1600px -> 1280px
- JPEG quality candidates: 86 -> 82 -> 78 -> 74
- target size: 500KB
- hard max size: 700KB
- no upscale
- strip metadata
- store on the local filesystem

preview
- long edge candidates: 512px -> 384px
- JPEG quality candidates: 76 -> 70 -> 64
- target size: 100KB
- hard max size: 150KB
- no upscale
- strip metadata
- store on the local filesystem

analysis
- long edge max: 4096px
- JPEG quality: 95, with fallback candidates only when the max-byte budget is exceeded
- hard max size: 8MB by default
- no upscale
- store as a temporary high-quality analysis artifact
- send to the search engine server as multipart/bytes
- delete after the search job no longer needs the image
```

## Upload Validation
```text
allowed MIME: image/png, image/jpeg
max file size: 8MB
max pixel count: 16MP
animated image: reject
decode failure: 400
```

## Processing Flow
```text
1. Receive multipart image
2. Validate MIME / file size / pixel count
3. Decode image
4. Normalize EXIF orientation
5. Strip metadata
6. Generate display
7. Generate preview
8. Generate temporary analysis image for the first search image
9. Store display/preview on the local filesystem
10. Store 1 chat_attachment row
11. Store variant info in metadataJson
12. Store the temporary analysis image reference on chart_search_request.analysis_image_json
13. Delete the temporary analysis image after the search job uses it
```

## DB Storage
One uploaded user image is one `chat_attachment` row.

```text
chat_attachment.storageKey -> display representative file
chat_attachment.metadataJson.variants.preview -> preview file
chart_search_request.analysis_image_json -> temporary search-engine input image reference
```

Example:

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
      "width": 2400,
      "height": 1371,
      "fileSizeBytes": 820000,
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
analysis-images/{yyyy}/{MM}/{userId}/{attachmentUuid}/analysis.jpg
```

Only if raw/debug storage is enabled:

```text
chat-attachments/{yyyy}/{MM}/{userId}/{attachmentUuid}/raw.{ext}
```

raw/debug storage is disabled by default and should use a 7-30 day lifecycle deletion rule.

## Configuration
```properties
app.chat.attachment-storage.type=local
app.chat.attachment-storage.keep-raw=false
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

## Next Work
1. Local storage supports display/preview storage and temporary analysis image creation/deletion.
2. In the on-premises deployment, mount the same host SSD path into both blue and green containers.
3. Verify analysis image delivery with a live search-engine E2E smoke test.
4. Verify backup, restoration, and leaked temporary-file cleanup for the production storage path.

## Note
`DOCS/*/image/image-input-policy*` contains older search metadata assumptions.
Use `DOCS/*/search/SESSION_HANDOFF*` and `chart-search-pipeline*` for current search metadata rules.
