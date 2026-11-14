# Chat History and Image Attachments

## Purpose
The chart analysis workspace behaves like a ChatGPT-style conversation UI.

- The left sidebar shows the user's previous analysis sessions ordered by recency.
- The main area shows the selected session's message timeline.
- A user can send text and chart images together.
- When the user leaves and returns later, sessions, messages, and attachments must be restorable.

## Storage Model

```text
chat_thread
```

Represents one conversation session. This maps to one row in the left history list.

Key fields:

```text
id
user_id
title
status
message_count
last_message_preview
last_message_at
created_at
updated_at
```

```text
chat_message
```

Represents one message inside a thread. It can store user, assistant, system, and tool messages.

Key fields:

```text
id
thread_id
user_id
role
content
content_json
created_at
```

API responses also include `userTurnIndex`, a derived field for the 1-based order of `USER` messages in the thread. It is not stored as a separate DB column.

```text
chat_attachment
```

Stores image attachment metadata linked to a message. Image bytes are not stored in PostgreSQL.

Key fields:

```text
id
message_id
type
storage_provider
storage_key
original_filename
mime_type
file_size_bytes
width
height
sha256
metadata_json
created_at
```

## Attachment Storage Policy
- Development and on-premises production both store image files on the local filesystem.
- Production files live in a persistent host SSD path, not in an application container's writable layer.
- Blue and green API containers must mount the same host path.
- The database stores only metadata such as `storage_provider`, `storage_key`, file size, image size, and sha256.
- The frontend should use `contentUrl` and does not need to know the underlying storage provider.
- Each message attachment response exposes the user-provided original filename as `originalFilename`.
- Back up the production file path independently from the database and verify restoration.

## Send Flow
Images are not uploaded separately before message submission.

When the user clicks send, text and image files are sent together as one `multipart/form-data` request.

Create a new thread:

```text
POST /api/v1/chat/threads
Content-Type: multipart/form-data
```

Fields:

```text
title optional
content optional
contentJson optional application/json part
images optional file[]
```

Append a message to an existing thread:

```text
POST /api/v1/chat/threads/{threadId}/messages
Content-Type: multipart/form-data
```

Fields:

```text
content optional
contentJson optional application/json part
images optional file[]
```

The request is rejected when both `content` and `images` are empty.

## Concurrent Writes and Thread Previews

Chat writes for the same account acquire the user row lock before checking the limits of 40 threads and 40 user messages per thread.
Message appends and title changes also lock the thread before reading its current state. Deletion cancels search requests before updating only the thread status,
retaining the same `search request → thread` lock order as search workers.
Search progress and completion update the thread preview only while that assistant message remains the latest message.
Late search updates cannot overwrite a newer user message preview or timestamp, the message count, or the deleted status.

## Update a Thread Title
A user can update the title of a non-deleted thread they own.

```text
PATCH /api/v1/chat/threads/{threadId}
Content-Type: application/json
```

```json
{
  "title": "New analysis title"
}
```

Leading, trailing, and repeated whitespace is normalized before storage. A blank title or a title
longer than 120 characters returns `400 CHAT_INVALID_REQUEST`. The success response is the updated
`ChatThreadResponse`. A thread owned by another user and a deleted thread both return
`404 CHAT_THREAD_NOT_FOUND` without disclosing whether the thread exists.

## Delete a Thread
Deleting an owned thread soft-deletes `chat_thread` as `DELETED` and moves its related `PENDING` and
`RUNNING` search requests to `CANCELLED` in the same transaction. A queued search does not start. A running
search stops before the next stage or result persistence after its current search-engine HTTP call returns.

After the database transaction commits, the backend deletes `display` and `preview` files and the temporary
`analysis` file of a cancelled queued search. A running search removes its `analysis` file through the job cleanup
path. File deletion failures are recorded in server `WARN` logs, are not exposed to the user, and do not change the
`204 No Content` response.

## Read Flow
Left thread list:

```text
GET /api/v1/chat/threads?beforeLastMessageAt={epochSeconds}&beforeThreadId={id}&limit={limit}
```

Ordering:

```text
date_trunc('second', last_message_at) desc, id desc
```

The last-message timestamp is compared at the same second precision as the cursor; threads within the same second are ordered by descending ID.

Main message timeline:

```text
GET /api/v1/chat/threads/{threadId}/messages?beforeMessageId={messageId}&limit={limit}
```

The database query fetches newest messages first, but the API response returns them in ascending order for timeline rendering.
Each message response includes `userTurnIndex`. It is the 1-based order of `USER` messages inside the thread and is `null` for non-user messages.

Attachment image content:

```text
GET /api/v1/chat/attachments/{attachmentId}/content
```

## Frontend and Backend Responsibilities
Frontend:

- Disable the send button while selected images are still being prepared.
- Manage image preview and selected file state.
- Prevent duplicate sends while a request is in flight.
- Send text and image files together as `multipart/form-data`.

Backend:

- Validate that submitted files are images.
- Do not create a message if image storage fails.
- Store the message and attachment metadata in the same database transaction.
- If database persistence fails after file storage, delete stored files on a best-effort basis.
- Only allow users to access their own threads, messages, and attachments.

## Next Integration Work
- Verify that both API containers use the same SSD storage path in the on-premises deployment.
- Replace the mock chart search job with the real analysis-server integration.
