# AGENT_CONTEXT

- Project name: `catchnexttrading`
- This codebase: `weasel`
- This project is planned for multilingual support; for now, only Korean (`ko`) and English (`en`) are supported.

## 1) Project Overview
`catchnexttrading` is a service that finds historical chart patterns similar to a chart image uploaded by a user.

The user uploads a chart screenshot, and the system analyzes the chart state and flow, then searches historical Binance market data for sections that show similar movements.

The core goal is not to provide a simple trading alarm.  
It is to identify similar historical patterns from chart data and help users reference what kinds of movements followed those patterns.

Current architecture:

- Spring Boot API server (`weasel-api`)
- Spring Boot batch server (`weasel-batch`)
- Shared backend core module (`weasel-core`)
- React-based frontend
- Python-based data analysis / AI server

The Spring Boot API server handles REST APIs, authentication, user-facing business logic, and frontend integration.

The Spring Boot batch server handles historical Binance market data ingestion and other offline jobs.

The shared core module contains common domain models, persistence models, repositories, and shared Flyway migrations.

The Python server handles chart image analysis, pattern extraction, data analysis, and similarity calculation.  
It may use libraries such as OpenCV, NumPy, and PyTorch.

The frontend is built with React + TypeScript + Vite, and handles chart upload, search requests, result visualization, and interaction UI.

Service identity: "Historical Crypto Chart Similarity Search"

## 2) Directory Notes
- `weasel-api/src/main`: API server application code
- `weasel-batch/src/main`: batch server application code
- `weasel-core/src/main`: shared domain and persistence code

## 3) Current Status (Update Regularly)
- Done:
  - Backend multi-module structure: `weasel-api`, `weasel-batch`, `weasel-core`.
  - Google OAuth session login and `/api/v1/auth/me` / `/api/v1/auth/logout`.
  - User account, credit wallet/ledger, and Korean PortOne identity verification foundations.
  - Market data schema, Binance historical candle ingestion foundation, and market read APIs.
  - Chart search orchestration foundation: chat/search request persistence, search-engine HTTP client, progressive `/input-pattern` and `/results` calls, SSE/polling responses, and temporary high-quality analysis image handoff.
- In progress:
  - Binance batch operation hardening and derived candle aggregation expansion.
  - Frontend chart integration with backend market data APIs.
  - Search-engine live integration verification and fixed-window feature generation hardening.
- Blocked / Pending:
  - Real PortOne verification is pending business registration and channel contracting.
  - Full tests use explicit `TEST_DB_*` environment variables when provided; local Gradle runs otherwise load `DB_LOCAL_*` from the root `.env` file and require that PostgreSQL instance to be running.
  - Full search quality depends on the Python search-engine implementation for image analysis, feature extraction, ranking, and live smoke tests.

## 4) Development Rules
- Prefer existing code style and patterns.
- When a control-flow statement such as `if`, `else`, `for`, or `while` has exactly one short statement and the entire construct remains clearly readable on one line, omit braces and keep it on one line (for example, `if (dataFile == null) break;`). Keep braces when the body has multiple statements, contains comments, is nested or ambiguous, or would make the line long or difficult to scan.
- Do not do out-of-scope refactors without explicit agreement.
- Add/update tests together with code changes whenever possible.
- Remove unused imports, dead helpers, obsolete branches, and other unused code instead of leaving cleanup for later.
- Avoid duplicating logic across modules or services. Extract shared utilities or helpers when the same behavior is needed in multiple places, while keeping the abstraction scoped and consistent with existing project patterns.

## 5) Commit Rules
- Commit messages must use an English prefix and Korean content.
  Example: `feat: <Korean summary>`
- Use a subject-only commit when no additional explanation is necessary.
- Only when reasons, impact, or other essential context must be recorded, use multiple `-m` arguments and write each body item as `- <Korean explanation>`.
- Do not add a commit body merely to repeat file changes or implementation details already clear from the subject and diff.
- When the work should be split into multiple commits, separate commits by cohesive units of change.

## 6) Branch and Pull Request Workflow
- Before handling a production release PR from `develop` to `main` or a GitHub Release, read `DOCS/ko/deploy/RELEASE_PROCESS_ko.md` completely and follow it. The user merging a correctly versioned main release PR is the final deployment approval and automatically creates the annotated version tag and starts production deployment. Creating the main release PR and publishing the GitHub Release remain separate external actions, and each requires an explicit user request in the current conversation.
- A production release PR targeting `main` must use exactly `release: vMAJOR.MINOR.PATCH` or `release: vMAJOR.MINOR.PATCH-beta.N` as its title.
- Never create, open, reopen, or update a pull request unless the user explicitly requests that pull request action in the current conversation. A request to implement, fix, finish, or clean up work does not authorize pull request creation.
- Do not push a branch solely to prepare or enable a pull request unless the user explicitly requests a push or pull request.
- When no pull request was requested, stop after local implementation and verification, and report the branch and working-tree state to the user.
- Before changing files, check the current branch and working tree and preserve unrelated user changes.
- Use a newly created, dedicated branch when the work is substantial, high-risk, expected to contain multiple cohesive changes, explicitly requested by the user, or meaningfully benefits from isolation and review. Small, low-risk changes may be made on the current branch when the working tree can be kept safe and focused, especially when the user prefers that workflow.
- Respect an explicit user preference to keep working on the current branch unless doing so would mix, overwrite, or endanger existing changes. If that preference cannot be followed safely, explain the concrete conflict and ask how to proceed.
- Use a conventional branch prefix that matches the nature of the work, followed by a concise lowercase kebab-case description.
  Examples:
  - `feature/account-search-concurrency-limit`
  - `fix/chart-search-running-state`
  - `refactor/search-job-lifecycle`
  - `docs/frontend-search-contract`
  - `test/chart-search-recovery`
  - `chore/gradle-dependency-update`
  - `hotfix/search-request-data-loss`
- When a pull request is explicitly requested, keep it focused on one cohesive task. Do not mix unrelated changes into the same branch or pull request.
- When a pull request is explicitly requested, review the documentation related to every change that will be included in the pull request and verify that it accurately reflects the implemented behavior and current state. Update any stale or missing relevant documentation before creating commits, pushing the branch, or opening the pull request. This requirement does not override the `README.md` restriction below; modify `README.md` only when the user explicitly requests it in the current conversation.
- Do not add a formulaic `Verification` section to a pull request merely to list commands that were run and state that they passed. Include verification information only when failures, limitations, manual checks, risks, or other review-relevant context must be communicated, and present it concisely where it helps explain the change.
- Create commits, push the branch, and open a pull request only when the user explicitly requests those actions.
- When a pull request is explicitly requested, merge changes into the base branch only through the pull request after the required tests, checks, and review or approval have completed. Do not merge by directly committing or pushing to the base branch.
- If pre-existing working-tree changes prevent the task from being isolated safely, stop and ask how those changes should be handled instead of moving, discarding, or committing them implicitly.

## 7) Documentation Rules
- Never modify `README.md` unless the user explicitly requests a `README.md` change in the current conversation. Implementation, cleanup, documentation, or deployment requests do not implicitly authorize changes to `README.md`.
- The repository-root `AGENT_ko.md` is the Korean reference translation of this file. Whenever `AGENTS.md` changes, update `AGENT_ko.md` in the same change so both documents remain synchronized.
- Documents should focus on current state, settled policies, structure, and next work.
- Do not record routine change history such as "added/moved/renamed X" unless it is necessary context.
- `SESSION_HANDOFF` should stay concise and contain only the current state, reasons for deferral, and remaining work needed by the next person.
- Put implementation details in the relevant domain document instead of duplicating them in the handoff.
- Do not repeat explanations for code or DB structure when the structure itself already makes the point clear.

## 8) Agent Working Principles
- If requirements are unclear, ask first instead of assuming.
- Check impact before changes; share verification results after changes.
- If blocked or failed, provide the cause and 1-2 alternatives.
- When writing a handoff prompt for another project or service, keep it concise and include only the essential cross-project contract, required context, and acceptance requirements. Do not prescribe decisions that the receiving project can make within its own boundaries.
- Do not stop at emergency workarounds. Identify the root cause and the relevant contract/specification first, then fix the underlying behavior. If a temporary workaround is unavoidable, label it clearly and follow up with the proper fix.

## 9) Language Note
Most collaboration and task discussion for this project will happen in Korean. This document is intentionally written in English to make it easier for AI agents to parse and interpret consistently before working.
