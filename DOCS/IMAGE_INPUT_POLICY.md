# IMAGE_INPUT_POLICY

## Purpose
Define the required validation and fallback flow for chart-image search requests.

## Required Metadata
Before running similarity search, the system must identify:

- `symbol` (e.g., `BTCUSDT`)
- `timeframe` (e.g., `1h`, `4h`, `1d`)

## Search Scope Option (Market Type)
The user must be able to choose the search scope:

- `futures_only` (show results from futures market data only)
- `spot_only` (show results from spot market data only)
- `futures_and_spot` (show results from both futures and spot data)

If the user does not select this value, the system must ask for selection before search.

## Validation Rule
- If `symbol`, `timeframe`, and `market_scope` are all confirmed, proceed to search.
- If either value is missing or uncertain, the system must not run search yet.

## Missing-Info Fallback Flow
When required metadata is missing:

1. Return an input form/request to the user.
2. Request only missing fields (`symbol`, `timeframe`, `market_scope`, or a combination).
3. Receive user input.
4. Validate format and allowed values.
5. Continue search only after validation passes.

## Conflict Handling
- If user input conflicts with metadata extracted from image, require user confirmation before search.
- The user-confirmed value is treated as final input.

## UX/Response Policy
- Error/missing messages must be explicit and actionable.
- Do not return generic failure when the issue is missing metadata.
- Guide the user to provide exact values (example format included).
- Clearly display current market scope selection in request/response UI.

## Logging / Audit
- Log whether metadata came from image extraction or user input.
- Log missing-field fallback events for troubleshooting and quality tracking.
