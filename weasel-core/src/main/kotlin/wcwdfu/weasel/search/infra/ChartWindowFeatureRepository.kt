package wcwdfu.weasel.search.infra

import java.util.Optional

import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.search.domain.ChartWindowFeature
import java.time.Instant
import java.util.*

interface ChartWindowFeatureRepository : JpaRepository<ChartWindowFeature, Long> {
    fun findByMarketSymbolIdAndIntervalCodeAndWindowStartTimeAndWindowBarsAndFeatureVersion(
        marketSymbolId: Long?,
        intervalCode: String?,
        windowStartTime: Instant?,
        windowBars: Int,
        featureVersion: String?
    ): Optional<ChartWindowFeature>

    fun findByIntervalCodeAndWindowBarsAndFeatureVersionOrderByWindowStartTimeAsc(
        intervalCode: String?,
        windowBars: Int,
        featureVersion: String?,
        pageable: Pageable?
    ): MutableList<ChartWindowFeature>

    fun findByMarketSymbolIdAndIntervalCodeAndWindowStartTimeBetweenOrderByWindowStartTimeAsc(
        marketSymbolId: Long?,
        intervalCode: String?,
        startTime: Instant?,
        endTime: Instant?
    ): MutableList<ChartWindowFeature>
}
