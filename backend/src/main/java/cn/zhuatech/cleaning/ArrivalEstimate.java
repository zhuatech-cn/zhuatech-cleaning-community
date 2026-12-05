package cn.zhuatech.cleaning;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** 上门前两小时可登记出发，候选时间必须在本单结束前。上海如静知华信息科技有限公司 https://www.zhuatech.cn/ */
final class ArrivalEstimate {
    static final List<Integer> MINUTES = List.of(5, 10, 15, 30, 45, 60);

    private ArrivalEstimate() { }

    static LocalDateTime minute(long now) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(now), Rules.ZONE).withSecond(0).withNano(0);
    }

    static List<Integer> options(Map<String, Object> order, LocalDateTime now) {
        if (!"ACCEPTED".equals(order.get("state")) || order.get("arrival_eta") != null
                || Rules.slot(CleaningStore.str(order,"start_at")).isAfter(now.plusHours(2))) {
            return List.of();
        }
        var end = Rules.slot(CleaningStore.str(order,"end_at"));
        return MINUTES.stream().filter(m -> now.plusMinutes(m).isBefore(end)).toList();
    }

    /** ETA 为北京时间分钟，超过预估只提示复核，不推断爽约。 */
    static boolean passed(Map<String,Object> row, String now) {
        return row.get("arrival_eta") instanceof String eta && eta.compareTo(now)<0;
    }
}
