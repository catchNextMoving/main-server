package wcwdfu.weasel.search.infra;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.search.domain.ChartWindowFeature;

public interface ChartWindowFeatureRepository extends JpaRepository<ChartWindowFeature, Long> {

    Optional<ChartWindowFeature> findByMarketSymbolIdAndIntervalCodeAndWindowStartTimeAndWindowBarsAndFeatureVersion(
        Long marketSymbolId,
        String intervalCode,
        Instant windowStartTime,
        int windowBars,
        String featureVersion
    );

    List<ChartWindowFeature> findByIntervalCodeAndWindowBarsAndFeatureVersionOrderByWindowStartTimeAsc(
        String intervalCode,
        int windowBars,
        String featureVersion,
        Pageable pageable
    );

    List<ChartWindowFeature> findByMarketSymbolIdAndIntervalCodeAndWindowStartTimeBetweenOrderByWindowStartTimeAsc(
        Long marketSymbolId,
        String intervalCode,
        Instant startTime,
        Instant endTime
    );
}
