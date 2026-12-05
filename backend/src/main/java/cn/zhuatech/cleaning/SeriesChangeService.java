package cn.zhuatech.cleaning;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import static cn.zhuatech.cleaning.CleaningStore.number;
import static cn.zhuatech.cleaning.CleaningStore.str;

/**
 * 从已授权订单定位周期组，仅办理逐笔确认的未来预约，不改写已履约或结算的单据。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 */
@Service
class SeriesChangeService {
    private final CleaningStore store;
    private final BookingService bookings;
    private final FulfillmentService fulfillment;
    private final TravelAdvice travel;

    SeriesChangeService(CleaningStore store, BookingService bookings, FulfillmentService fulfillment, TravelAdvice travel) {
        this.store = store;
        this.bookings = bookings;
        this.fulfillment = fulfillment;
        this.travel = travel;
    }

    record Selection(String id, Integer version, String result) { }
    record Request(String action, String time, String reason, List<Selection> selected,
                   @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                   String workerId) { }
    record Visit(String id, int version, String orderNo, String state, String start, String end,
                 String newStart, String newEnd, boolean assigned, String result,
                 @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                 TravelAdvice.Hint travelAdvice) {
        boolean selectable() { return "READY".equals(result) || "NO_CAPACITY".equals(result); }
    }

    /** 不修改预约；人力不足可重新进入待派池，同址冲突则不可提交。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Visit> preview(Identity.Actor actor, String anchorId, String action, String time, String workerId) {
        Rules.role(actor, "ADMIN", "DISPATCH", "CUSTOMER");
        boolean assign = "ASSIGN".equals(action);
        if (assign) Rules.role(actor,"ADMIN","DISPATCH");
        boolean move = "RESCHEDULE".equals(action);
        Rules.require(move || assign || "CANCEL".equals(action), "不支持的周期办理方式");
        Rules.require(!move || (time != null && time.matches("(?:[01][0-9]|2[0-3]):[0-5][0-9]")), "上门时刻须为 HH:mm");
        var anchor = bookings.scoped(actor, anchorId);
        var rows = store.rows("""
                SELECT id,order_no,version,state,worker_id,start_at,end_at,duration_min,customer_id,area_id,address_text,service_id
                FROM cleaning_order WHERE customer_id=? AND series_id=? ORDER BY start_at,id
                """, anchor.get("customer_id"), anchor.get("series_id"));
        Rules.require(rows.size()>1 && rows.size()<=12, "此订单不是可批量办理的周期预约");
        var capacity = assign ? fulfillment.seriesCapacity(anchor,workerId) : Map.<String,String>of();
        var hints = assign ? travel.evaluate(rows.stream().filter(r->"PENDING".equals(r.get("state"))
                && "READY".equals(capacity.get(str(r,"id")))).map(r->TravelAdvice.Stop.of(r,str(r,"id"),workerId)).toList())
                : Map.<String,TravelAdvice.Hint>of();
        var now = Instant.ofEpochMilli(store.now()).atZone(Rules.ZONE).toLocalDateTime();
        var visits = new ArrayList<Visit>();
        for (var row : rows) {
            String id = str(row,"id"), start = str(row,"start_at"), end = str(row,"end_at"), state = str(row,"state");
            String proposed = move ? start.substring(0,10)+"T"+time : start;
            var next = Rules.slot(proposed);
            String until = move ? next.plusMinutes(number(row,"duration_min")).format(Rules.SLOT) : end;
            String result = "READY";
            if (start.compareTo(str(anchor,"start_at"))<0) result = "BEFORE_ANCHOR";
            else if (!List.of("PENDING","ASSIGNED","ACCEPTED").contains(state)) result = "PROTECTED";
            else if (!Rules.slot(start).isAfter(now)) result = "PAST";
            else if (assign && row.get("worker_id")!=null) result = workerId.equals(row.get("worker_id")) ? "SAME_WORKER" : "OTHER_WORKER";
            else if (assign) result = "PENDING".equals(state) ? capacity.get(id) : "PROTECTED";
            else if (move && proposed.equals(start)) result = "UNCHANGED";
            else if (move && (!next.isAfter(now) || next.isAfter(now.plusDays(370)))) result = "OUT_OF_RANGE";
            else if (move && bookings.addressBusy(row.get("customer_id"),row.get("address_text"),row.get("area_id"),proposed,until,id))
                result = "ADDRESS_BUSY";
            else if (move && !bookings.availableAt(row,next)) result = "NO_CAPACITY";
            visits.add(new Visit(id, number(row,"version"),str(row,"order_no"),state,start,end,proposed,until,
                    row.get("worker_id")!=null,result,"READY".equals(result)?hints.get(id):null));
        }
        return visits;
    }

    /** 写锁内复核版本、状态和归属；复用单笔状态机，任一失败整批回滚。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String,Object> change(Identity.Actor actor, String anchor, String key, Request input) {
        Rules.role(actor,"ADMIN","DISPATCH","CUSTOMER");
        boolean assign = "ASSIGN".equals(input.action());
        if (assign) Rules.role(actor,"ADMIN","DISPATCH");
        String reason = assign ? "" : Rules.required(input.reason(),300,"批量办理原因");
        Rules.require(input.selected()!=null && !input.selected().isEmpty() && input.selected().size()<=12,"请勾选1至12次预约");
        return store.once(actor,key,"SERIES_CHANGE:"+anchor,input,() -> {
            var visits = preview(actor,anchor,input.action(),input.time(),input.workerId()).stream()
                    .collect(Collectors.toMap(Visit::id,Function.identity()));
            var seen = new HashSet<String>();
            int released = 0;
            for (var choice : input.selected()) {
                Rules.require(choice!=null && choice.id()!=null && choice.version()!=null && seen.add(choice.id()),"选择无效或重复");
                var visit = visits.get(choice.id());
                Rules.conflict(visit!=null && visit.selectable() && visit.version()==choice.version()
                        && visit.result().equals(choice.result()),"预约已变化，请重新预览");
                if (visit.assigned()) released++;
                fulfillment.apply(actor,visit.id(),new FulfillmentService.Change(input.action(),visit.version(),assign?input.workerId():null,
                        visit.newStart(),"周期办理："+reason,null,null,null,null,null,null,null));
            }
            if (assign) store.audit(actor,"SERIES_ASSIGN",anchor,"保洁员："+input.workerId()+"；订单："+String.join(",",seen));
            return Map.of("changed",seen.size(),"released",released);
        });
    }
}
