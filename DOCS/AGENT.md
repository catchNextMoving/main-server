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

- Spring Boot backend server
- React-based frontend
- Python-based data analysis / AI server

The Spring Boot server handles REST APIs, authentication, business logic, data access, and integration with Binance APIs.

The Python server handles chart image analysis, pattern extraction, data analysis, and similarity calculation.  
It may use libraries such as OpenCV, NumPy, and PyTorch.

The frontend is built with React + TypeScript + Vite, and handles chart upload, search requests, result visualization, and interaction UI.

Service identity: "Historical Crypto Chart Similarity Search"

## 2) Directory Notes
- `src/main`: application code
- `src/test`: test code
- `gradle`, `gradlew*`: build/wrapper related files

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

## 5) Agent Working Principles
- If requirements are unclear, ask first instead of assuming.
- Check impact before changes; share verification results after changes.
- If blocked or failed, provide the cause and 1-2 alternatives.
