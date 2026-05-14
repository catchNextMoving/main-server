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
  - (e.g., initial project setup)
- In progress:
  - (e.g., authentication API implementation)
- Blocked / Pending:
  - (e.g., DB migration strategy decision needed)

## 4) Development Rules
- Prefer existing code style and patterns.
- Do not do out-of-scope refactors without explicit agreement.
- Add/update tests together with code changes whenever possible.
- Leave rationale for important decisions in PRs or commit messages.

## 5) Documentation Rules
- Documents should focus on current state, settled policies, structure, and next work.
- Do not record routine change history such as "added/moved/renamed X" unless it is necessary context.
- `SESSION_HANDOFF` should stay concise and contain only the current state, reasons for deferral, and remaining work needed by the next person.
- Put implementation details in the relevant domain document instead of duplicating them in the handoff.
- Do not repeat explanations for code or DB structure when the structure itself already makes the point clear.

## 6) Agent Working Principles
- If requirements are unclear, ask first instead of assuming.
- Check impact before changes; share verification results after changes.
- If blocked or failed, provide the cause and 1-2 alternatives.
