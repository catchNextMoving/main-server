package wcwdfu.weasel.batch.search.feature.generation

@kotlin.jvm.JvmRecord
data class ChartWindowFeatureWriteResult(val affectedRows: Long, val queueNanos: Long, val writeNanos: Long) {
    companion object { val EMPTY: ChartWindowFeatureWriteResult = ChartWindowFeatureWriteResult(0, 0, 0) }
}
