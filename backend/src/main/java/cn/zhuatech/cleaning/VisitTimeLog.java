package cn.zhuatech.cleaning;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 从原单开工和提交验收事件读取实际用时，不改预约、收款和审计原文。
 * 行序用事件主键，同一毫秒的操作仍能区分；缺少匹配事件不推算工时。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 */
@Service
class VisitTimeLog {
    private static final int PAGE_SIZE=20;
    private static final String SOURCE="""
            FROM (
                SELECT id, actor_id, actor_name, action_code, gmt_create,
                       ROW_NUMBER() OVER (PARTITION BY action_code ORDER BY id) AS visit_no,
                       LEAD(action_code) OVER (ORDER BY id) AS next_action,
                       LEAD(actor_id) OVER (ORDER BY id) AS next_actor,
                       LEAD(gmt_create) OVER (ORDER BY id) AS next_at
                FROM order_event WHERE order_id=? AND action_code IN ('START','COMPLETE')
            ) visits WHERE action_code='START'
            """;
    private final CleaningStore store;
    private final BookingService bookings;

    VisitTimeLog(CleaningStore store,BookingService bookings) {
        this.store=store;
        this.bookings=bookings;
    }

    /** 客户仅看已提交轮次，保洁员只看本人轮次，财务不借此接口查看人员记录。 */
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> read(Identity.Actor actor,String id,int page) {
        Rules.role(actor,"ADMIN","DISPATCH","CUSTOMER","WORKER");
        var order=bookings.scoped(actor,id);
        Rules.require(page>=1 && page<=5000,"页码超出范围");
        var args=new ArrayList<Object>();
        args.add(id);
        String source=SOURCE;
        if ("CUSTOMER".equals(actor.role())) {
            source+=" AND next_action='COMPLETE' AND next_actor=actor_id AND next_at>=gmt_create";
        } else if ("WORKER".equals(actor.role())) {
            source+=" AND actor_id=?";
            args.add(actor.id());
        }
        long total=store.count("SELECT COUNT(*) "+source,args.toArray());
        long asOf=store.now();
        args.add(PAGE_SIZE);
        args.add((page-1)*PAGE_SIZE);
        var rows=store.rows("SELECT * "+source+" ORDER BY id DESC LIMIT ? OFFSET ?",args.toArray())
                .stream().map(row->entry(row,order,asOf)).toList();
        return Map.of("rows",rows,"total",total,"pageSize",PAGE_SIZE,"asOf",asOf);
    }

    private static Map<String,Object> entry(Map<String,Object> row,Map<String,Object> order,long asOf) {
        long from=CleaningStore.amount(row,"gmt_create");
        var result=new LinkedHashMap<String,Object>();
        result.put("round",row.get("visit_no"));
        result.put("workerName",row.get("actor_name"));
        result.put("startAt",from);
        boolean sameWorker=Objects.equals(row.get("actor_id"),row.get("next_actor"));
        if ("COMPLETE".equals(row.get("next_action")) && sameWorker && CleaningStore.amount(row,"next_at")>=from) {
            long to=CleaningStore.amount(row,"next_at");
            result.put("state","SUBMITTED");
            result.put("endAt",to);
            result.put("minutes",(to-from)/60_000L);
        } else if (row.get("next_action")==null && "WORKING".equals(order.get("state"))
                && Objects.equals(order.get("worker_id"),row.get("actor_id")) && asOf>=from) {
            result.put("state","RUNNING");
            result.put("minutes",(asOf-from)/60_000L);
        } else {
            result.put("state","UNPAIRED");
        }
        return result;
    }
}
