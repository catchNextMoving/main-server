# Image Input Policy

## Purpose
Define the required validation and fallback flow for chart-image search requests.

## Metadata Policy
Image search can start with an image and optional text. Metadata is required only when the selected search scope needs it.

The system may infer these values from the image, user text, chart context, or later user clarification:

- `symbol` example: `BTCUSDT`
- `timeframe` example: `1h`, `4h`, `1d`
- `asset_class` example: crypto, equity, forex
- `instrument_type` example: spot_pair, perpetual_future, common_stock
- `product_form` example: cash, derivative, unknown

## Search Scope Options
The frontend can send these scope preferences in `contentJson.searchPreferences`:

```text
timeframeMode: ANY_TIMEFRAME | EXACT_TIMEFRAME | SAME_TIME_UNIT
symbolMode: ANY_SYMBOL | SAME_SYMBOL_ONLY
assetScope: ANY_ASSET_CLASS | SAME_ASSET_CLASS
instrumentTypeScope: ANY | SAME_INSTRUMENT_TYPE
productFormScope: ANY | SAME_PRODUCT_FORM
```

Spring forwards the effective values to the search engine under `search_options.filters`:

```text
timeframe_mode
symbol_mode
asset_scope
instrument_type_scope
product_form_scope
```

## Validation Rule
- `ANY_SYMBOL`, `ANY_TIMEFRAME`, `ANY_ASSET_CLASS`, and `ANY` do not require metadata confirmation before search.
- `SAME_SYMBOL_ONLY` requires a query `symbol`.
- `EXACT_TIMEFRAME` requires a query `timeframe`.
- `SAME_TIME_UNIT` requires a query timeframe unit.
- `SAME_ASSET_CLASS` requires a query asset class.
- `SAME_INSTRUMENT_TYPE` requires a query instrument type.
- `SAME_PRODUCT_FORM` requires a query product form.
- If a selected scope requires metadata and that metadata is missing or uncertain, do not silently widen the search. Return `needs_clarification` or the corresponding missing-field error.

## Unrecognized Chart Images
- If local validation cannot detect candle structure, the search engine returns HTTP 200 with `status=needs_clarification`, `warnings[].code=image_replacement_required`, and `missing_fields=["image"]`. A warning message may be included for internal diagnostics, but it is not part of the user-facing contract. The frontend localizes the structured codes.
- The backend maps this to `NEEDS_INPUT` / `IMAGE_REPLACEMENT_REQUIRED` and stops `/results` calls and search retries. No usable checkpoint or result is retained.
- Images are stored before asynchronous validation. On rejection, delete the search image's display and preview files and its temporary analysis image. Keep request, message, and attachment metadata rows for referential integrity and cleanup retries; do not retain image bytes.
- Persist rejection in attachment metadata and immediately block attachment reads and history display. On deletion failure, preserve rejection and retry deletion in periodic cleanup without rerunning the search. Mark deletion complete only after storage deletion succeeds.
- A new image upload starts a new search. Ordinary missing-metadata clarification does not trigger this deletion policy.

## Missing-Info Fallback Flow
When required metadata is missing:

1. Return an input form/request to the user.
2. Request only missing fields (`symbol`, `timeframe`, `asset_class`, `instrument_type`, or a combination).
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
- Clearly display current search scope selection in request/response UI.

## Logging / Audit
- Log whether metadata came from image extraction or user input.
- Log missing-field fallback events for troubleshooting and quality tracking.
