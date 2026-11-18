package cn.campusmarket.user.infrastructure;

import cn.campusmarket.user.application.UserAccountStore;
import cn.campusmarket.user.domain.UserAccount;
import cn.campusmarket.user.domain.UserRole;
import java.util.EnumSet;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcUserAccountStore implements UserAccountStore {
    private static final String CREATE_IF_ABSENT =
            """
            INSERT INTO market_user (email, email_verified_at)
            VALUES (?, CURRENT_TIMESTAMP(6))
            ON DUPLICATE KEY UPDATE email = email
            """;
    private static final String SELECT_ACCOUNT =
            """
            SELECT u.id, u.email, r.role_name
            FROM market_user u
            LEFT JOIN market_user_role r ON u.id = r.user_id
            WHERE
            """;
    private static final String GRANT_DELIVERY =
            """
            INSERT INTO market_user_role (user_id, role_name) VALUES (?, ?)
            ON DUPLICATE KEY UPDATE role_name = role_name
            """;
    private static final String REVOKE_DELIVERY =
            "DELETE FROM market_user_role WHERE user_id = ? AND role_name = ?";

    private final JdbcTemplate jdbc;

    public JdbcUserAccountStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public UserAccount findOrCreateVerifiedAccount(String normalizedEmail) {
        jdbc.update(CREATE_IF_ABSENT, normalizedEmail);
        return findAccount(SELECT_ACCOUNT + " u.email = ?", normalizedEmail).orElseThrow();
    }

    @Override
    public Optional<UserAccount> findById(long id) {
        return findAccount(SELECT_ACCOUNT + " u.id = ?", id);
    }

    @Override
    public void setDeliveryRole(long id, boolean granted) {
        jdbc.update(granted ? GRANT_DELIVERY : REVOKE_DELIVERY, id, UserRole.DELIVERY_AGENT.name());
    }

    private Optional<UserAccount> findAccount(String sql, Object searchValue) {
        return jdbc.query(
                sql,
                rows -> {
                    if (!rows.next()) {
                        return Optional.empty();
                    }
                    long id = rows.getLong("id");
                    String email = rows.getString("email");
                    var platformRoles = EnumSet.noneOf(UserRole.class);
                    do {
                        String roleName = rows.getString("role_name");
                        if (roleName != null) {
                            platformRoles.add(UserRole.valueOf(roleName));
                        }
                    } while (rows.next());
                    return Optional.of(new UserAccount(id, email, platformRoles));
                },
                searchValue);
    }
}
