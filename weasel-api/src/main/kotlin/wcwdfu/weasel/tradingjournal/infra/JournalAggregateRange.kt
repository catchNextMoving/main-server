package wcwdfu.weasel.tradingjournal.infra

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

internal data class JournalAggregateRange(val fullFrom: LocalDate, val fullTo: LocalDate, val boundaries: List<Boundary>) {
    data class Boundary(val from: Instant, val to: Instant)

    companion object {
        fun split(from: Instant, to: Instant): JournalAggregateRange {
            require(from.isBefore(to)) { "from must be before to" }
            val fromDay = from.truncatedTo(ChronoUnit.DAYS)
            val fullStart = if (from == fromDay) from else fromDay.plus(1, ChronoUnit.DAYS)
            val fullEnd = to.truncatedTo(ChronoUnit.DAYS)
            if (!fullStart.isBefore(fullEnd)) {
                val emptyDay = fullEnd.atOffset(ZoneOffset.UTC).toLocalDate()
                return JournalAggregateRange(emptyDay, emptyDay, listOf(Boundary(from, to)))
            }
            val edges = mutableListOf<Boundary>()
            if (from.isBefore(fullStart)) edges.add(Boundary(from, fullStart))
            if (fullEnd.isBefore(to)) edges.add(Boundary(fullEnd, to))
            return JournalAggregateRange(fullStart.atOffset(ZoneOffset.UTC).toLocalDate(),
                fullEnd.atOffset(ZoneOffset.UTC).toLocalDate(), edges.toList())
        }
    }
}
