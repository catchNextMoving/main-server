package wcwdfu.weasel.batch.search.feature;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.search.dto.ChartWindowFeatureGenerationRequest;
import wcwdfu.weasel.batch.search.dto.ChartWindowFeatureGenerationResult;

@Service
public class ChartWindowFeatureGenerationService {

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final ChartWindowFeatureCalculator calculator;
    private final ChartWindowFeatureWriter writer;

    public ChartWindowFeatureGenerationService(
        NamedParameterJdbcTemplate jdbcTemplate,
        ChartWindowFeatureCalculator calculator,
        ChartWindowFeatureWriter writer
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.calculator = calculator;
        this.writer = writer;
    }

    public ChartWindowFeatureGenerationResult generate(ChartWindowFeatureGenerationRequest request) {
        List<ChartWindowFeatureSymbol> symbols = findSymbols(request);
        int generatedWindowCount = 0;
        int affectedRowCount = 0;

        for (ChartWindowFeatureSymbol symbol : symbols) {
            for (String interval : request.intervals()) {
                List<ChartWindowFeatureCandle> candles = findCandles(symbol.id(), interval, request);
                for (int windowSize : request.windowSizes()) {
                    List<ChartWindowFeatureRow> rows = buildRows(
                        symbol,
                        interval,
                        windowSize,
                        request.featureVersion(),
                        candles
                    );
                    generatedWindowCount += rows.size();
                    affectedRowCount += writer.upsertAll(windowSize, rows);
                }
            }
        }

        return new ChartWindowFeatureGenerationResult(
            symbols.size(),
            generatedWindowCount,
            affectedRowCount
        );
    }

    private List<ChartWindowFeatureSymbol> findSymbols(ChartWindowFeatureGenerationRequest request) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("marketTypesEmpty", request.marketTypes().isEmpty());
        parameters.put("marketTypes", nonEmpty(request.marketTypes().stream().map(Enum::name).toList()));
        parameters.put("symbolsEmpty", request.symbols().isEmpty());
        parameters.put("symbols", nonEmpty(request.symbols()));
        parameters.put("quoteAssetsEmpty", request.quoteAssets().isEmpty());
        parameters.put("quoteAssets", nonEmpty(request.quoteAssets()));

        return jdbcTemplate.query("""
            select
                id,
                exchange,
                market_type,
                symbol
            from market_symbol
            where exchange = 'BINANCE'
              and status = 'TRADING'
              and (:marketTypesEmpty = true or market_type in (:marketTypes))
              and (:symbolsEmpty = true or symbol in (:symbols))
              and (:quoteAssetsEmpty = true or quote_asset in (:quoteAssets))
            order by market_type, symbol
            """, parameters, new SymbolRowMapper());
    }

    private List<String> nonEmpty(List<String> values) {
        if (values.isEmpty()) {
            return List.of("__NO_FILTER__");
        }
        return values;
    }

    private List<ChartWindowFeatureCandle> findCandles(
        long marketSymbolId,
        String interval,
        ChartWindowFeatureGenerationRequest request
    ) {
        Map<String, Object> parameters = Map.of(
            "marketSymbolId", marketSymbolId,
            "interval", interval,
            "startTime", Timestamp.from(request.startTime()),
            "endTime", Timestamp.from(request.endTime())
        );
        return jdbcTemplate.query("""
            select
                open_time,
                close_time,
                open_price,
                high_price,
                low_price,
                close_price,
                quote_asset_volume
            from kline_candle
            where market_symbol_id = :marketSymbolId
              and interval_code = :interval
              and open_time >= :startTime
              and open_time < :endTime
            order by open_time asc
            """, parameters, new CandleRowMapper());
    }

    private List<ChartWindowFeatureRow> buildRows(
        ChartWindowFeatureSymbol symbol,
        String interval,
        int windowSize,
        String featureVersion,
        List<ChartWindowFeatureCandle> candles
    ) {
        int stride = stride(windowSize);
        java.util.ArrayList<ChartWindowFeatureRow> rows = new java.util.ArrayList<>();
        for (int start = 0; start + windowSize <= candles.size(); start += stride) {
            rows.add(calculator.calculate(
                symbol,
                interval,
                windowSize,
                featureVersion,
                candles.subList(start, start + windowSize)
            ));
        }
        return rows;
    }

    private int stride(int windowSize) {
        return switch (windowSize) {
            case 12 -> 4;
            case 24 -> 8;
            case 48 -> 16;
            case 96 -> 32;
            default -> throw new IllegalArgumentException("Unsupported window size: " + windowSize);
        };
    }

    private static final class SymbolRowMapper implements RowMapper<ChartWindowFeatureSymbol> {
        @Override
        public ChartWindowFeatureSymbol mapRow(ResultSet rs, int rowNum) throws SQLException {
            return new ChartWindowFeatureSymbol(
                rs.getLong("id"),
                rs.getString("exchange"),
                rs.getString("market_type"),
                rs.getString("symbol")
            );
        }
    }

    private static final class CandleRowMapper implements RowMapper<ChartWindowFeatureCandle> {
        @Override
        public ChartWindowFeatureCandle mapRow(ResultSet rs, int rowNum) throws SQLException {
            return new ChartWindowFeatureCandle(
                rs.getTimestamp("open_time").toInstant(),
                rs.getTimestamp("close_time").toInstant(),
                rs.getBigDecimal("open_price"),
                rs.getBigDecimal("high_price"),
                rs.getBigDecimal("low_price"),
                rs.getBigDecimal("close_price"),
                rs.getBigDecimal("quote_asset_volume")
            );
        }
    }
}
