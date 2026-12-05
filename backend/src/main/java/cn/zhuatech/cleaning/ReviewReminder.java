package cn.zhuatech.cleaning;

import java.time.Duration;
import java.util.Map;

/** 验收提醒按本轮提交计算；返工不继承此前提醒。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/ */
final class ReviewReminder {
    static final long INTERVAL=Duration.ofHours(24).toMillis();
    static final String LAST="""
            (SELECT MAX(r.gmt_create) FROM order_event r WHERE r.order_id=o.id AND r.action_code='REMIND_REVIEW'
            AND r.id>(SELECT MAX(c.id) FROM order_event c WHERE c.order_id=r.order_id AND c.action_code='COMPLETE'))
            """;
    static final String DUE="o.state='REVIEW' AND o.finished_at<=? AND COALESCE("+LAST+",0)<=?";
    private ReviewReminder() { }

    static long count(CleaningStore store,long now) {
        return store.count("SELECT COUNT(*) FROM cleaning_order o WHERE "+DUE,now-INTERVAL,now-INTERVAL);
    }

    static Long last(CleaningStore store,String id) {
        var value=(Number)store.one("SELECT "+LAST+" AS last_at FROM cleaning_order o WHERE o.id=?",id).get("last_at");
        return value==null?null:value.longValue();
    }

    static boolean due(Map<String,Object> order,Long last,long now) {
        return "REVIEW".equals(order.get("state")) && order.get("finished_at") instanceof Number submitted
                && submitted.longValue()<=now-INTERVAL && (last==null || last<=now-INTERVAL);
    }
}
