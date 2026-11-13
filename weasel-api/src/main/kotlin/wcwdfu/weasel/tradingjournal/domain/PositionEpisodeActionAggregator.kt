package wcwdfu.weasel.tradingjournal.domain

import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.math.RoundingMode

@Component
class PositionEpisodeActionAggregator {
    fun aggregate(events: MutableList<ActionEvent>): MutableList<ActionDraft> {
        val ordered: MutableList<ActionEvent> = events.stream()
            .sorted(Comparator.comparingInt<ActionEvent?>(ActionEvent::sequence))
            .toList()
        val actions: MutableList<ActionDraft> = ArrayList<ActionDraft>()
        var eventIndex = 0
        while (eventIndex < ordered.size) {
            val first = ordered.get(eventIndex)
            val group: MutableList<ActionEvent> = ArrayList<ActionEvent>()
            group.add(first)
            eventIndex++
            if (isEntry(first) || isExit(first)) {
                while (eventIndex < ordered.size) {
                    val next = ordered.get(eventIndex)
                    if (!sameActionFamily(first, next) || next.orderId != first.orderId) break
                    group.add(next)
                    eventIndex++
                }
            }
            actions.add(action(actions.size, group))
        }
        return actions
    }

    private fun action(sequence: Int, events: MutableList<ActionEvent>): ActionDraft {
        val first: ActionEvent = events.first()
        val last: ActionEvent = events.last()
        val totalQuantity = events.stream()
            .map<BigDecimal>(ActionEvent::allocatedQuantity)
            .reduce(BigDecimal.ZERO) { obj: BigDecimal?, augend: BigDecimal -> obj!!.add(augend) }
        val weightedPrice = events.stream()
            .map<BigDecimal> { event: ActionEvent -> event.price!!.multiply(event.allocatedQuantity) }
            .reduce(BigDecimal.ZERO) { obj: BigDecimal?, augend: BigDecimal -> obj!!.add(augend) }
            .divide(totalQuantity, PRICE_SCALE, RoundingMode.HALF_UP)
        val realizedPnl = events.stream()
            .map<BigDecimal>(ActionEvent::allocatedRealizedPnl)
            .reduce(BigDecimal.ZERO) { obj: BigDecimal?, augend: BigDecimal -> obj!!.add(augend) }
        val commission = events.stream()
            .map<BigDecimal>(ActionEvent::allocatedCommission)
            .reduce(BigDecimal.ZERO) { obj: BigDecimal?, augend: BigDecimal -> obj!!.add(augend) }
        val type = if (isExit(first))
            (if (last.positionQuantityAfter!!.signum() == 0) "FINAL_EXIT" else "PARTIAL_EXIT")
        else
            first.type
        return ActionDraft(
            sequence, type, first.orderId, events.size, totalQuantity, weightedPrice,
            realizedPnl, commission, first.executedAtEpochMs, last.executedAtEpochMs,
            last.positionQuantityAfter, events.size > 1, first.sequence, last.sequence
        )
    }

    private fun isExit(event: ActionEvent): Boolean {
        return "PARTIAL_EXIT" == event.type || "FINAL_EXIT" == event.type
    }

    private fun isEntry(event: ActionEvent): Boolean {
        return "INITIAL_ENTRY" == event.type || "SCALE_IN" == event.type
    }

    private fun sameActionFamily(first: ActionEvent, next: ActionEvent): Boolean {
        return isEntry(first) && isEntry(next) || isExit(first) && isExit(next)
    }

    @kotlin.jvm.JvmRecord
    data class ActionEvent(
        val sequence: Int,
        val type: String?,
        val orderId: Long,
        val executedAtEpochMs: Long,
        val price: BigDecimal?,
        val allocatedQuantity: BigDecimal?,
        val allocatedRealizedPnl: BigDecimal?,
        val allocatedCommission: BigDecimal?,
        val positionQuantityAfter: BigDecimal?
    )

    @kotlin.jvm.JvmRecord
    data class ActionDraft(
        val sequence: Int,
        val type: String?,
        val orderId: Long,
        val fillCount: Int,
        val totalAllocatedQuantity: BigDecimal?,
        val weightedAveragePrice: BigDecimal?,
        val summedAllocatedRealizedPnl: BigDecimal?,
        val summedAllocatedCommission: BigDecimal?,
        val firstExecutedAtEpochMs: Long,
        val lastExecutedAtEpochMs: Long,
        val positionQuantityAfter: BigDecimal?,
        val aggregated: Boolean,
        val firstEventSequence: Int,
        val representativeEventSequence: Int
    )

    companion object { private const val PRICE_SCALE = 18 }
}
