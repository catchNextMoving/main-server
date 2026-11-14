package wcwdfu.weasel.community.domain

enum class CommunityReactionType {
    LIKE,
    DISLIKE;

    fun apiValue(): String { return name.lowercase() }
}
