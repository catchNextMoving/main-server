package wcwdfu.weasel.market.candle.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

@Embeddable
public class KlineCandleId implements Serializable {

    @Column(name = "market_symbol_id", nullable = false)
    private Long marketSymbolId;

    @Column(name = "interval_code", nullable = false, length = 10)
    private String interval;

    @Column(name = "open_time", nullable = false)
    private Instant openTime;

    protected KlineCandleId() {
    }

    public KlineCandleId(Long marketSymbolId, String interval, Instant openTime) {
        this.marketSymbolId = marketSymbolId;
        this.interval = interval;
        this.openTime = openTime;
    }

    public Long getMarketSymbolId() {
        return marketSymbolId;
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
        return Objects.equals(marketSymbolId, that.marketSymbolId)
            && Objects.equals(interval, that.interval)
            && Objects.equals(openTime, that.openTime);
    }

    @Override
    public int hashCode() {
        return Objects.hash(marketSymbolId, interval, openTime);
    }
}
