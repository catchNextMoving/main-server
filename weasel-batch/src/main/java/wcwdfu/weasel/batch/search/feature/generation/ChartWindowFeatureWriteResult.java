package wcwdfu.weasel.batch.search.feature.generation;

record ChartWindowFeatureWriteResult(long affectedRows, long queueNanos, long writeNanos) {
    static final ChartWindowFeatureWriteResult EMPTY = new ChartWindowFeatureWriteResult(0, 0, 0);
}
