package wcwdfu.weasel.community.domain

enum class CommunityCategory(private val defaultPageSize: Int) {
    NOTICES(10),
    SUGGESTIONS(15),
    FREE(15);

    fun defaultPageSize(): Int { return defaultPageSize }

    fun apiValue(): String { return name.lowercase() }
}
