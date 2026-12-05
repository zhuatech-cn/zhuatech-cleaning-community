package cn.zhuatech.cleaning;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * SQL 查询及写事务守卫。首版为单组织，跨实例共享数据库行锁，不使用 JVM 锁。
 *
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 * @since 2026-11-29
 */
@Repository
class CleaningStore {
    private final JdbcTemplate db;
    private final Clock clock;
    private final JsonMapper json;

    CleaningStore(JdbcTemplate db, Clock clock, JsonMapper json) {
        this.db = db;
        this.clock = clock;
        this.json = json;
    }

    long now() {
        return clock.millis();
    }

    int update(String sql, Object... params) {
        return db.update(sql, params);
    }

    List<Map<String, Object>> rows(String sql, Object... params) {
        return db.queryForList(sql, params);
    }

    Map<String, Object> one(String sql, Object... params) {
        var rows = rows(sql, params);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "记录不存在或不可访问");
        }
        return rows.getFirst();
    }

    long count(String sql, Object... params) {
        return db.queryForObject(sql, Long.class, params);
    }

    /** 写事务内先取锁，再读状态、检查资源与写入。 */
    void lock(Identity.Actor actor) {
        one("SELECT id FROM write_guard WHERE id=1 FOR UPDATE");
        Rules.permitted(count("SELECT COUNT(*) FROM account WHERE id=? AND active=1", actor.id()) == 1);
    }

    /** 同一账号、同一请求键、同一正文只执行一次。失败随事务回滚。 */
    @SuppressWarnings("unchecked")
    Map<String, Object> once(Identity.Actor actor, String key, String action, Object body,
                             Supplier<Map<String, Object>> handler) {
        Rules.require(key != null && key.matches("[A-Za-z0-9_-]{8,64}"), "缺少有效的 Idempotency-Key");
        lock(actor);
        String fingerprint = Identity.digest(action + "\n" + json.writeValueAsString(body));
        var matches = rows("SELECT fingerprint,response_text FROM submitted_request WHERE actor_id=? AND request_key=?",
                actor.id(), key);
        if (!matches.isEmpty()) {
            var previous = matches.getFirst();
            Rules.conflict(fingerprint.equals(previous.get("fingerprint")), "请求标识已用于不同内容");
            return json.readValue((String) previous.get("response_text"), LinkedHashMap.class);
        }
        Map<String, Object> result = handler.get();
        update("INSERT INTO submitted_request(actor_id,request_key,fingerprint,response_text,gmt_create)"
                        + " VALUES (?,?,?,?,?)",
                actor.id(), key, fingerprint, json.writeValueAsString(result), now());
        return result;
    }

    void audit(Identity.Actor actor, String action, String id) {
        audit(actor, action, id, null);
    }

    /** 记录关键管理操作的前后变化与原因。 */
    void audit(Identity.Actor actor, String action, String id, String detail) {
        update("INSERT INTO admin_event(actor_id,actor_name,action_code,object_id,gmt_create,detail) VALUES (?,?,?,?,?,?)",
                actor.id(), actor.name(), action, id, now(), detail);
    }

    static int number(Map<String, Object> row, String field) {
        return ((Number) row.get(field)).intValue();
    }

    static long amount(Map<String, Object> row, String field) {
        return ((Number) row.get(field)).longValue();
    }

    static String str(Map<String, Object> row, String field) {
        return (String) row.get(field);
    }
}
