# Search load-test image inputs

The main-server load generator owns synthetic search requests, SSE verification, and image selection.
Host Nginx exemption operations remain in the central deployment repository.
The generator runs on the development PC; this image-selection change does not require an API redeployment.

PR automation is scoped to related paths on `develop` and `main`:

- `search-sse-tools.yml` checks the generator builder/patch, search and image scripts, their tests,
  and line-ending attributes. It runs the builder tests and the real generator against a loopback API.
- `search-loadtest-tools.yml` checks only the account/cleanup tool sources, scripts, and their tests.
  It verifies production JAR isolation and disposable DB/Redis cleanup behavior. General DB migrations and
  Gradle build changes do not start this tool workflow and remain covered by the existing PR CI.
- Each workflow also runs when its own YAML changes. General API/core Java changes,
  `application.properties`, and documentation alone do not start either tool workflow.
  Existing PR CI continues to cover application unit and integration tests.

Use either `LOAD_TEST_IMAGE` for one local image or `LOAD_TEST_IMAGES` for a JSON array of
1–64 ordered local JPEG/PNG paths. Setting both is an error. Files are read before requests start;
empty files, unsupported extensions, and duplicate paths are rejected.

The approved local seven-image order is `testImg1.jpg`, `testImg2.png`, `testImg3.jpg`,
`test4.jpg`, `test5.jpg`, `test6.jpg`, `testImg7.jpg`, under the analysis project's `testImg` directory.

- Closed sessions: each VU starts with the first image, advances on submission, and wraps after the last.
  Existing one-search-at-a-time behavior, SSE completion, and one-second think time remain unchanged.
  VUs are not synchronized with one another.
- Smoke: each VU submits only the first image once; this is not a full image-set check.
- Arrival rate: the scenario-wide iteration index selects the image cyclically.

Multipart uploads use the actual filename, media type, and bytes. Each `search_record` includes
`imageName`, one-based `imageIndex`, and `imageSha256`. Continue the existing results report;
retain input conditions and per-search metadata without creating a separate reporting series.

The loopback regression checks four independent VUs across the seven-image wraparound using actual
multipart payloads, filenames, media types, and hashes. It does not establish production search quality
or load capacity. Each known request still receives just one final status audit after its SSE session.
