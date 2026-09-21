package wcwdfu.weasel.admin.user.infra;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import wcwdfu.weasel.user.account.domain.UserRole;

@Repository
public class AdminUserDirectoryRepository {

    private final JdbcTemplate jdbc;

    public AdminUserDirectoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long count(String query) {
        StringBuilder sql = new StringBuilder("select count(*) from user_account");
        List<Object> arguments = new ArrayList<>();
        appendSearch(sql, arguments, query);
        Long count = jdbc.queryForObject(sql.toString(), Long.class, arguments.toArray());
        return count == null ? 0L : count;
    }

    public List<UserRecord> findPage(String query, int size, long offset) {
        StringBuilder sql = new StringBuilder("""
            select id, email, nickname, name, role
            from user_account
            """);
        List<Object> arguments = new ArrayList<>();
        appendSearch(sql, arguments, query);
        sql.append(" order by id desc limit ? offset ?");
        arguments.add(size);
        arguments.add(offset);
        return jdbc.query(sql.toString(), (rs, row) -> new UserRecord(
            rs.getLong("id"),
            rs.getString("email"),
            rs.getString("nickname"),
            rs.getString("name"),
            UserRole.valueOf(rs.getString("role"))
        ), arguments.toArray());
    }

    private void appendSearch(StringBuilder sql, List<Object> arguments, String query) {
        if (query == null) return;
        String pattern = "%" + escapeLike(query.toLowerCase(Locale.ROOT)) + "%";
        sql.append("""
             where lower(email) like ? escape '\\'
                or lower(nickname) like ? escape '\\'
                or lower(name) like ? escape '\\'
            """);
        arguments.add(pattern);
        arguments.add(pattern);
        arguments.add(pattern);
    }

    private String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    public record UserRecord(long id, String email, String nickname, String name, UserRole role) {
    }
}
