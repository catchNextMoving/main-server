package wcwdfu.weasel.admin.user.infra

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import wcwdfu.weasel.user.account.domain.UserRole
import wcwdfu.weasel.user.account.domain.UserStatus
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

@Repository
class AdminUserDirectoryRepository(jdbc: JdbcTemplate) {
    private val jdbc: JdbcTemplate?
    private val namedJdbc: NamedParameterJdbcTemplate

    init {
        this.jdbc = jdbc
        this.namedJdbc = NamedParameterJdbcTemplate(jdbc)
    }

    fun count(query: String?, lastLoginFrom: Instant?, lastLoginTo: Instant?): Long {
        val sql = StringBuilder("select count(*) from user_account")
        val arguments: MutableList<Any?> = ArrayList<Any?>()
        appendFilters(sql, arguments, query, lastLoginFrom, lastLoginTo)
        val count = jdbc!!.queryForObject<Long>(sql.toString(), Long::class.java, *arguments.toTypedArray())
        return if (count == null) 0L else count
    }

    fun findPage(
        query: String?,
        size: Int,
        offset: Long,
        lastLoginFrom: Instant?,
        lastLoginTo: Instant?
    ): MutableList<UserRecord> {
        val sql: StringBuilder = StringBuilder(
            """select id, email, nickname, name, role, status, created_at, last_login_at
from user_account"""
        )
        val arguments: MutableList<Any?> = ArrayList<Any?>()
        appendFilters(sql, arguments, query, lastLoginFrom, lastLoginTo)
        sql.append(" order by id desc limit ? offset ?")
        arguments.add(size)
        arguments.add(offset)
        return jdbc!!.query<UserRecord>(sql.toString(), RowMapper { rs: ResultSet?, row: Int ->
            UserRecord(
                rs!!.getLong("id"),
                rs.getString("email"),
                rs.getString("nickname"),
                rs.getString("name"),
                UserRole.valueOf(rs.getString("role")),
                UserStatus.valueOf(rs.getString("status")),
                rs.getObject<LocalDateTime?>("created_at", LocalDateTime::class.java).toInstant(ZoneOffset.UTC),
                rs.getObject<LocalDateTime?>("last_login_at", LocalDateTime::class.java).toInstant(ZoneOffset.UTC)
            )
        }, *arguments.toTypedArray())
    }

    fun statistics(asOf: Instant): StatisticsRecord? {
        val end = LocalDateTime.ofInstant(asOf, ZoneOffset.UTC)
        return jdbc!!.queryForObject<StatisticsRecord>(
            """select count(*) as total_user_count,
       count(*) filter (where last_login_at >= ? and last_login_at <= ?) as weekly_login_count,
       count(*) filter (where last_login_at >= ? and last_login_at <= ?) as monthly_login_count,
       count(*) filter (where created_at >= ? and created_at <= ?) as new_user_count
from user_account""", RowMapper { rs: ResultSet?, row: Int ->
                StatisticsRecord(
                    rs!!.getLong("total_user_count"), rs.getLong("weekly_login_count"),
                    rs.getLong("monthly_login_count"), rs.getLong("new_user_count")
                )
            }, end.minusDays(7), end, end.minusDays(30), end, end.minusDays(7), end
        )
    }

    fun findActivityCounts(userIds: MutableList<Long>): MutableMap<Long, ActivityCounts> {
        if (userIds.isEmpty()) return java.util.Map.of<Long, ActivityCounts>()
        val result: MutableMap<Long, ActivityCounts> = HashMap<Long, ActivityCounts>()
        namedJdbc.query(
            """select user_id, sum(search_count) as search_count,
       sum(post_count) as post_count, sum(comment_count) as comment_count
from (
    select user_id, count(*) as search_count, 0::bigint as post_count, 0::bigint as comment_count
    from chart_search_request where user_id in (:userIds) group by user_id
    union all
    select author_id, 0::bigint, count(*), 0::bigint
    from community_post
    where author_id in (:userIds) and deleted_at is null group by author_id
    union all
    select c.author_id, 0::bigint, 0::bigint, count(*)
    from community_comment c join community_post p on p.id = c.post_id
    where c.author_id in (:userIds) and not c.is_deleted and p.deleted_at is null
    group by c.author_id
) activity
group by user_id""",
            java.util.Map.of<String?, MutableList<Long>?>("userIds", userIds),
            RowCallbackHandler { rs: ResultSet ->
                result.put(
                    rs.getLong("user_id"), ActivityCounts(
                        rs.getLong("search_count"), rs.getLong("post_count"), rs.getLong("comment_count")
                    )
                )
            }
        )
        return result
    }

    private fun appendFilters(
        sql: StringBuilder, arguments: MutableList<Any?>, query: String?, lastLoginFrom: Instant?, lastLoginTo: Instant?
    ) {
        val conditions: MutableList<String> = ArrayList<String>()
        if (query != null) {
            val pattern = "%" + escapeLike(query.lowercase()) + "%"
            conditions.add(
                """(lower(email) like ? escape '\'
 or lower(nickname) like ? escape '\'
 or lower(name) like ? escape '\')"""
            )
            arguments.add(pattern)
            arguments.add(pattern)
            arguments.add(pattern)
        }
        if (lastLoginFrom != null) {
            conditions.add("last_login_at >= ?")
            arguments.add(LocalDateTime.ofInstant(lastLoginFrom, ZoneOffset.UTC))
        }
        if (lastLoginTo != null) {
            conditions.add("last_login_at <= ?")
            arguments.add(LocalDateTime.ofInstant(lastLoginTo, ZoneOffset.UTC))
        }
        if (!conditions.isEmpty()) sql.append(" where ").append(java.lang.String.join(" and ", conditions))
    }

    private fun escapeLike(value: kotlin.String): kotlin.String {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
    }

    @kotlin.jvm.JvmRecord
    data class UserRecord(
        val id: Long,
        val email: kotlin.String?,
        val nickname: kotlin.String?,
        val name: kotlin.String?,
        val role: UserRole?,
        val status: UserStatus?,
        val createdAt: Instant?,
        val lastLoginAt: Instant?
    )

    @kotlin.jvm.JvmRecord
    data class StatisticsRecord(
        val totalUserCount: Long, val loginUserCountLast7Days: Long, val loginUserCountLast30Days: Long,
        val newUserCountLast7Days: Long
    )

    @kotlin.jvm.JvmRecord
    data class ActivityCounts(
        val searchRequestCount: Long,
        val communityPostCount: Long,
        val communityCommentCount: Long
    ) {
        companion object { val ZERO: ActivityCounts = ActivityCounts(0, 0, 0) }
    }
}
