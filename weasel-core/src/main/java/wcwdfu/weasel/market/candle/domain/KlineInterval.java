package wcwdfu.weasel.market.candle.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "kline_interval")
public class KlineInterval {

    @Id
    @Column(length = 10)
    private String code;

    @Column(name = "duration_minutes", nullable = false)
    private int durationMinutes;

    @Column(nullable = false)
    private boolean enabled;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected KlineInterval() {
    }

    public KlineInterval(String code, int durationMinutes, boolean enabled) {
        this.code = code;
        this.durationMinutes = durationMinutes;
        this.enabled = enabled;
    }

    public String getCode() {
        return code;
    }

    public int getDurationMinutes() {
        return durationMinutes;
    }

    public boolean isEnabled() {
        return enabled;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
