package wcwdfu.weasel.market.collection.domain

/** Observed durations for one successful feature attempt, in milliseconds.  */
@kotlin.jvm.JvmRecord
data class FeatureStageDurations(val preparationMs: Long, val queueMs: Long, val writeMs: Long) {
    init {
        require(!(preparationMs < 0 || queueMs < 0 || writeMs < 0)) { "Feature durations must not be negative" }
    }
}
