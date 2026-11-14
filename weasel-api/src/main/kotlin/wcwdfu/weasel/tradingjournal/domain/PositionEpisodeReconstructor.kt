package wcwdfu.weasel.tradingjournal.domain

import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

@Component
class PositionEpisodeReconstructor {
    fun reconstruct(fills: MutableList<TradingFill>): MutableList<EpisodeDraft> {
        val grouped: MutableMap<PositionKey, MutableList<TradingFill>> =
            LinkedHashMap<PositionKey, MutableList<TradingFill>>()
        fills.stream()
            .sorted(
                Comparator.comparing<TradingFill, Instant>(TradingFill::executedAt)
                    .thenComparingLong(TradingFill::tradeId)
            )
            .forEach { fill: TradingFill ->
                grouped.computeIfAbsent(
                    PositionKey(fill.marketSymbolId, fill.symbol, fill.positionSide)
                ) { ignored: PositionKey -> java.util.ArrayList<TradingFill>() }.add(fill)
            }

        val result: MutableList<EpisodeDraft> = ArrayList<EpisodeDraft>()
        grouped.forEach { (key: PositionKey?, group: MutableList<TradingFill>?) ->
            reconstructGroup(
                key!!,
                group!!,
                result
            )
        }
        result.sortWith(compareBy<EpisodeDraft> { it.openedAt }.thenBy { it.symbol })
        return result
    }

    private fun reconstructGroup(
        key: PositionKey,
        fills: MutableList<TradingFill>,
        result: MutableList<EpisodeDraft>
    ) {
        var current: MutableEpisode? = null
        var signedPosition: BigDecimal = ZERO
        for (fill in fills) {
            val signedFill = signedQuantity(fill)
            if (signedPosition.signum() == 0) {
                current = MutableEpisode.open(key, direction(signedFill), fill)
                signedPosition = signedFill
                continue
            }
            if (signedPosition.signum() == signedFill.signum()) {
                current!!.add(
                    fill, fill.quantity, "SCALE_IN", signedPosition.add(signedFill).abs(),
                    fill.realizedPnl, fill.commission
                )
                current.entryQuantity = current.entryQuantity.add(fill.quantity)
                current.addFinancials(fill, BigDecimal.ONE)
                signedPosition = signedPosition.add(signedFill)
                continue
            }

            val closingQuantity = signedPosition.abs().min(fill.quantity)
            val remainingQuantity = fill.quantity!!.subtract(closingQuantity)
            val closeRatio = closingQuantity.divide(fill.quantity, 18, RoundingMode.HALF_UP)
            val closingCommission = fill.commission!!.multiply(closeRatio)
            val positionAfterClose = signedPosition.abs().subtract(closingQuantity)
            current!!.exitQuantity = current.exitQuantity.add(closingQuantity)
            current.addCommission(closingCommission)
            current.realizedPnl = current.realizedPnl.add(fill.realizedPnl)
            current.add(
                fill,
                closingQuantity,
                if (positionAfterClose.signum() == 0) "FINAL_EXIT" else "PARTIAL_EXIT",
                positionAfterClose,
                fill.realizedPnl,
                closingCommission
            )
            signedPosition = signedPosition.add(signedFill)

            if (positionAfterClose.signum() == 0) {
                current.closedAt = fill.executedAt
                result.add(current.freeze())
                current = null
            }
            if (remainingQuantity.signum() > 0) {
                require("BOTH" == fill.positionSide) { "Hedge-mode fill cannot cross through zero." }
                val openingCommission = fill.commission.subtract(closingCommission)
                current = MutableEpisode.open(
                    key, direction(signedFill), fill, remainingQuantity, openingCommission, false
                )
                signedPosition = if (signedFill.signum() > 0) remainingQuantity else remainingQuantity.negate()
            }
        }
        if (current != null) result.add(current.freeze())
    }

    private fun signedQuantity(fill: TradingFill): BigDecimal {
        return when (fill.positionSide) {
            "LONG" -> if ("BUY" == fill.side) fill.quantity!! else fill.quantity!!.negate()
            "SHORT" -> if ("SELL" == fill.side) fill.quantity!!.negate() else fill.quantity!!
            "BOTH" -> if ("BUY" == fill.side) fill.quantity!! else fill.quantity!!.negate()
            else -> throw IllegalArgumentException("Unsupported positionSide: " + fill.positionSide)
        }
    }

    private fun direction(signedQuantity: BigDecimal): String {
        return if (signedQuantity.signum() > 0) "LONG" else "SHORT"
    }

    @kotlin.jvm.JvmRecord
    data class EpisodeDraft(
        val marketSymbolId: Long,
        val symbol: String?,
        val positionKey: String?,
        val direction: String?,
        val openedAt: Instant?,
        val closedAt: Instant?,
        val entryQuantity: BigDecimal?,
        val exitQuantity: BigDecimal?,
        val realizedPnl: BigDecimal?,
        val commission: BigDecimal?,
        val events: MutableList<EventDraft>?
    )

    @kotlin.jvm.JvmRecord
    data class EventDraft(
        val fillId: Long,
        val type: String?,
        val allocatedQuantity: BigDecimal?,
        val positionQuantityAfter: BigDecimal?,
        val allocatedRealizedPnl: BigDecimal?,
        val allocatedCommission: BigDecimal?
    )

    @kotlin.jvm.JvmRecord
    private data class PositionKey(val marketSymbolId: Long, val symbol: String?, val positionSide: String?)

    private class MutableEpisode(
        private val key: PositionKey,
        private val direction: String?,
        fill: TradingFill,
        var entryQuantity: BigDecimal
    ) {
        private val openedAt: Instant?
        private val events: MutableList<EventDraft> = ArrayList<EventDraft>()
        var closedAt: Instant? = null
        var exitQuantity: BigDecimal = ZERO
        var realizedPnl: BigDecimal = ZERO
        private var commission: BigDecimal = ZERO

        init { this.openedAt = fill.executedAt }

        fun add(
            fill: TradingFill,
            quantity: BigDecimal?,
            type: String?,
            positionAfter: BigDecimal?,
            allocatedRealizedPnl: BigDecimal?,
            allocatedCommission: BigDecimal?
        ) {
            events.add(
                EventDraft(
                    fill.id, type, quantity, positionAfter, allocatedRealizedPnl, allocatedCommission
                )
            )
        }

        fun addFinancials(fill: TradingFill, ratio: BigDecimal?) {
            realizedPnl = realizedPnl.add(fill.realizedPnl)
            addCommission(fill, ratio)
        }

        fun addCommission(fill: TradingFill, ratio: BigDecimal?) {
            commission = commission.add(fill.commission!!.multiply(ratio))
        }

        fun addCommission(amount: BigDecimal?) { commission = commission.add(amount) }

        fun freeze(): EpisodeDraft {
            return EpisodeDraft(
                key.marketSymbolId,
                key.symbol,
                key.positionSide,
                direction,
                openedAt,
                closedAt,
                entryQuantity,
                exitQuantity,
                realizedPnl,
                commission,
                java.util.List.copyOf<EventDraft>(events)
            )
        }

        companion object {
            @kotlin.jvm.JvmOverloads
            fun open(
                key: PositionKey,
                direction: String?,
                fill: TradingFill,
                quantity: BigDecimal = requireNotNull(fill.quantity),
                allocatedCommission: BigDecimal? = fill.commission,
                includeRealizedPnl: Boolean = true
            ): MutableEpisode {
                val episode = MutableEpisode(key, direction, fill, quantity)
                episode.add(
                    fill, quantity, "INITIAL_ENTRY", quantity,
                    if (includeRealizedPnl) fill.realizedPnl else ZERO,
                    allocatedCommission
                )
                episode.addCommission(allocatedCommission)
                if (includeRealizedPnl) episode.realizedPnl = episode.realizedPnl.add(fill.realizedPnl)
                return episode
            }
        }
    }

    companion object { private val ZERO: BigDecimal = BigDecimal.ZERO }
}
