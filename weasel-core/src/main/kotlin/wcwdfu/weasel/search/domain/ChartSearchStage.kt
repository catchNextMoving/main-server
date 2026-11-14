package wcwdfu.weasel.search.domain

enum class ChartSearchStage {
    REQUEST_ACCEPTED,
    ANALYZING_IMAGE,
    INPUT_PATTERN_READY,
    SEARCHING,
    COMPLETED,
    FAILED
}
