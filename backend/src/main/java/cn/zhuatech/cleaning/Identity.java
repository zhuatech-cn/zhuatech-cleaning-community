package cn.zhuatech.cleaning;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 管理账号与可撤销会话。数据库不保存明文会话凭证。
 *
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 * @since 2026-11-29
 */
@Service
class Identity implements ApplicationRunner {
    private static final Set<String> ROLES = Set.of("ADMIN", "DISPATCH", "WORKER", "CUSTOMER", "FINANCE");
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(12);
    private final String dummyHash = encoder.encode(Rules.id());
    private final SecureRandom random = new SecureRandom();
    private final JdbcTemplate db;
    private final Clock clock;
    private final String initialPassword;
    private final boolean localDatabaseAllowed;
    private final String url;

    record Actor(String id, String username, String name, String role) {
    }

    record Login(String token, Actor actor) {
    }

    record AccountInput(String username, String name, String role, String password) {
    }

    Identity(JdbcTemplate db, Clock clock, @Value("${cleaning.admin-password}") String initialPassword,
             @Value("${cleaning.local-database-allowed}") boolean localDatabaseAllowed,
             @Value("${spring.datasource.url}") String url) {
        this.db = db;
        this.clock = clock;
        this.initialPassword = initialPassword;
        this.localDatabaseAllowed = localDatabaseAllowed;
        this.url = url;
    }

    /** 首次启动只引导管理员，不写入演示数据。 */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void run(ApplicationArguments args) {
        Rules.require(localDatabaseAllowed || !url.startsWith("jdbc:h2:"), "本地 H2 须显式启用");
        db.queryForObject("SELECT id FROM write_guard WHERE id=1 FOR UPDATE", Integer.class);
        int admins = db.queryForObject("SELECT COUNT(*) FROM account WHERE role_code='ADMIN'", Integer.class);
        if (admins == 0) {
            create(new AccountInput("admin", "系统管理员", "ADMIN", initialPassword));
        }
    }

    /** 按账户名创建账号；由管理服务持有写锁。 */
    String create(AccountInput input) {
        String name = username(input.username());
        Rules.require(input.role() != null && ROLES.contains(input.role()), "角色无效");
        Rules.conflict(db.queryForObject("SELECT COUNT(*) FROM account WHERE username=?", Integer.class, name)
                == 0, "登录账号已存在");
        validatePassword(input.password());
        String id = Rules.id();
        db.update("INSERT INTO account(id,username,password_hash,display_name,role_code,active) VALUES (?,?,?,?,?,1)",
                id, name, encoder.encode(input.password()), Rules.required(input.name(), 80, "姓名"), input.role());
        return id;
    }

    /** 登录并签发 8 小时会话。 */
    Login login(String username, String password) {
        var rows = db.queryForList(
                "SELECT id,username,display_name,role_code,password_hash FROM account WHERE username=? AND active=1",
                username(username));
        String hash = rows.isEmpty() ? dummyHash : (String) rows.getFirst().get("password_hash");
        boolean match = password != null && password.getBytes(StandardCharsets.UTF_8).length <= 72
                && encoder.matches(password, hash);
        if (!match || rows.isEmpty()) {
            throw unauthorized();
        }
        var record = rows.getFirst();
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(random.generateSeed(32));
        long now = clock.millis();
        db.update("DELETE FROM login_session WHERE expires_at<=?", now);
        db.update("INSERT INTO login_session(token_hash,account_id,expires_at) VALUES (?,?,?)",
                digest(token), record.get("id"), now + Duration.ofHours(8).toMillis());
        return new Login(token, new Actor((String) record.get("id"), (String) record.get("username"),
                (String) record.get("display_name"), (String) record.get("role_code")));
    }

    /** 每次访问复查会话和账户启用状态。 */
    Actor requireActor(String header) {
        String hash = bearerHash(header);
        List<Actor> actors = db.query("""
                SELECT a.id,a.username,a.display_name,a.role_code
                FROM login_session s JOIN account a ON a.id=s.account_id
                WHERE s.token_hash=? AND s.expires_at>? AND a.active=1
                """, (rs, rowNum) -> new Actor(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)),
                hash, clock.millis());
        if (actors.isEmpty()) {
            throw unauthorized();
        }
        return actors.getFirst();
    }

    /** 退出只撤销当前会话。 */
    void logout(String header) {
        db.update("DELETE FROM login_session WHERE token_hash=?", bearerHash(header));
    }

    /** 改密需验证原口令，并撤销此账号全部会话。 */
    @Transactional(rollbackFor = Exception.class)
    public void changePassword(Actor actor, String current, String replacement) {
        validatePassword(replacement);
        String hash = db.queryForObject("SELECT password_hash FROM account WHERE id=? FOR UPDATE",
                String.class, actor.id());
        Rules.require(current != null && current.getBytes(StandardCharsets.UTF_8).length <= 72
                && encoder.matches(current, hash), "原密码不正确");
        db.update("UPDATE account SET password_hash=? WHERE id=?", encoder.encode(replacement), actor.id());
        db.update("DELETE FROM login_session WHERE account_id=?", actor.id());
    }

    static String digest(String payload) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    private static String bearerHash(String header) {
        if (header == null || !header.matches("Bearer [A-Za-z0-9_-]{43}")) {
            throw unauthorized();
        }
        return digest(header.substring(7));
    }

    private static String username(String value) {
        String username = Rules.required(value, 40, "登录账号").toLowerCase(Locale.ROOT);
        Rules.require(username.matches("[a-z0-9][a-z0-9._-]{2,39}"), "账号须为3至40位字母、数字或 ._-");
        return username;
    }

    private static void validatePassword(String value) {
        Rules.require(value != null && !value.isBlank() && value.length() >= 12
                && value.getBytes(StandardCharsets.UTF_8).length <= 72, "密码至少12字符且最多72字节");
    }

    private static ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "账号、密码错误或会话已失效");
    }
}
