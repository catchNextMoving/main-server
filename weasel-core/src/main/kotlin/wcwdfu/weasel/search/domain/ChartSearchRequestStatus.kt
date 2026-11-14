package wcwdfu.weasel.search.domain

enum class ChartSearchRequestStatus {
    PENDING,
    RUNNING,
    NEEDS_INPUT,
    SUCCEEDED,
    FAILED,
    CANCELLED
}
