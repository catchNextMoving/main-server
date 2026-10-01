package wcwdfu.weasel.admin.user.infra;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.domain.UserStatus;

@Repository
public class AdminUserDirectoryRepository {

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;

    public AdminUserDirectoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.namedJdbc = new NamedParameterJdbcTemplate(jdbc);
    }

    public long count(String query, Instant lastLoginFrom, Instant lastLoginTo) {
        StringBuilder sql = new StringBuilder("select count(*) from user_account");
        List<Object> arguments = new ArrayList<>();
        appendFilters(sql, arguments, query, lastLoginFrom, lastLoginTo);
        Long count = jdbc.queryForObject(sql.toString(), Long.class, arguments.toArray());
        return count == null ? 0L : count;
    }

    public List<UserRecord> findPage(String query, int size, long offset, Instant lastLoginFrom, Instant lastLoginTo) {
        StringBuilder sql = new StringBuilder("""
            select id, email, nickname, name, role, status, created_at, last_login_at
            from user_account
            """);
        List<Object> arguments = new ArrayList<>();
        appendFilters(sql, arguments, query, lastLoginFrom, lastLoginTo);
        sql.append(" order by id desc limit ? offset ?");
        arguments.add(size);
        arguments.add(offset);
        return jdbc.query(sql.toString(), (rs, row) -> new UserRecord(
            rs.getLong("id"),
            rs.getString("email"),
            rs.getString("nickname"),
            rs.getString("name"),
            UserRole.valueOf(rs.getString("role")),
            UserStatus.valueOf(rs.getString("status")),
            rs.getObject("created_at", LocalDateTime.class).toInstant(ZoneOffset.UTC),
            rs.getObject("last_login_at", LocalDateTime.class).toInstant(ZoneOffset.UTC)
        ), arguments.toArray());
    }

    public StatisticsRecord statistics(Instant asOf) {
        LocalDateTime end = LocalDateTime.ofInstant(asOf, ZoneOffset.UTC);
        return jdbc.queryForObject("""
            select count(*) as total_user_count,
                   count(*) filter (where last_login_at >= ? and last_login_at <= ?) as weekly_login_count,
                   count(*) filter (where last_login_at >= ? and last_login_at <= ?) as monthly_login_count,
                   count(*) filter (where created_at >= ? and created_at <= ?) as new_user_count
            from user_account
            """, (rs, row) -> new StatisticsRecord(
                rs.getLong("total_user_count"), rs.getLong("weekly_login_count"),
                rs.getLong("monthly_login_count"), rs.getLong("new_user_count")
            ), end.minusDays(7), end, end.minusDays(30), end, end.minusDays(7), end);
    }

    public Map<Long, ActivityCounts> findActivityCounts(List<Long> userIds) {
        if (userIds.isEmpty()) return Map.of();
        Map<Long, ActivityCounts> result = new HashMap<>();
        namedJdbc.query("""
            select user_id, sum(search_count) as search_count,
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
            group by user_id
            """, Map.of("userIds", userIds), (RowCallbackHandler) rs ->
                result.put(rs.getLong("user_id"), new ActivityCounts(
                    rs.getLong("search_count"), rs.getLong("post_count"), rs.getLong("comment_count")
                ))
        );
        return result;
    }

    private void appendFilters(
        StringBuilder sql, List<Object> arguments, String query, Instant lastLoginFrom, Instant lastLoginTo
    ) {
        List<String> conditions = new ArrayList<>();
        if (query != null) {
            String pattern = "%" + escapeLike(query.toLowerCase(Locale.ROOT)) + "%";
            conditions.add("""
                (lower(email) like ? escape '\\'
                 or lower(nickname) like ? escape '\\'
                 or lower(name) like ? escape '\\')
                """);
            arguments.add(pattern);
            arguments.add(pattern);
            arguments.add(pattern);
        }
        if (lastLoginFrom != null) {
            conditions.add("last_login_at >= ?");
            arguments.add(LocalDateTime.ofInstant(lastLoginFrom, ZoneOffset.UTC));
        }
        if (lastLoginTo != null) {
            conditions.add("last_login_at <= ?");
            arguments.add(LocalDateTime.ofInstant(lastLoginTo, ZoneOffset.UTC));
        }
        if (!conditions.isEmpty()) sql.append(" where ").append(String.join(" and ", conditions));
    }

    private String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    public record UserRecord(
        long id, String email, String nickname, String name, UserRole role,
        UserStatus status, Instant createdAt, Instant lastLoginAt
    ) {
    }

    public record StatisticsRecord(
        long totalUserCount, long loginUserCountLast7Days, long loginUserCountLast30Days,
        long newUserCountLast7Days
    ) {
    }

    public record ActivityCounts(long searchRequestCount, long communityPostCount, long communityCommentCount) {
        public static final ActivityCounts ZERO = new ActivityCounts(0, 0, 0);
    }
}
