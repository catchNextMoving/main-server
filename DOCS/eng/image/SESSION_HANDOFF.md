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
analysis: not stored, generated only while sending to the analysis pipeline
```

Default stored files per upload: 2.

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
- store in local/S3

preview
- long edge candidates: 512px -> 384px
- JPEG quality candidates: 76 -> 70 -> 64
- target size: 100KB
- hard max size: 150KB
- no upscale
- strip metadata
- store in local/S3

analysis
- long edge max: 1600px
- JPEG quality: 95 or PNG
- no upscale
- do not store
- send to analysis server as multipart/bytes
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
8. Generate temporary analysis image when needed
9. Store display/preview in local or S3
10. Store 1 chat_attachment row
11. Store variant info in metadataJson
```

## DB Storage
One uploaded user image is one `chat_attachment` row.

```text
chat_attachment.storageKey -> display representative file
chat_attachment.metadataJson.variants.preview -> preview file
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
```

Only if raw/debug storage is enabled:

```text
chat-attachments/{yyyy}/{MM}/{userId}/{attachmentUuid}/raw.{ext}
```

raw/debug storage is disabled by default and should use a 7-30 day lifecycle deletion rule.

## Configuration
```properties
app.chat.attachment-storage.type=local|s3
app.chat.attachment-storage.keep-raw=false
app.chat.attachment-storage.display-long-edge=1920
app.chat.attachment-storage.display-jpeg-quality=86
app.chat.attachment-storage.display-target-bytes=512000
app.chat.attachment-storage.display-max-bytes=716800
app.chat.attachment-storage.preview-long-edge=512
app.chat.attachment-storage.preview-jpeg-quality=76
app.chat.attachment-storage.preview-target-bytes=102400
app.chat.attachment-storage.preview-max-bytes=153600
app.chat.attachment-storage.analysis-long-edge=1600
app.chat.attachment-storage.analysis-jpeg-quality=95
app.chat.attachment-storage.max-image-bytes=8388608
app.chat.attachment-storage.max-pixel-count=16000000
```

## Next Work
1. Extend the current `ChatAttachmentStorage` contract for variants.
2. Support display/preview storage in both local and S3 implementations.
3. Add image decode/resize/compress component.
4. Store variant information in `chat_attachment.metadata_json`.
5. Support `variant=preview|display` on attachment content reads.
6. Send temporary analysis images to the analysis server from the search job.

## Note
`DOCS/*/image/image-input-policy*` contains older search metadata assumptions.
Use `DOCS/*/search/SESSION_HANDOFF*` and `chart-search-pipeline*` for current search metadata rules.
