package wcwdfu.weasel.search.infra

import java.util.Optional

import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.search.domain.ChartSearchResultSet
import java.util.*

interface ChartSearchResultSetRepository : JpaRepository<ChartSearchResultSet, Long> {
    fun findBySearchRequestId(searchRequestId: Long?): Optional<ChartSearchResultSet>

    fun deleteBySearchRequestId(searchRequestId: Long?)
}
