package cn.zhuatech.cleaning;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.UUID;

/**
 * 业务输入及错误转换。
 *
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 * @since 2026-11-29
 */
final class Rules {
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    static final DateTimeFormatter SLOT = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm");

    private Rules() {
    }

    static String id() {
        return UUID.randomUUID().toString();
    }

    static String required(String value, int max, String label) {
        String text = value == null ? "" : value.strip();
        require(!text.isEmpty() && text.length() <= max, label + "必填且不得超过" + max + "字符");
        return text;
    }

    static String optional(String value, int max, String label) {
        return value == null || value.isBlank() ? "" : required(value, max, label);
    }

    static LocalDateTime slot(String text) {
        try {
            LocalDateTime value = LocalDateTime.parse(required(text, 16, "预约时间"));
            require(value.format(SLOT).equals(text), "时间须精确到分钟");
            return value;
        } catch (DateTimeParseException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "无效的日期或时间");
        }
    }

    static void require(boolean valid, String message) {
        if (!valid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        }
    }

    static void conflict(boolean valid, String message) {
        if (!valid) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, message);
        }
    }

    static void permitted(boolean authorized) {
        if (!authorized) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权办理");
        }
    }

    static void role(Identity.Actor actor, String... roles) {
        permitted(Arrays.asList(roles).contains(actor.role()));
    }
}
