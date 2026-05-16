package wcwdfu.weasel.market.candle.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Embeddable
public class KlineCandleId implements Serializable {

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Exchange exchange;

    @Enumerated(EnumType.STRING)
    @Column(name = "market_type", nullable = false, length = 30)
    private MarketType marketType;

    @Column(nullable = false, length = 40)
    private String symbol;

    @Column(name = "interval_code", nullable = false, length = 10)
    private String interval;

    @Column(name = "open_time", nullable = false)
    private Instant openTime;

    protected KlineCandleId() {
    }

    public KlineCandleId(
        Exchange exchange,
        MarketType marketType,
        String symbol,
        String interval,
        Instant openTime
    ) {
        this.exchange = exchange;
        this.marketType = marketType;
        this.symbol = symbol;
        this.interval = interval;
        this.openTime = openTime;
    }

    public Exchange getExchange() {
        return exchange;
    }

    public MarketType getMarketType() {
        return marketType;
    }

    public String getSymbol() {
        return symbol;
    }

    public String getInterval() {
        return interval;
    }

    public Instant getOpenTime() {
        return openTime;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof KlineCandleId that)) {
            return false;
        }
        return exchange == that.exchange
            && marketType == that.marketType
            && Objects.equals(symbol, that.symbol)
            && Objects.equals(interval, that.interval)
            && Objects.equals(openTime, that.openTime);
    }

    @Override
    public int hashCode() {
        return Objects.hash(exchange, marketType, symbol, interval, openTime);
    }
}
