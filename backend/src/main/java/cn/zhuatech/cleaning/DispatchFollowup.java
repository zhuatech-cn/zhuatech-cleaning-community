package cn.zhuatech.cleaning;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 派工跟进直接读取预约和办理记录，不另建任务副本。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 */
@Service
class DispatchFollowup {
    // 用派工事件序号划分轮次，即使同一人先退单再接回，也不能继承前一轮提醒。
    static final String REMINDER_TIME = """
            (SELECT MAX(r.gmt_create) FROM order_event r WHERE r.order_id=o.id AND r.action_code='REMIND_ACCEPT'
             AND r.id>(SELECT MAX(s.id) FROM order_event s WHERE s.order_id=r.order_id
             AND s.action_code IN ('ASSIGN','EXTRAS_CHANGE') AND s.after_state='ASSIGNED'))
            """;
    private final CleaningStore store;

    DispatchFollowup(CleaningStore store) {
        this.store = store;
    }

    private record Selection(String sql,List<Object> args) { }

    /** 计数与明细共用条件；过时未开工与入户受阻互斥。所有时间使用同一业务时钟。 */
    private Selection select(String stage,String timing,String day,ZonedDateTime clock) {
        Rules.require(Set.of("ASSIGNED","ACCEPTED","EN_ROUTE","ACCESS_ISSUE","STALLED","OVERTIME").contains(stage),"跟进类型无效");
        boolean overdue = "STALLED".equals(stage) || "OVERTIME".equals(stage);
        Rules.require("ALL".equals(timing) || (!overdue && Set.of("SOON","EXPIRED").contains(timing)) ||
                ("EN_ROUTE".equals(stage) && "ETA_PASSED".equals(timing)),"时段筛选无效");
        String now = clock.format(Rules.SLOT);
        var args = new ArrayList<Object>();
        StringBuilder source = new StringBuilder(" FROM cleaning_order o JOIN account w ON w.id=o.worker_id"
                + " JOIN service_area a ON a.id=o.area_id WHERE o.state=?");
        args.add(switch(stage) { case "EN_ROUTE" -> "ACCEPTED"; case "ACCESS_ISSUE","STALLED" -> "ARRIVED";
            case "OVERTIME" -> "WORKING"; default -> stage; });
        if (overdue) {
            source.append(" AND o.end_at<=?");
            args.add(now);
            if ("STALLED".equals(stage)) {
                source.append(" AND o.access_issue IS NULL");
            }
        }
        if ("ACCESS_ISSUE".equals(stage)) {
            source.append(" AND o.access_issue IS NOT NULL");
        }
        if ("EN_ROUTE".equals(stage)) {
            source.append(" AND o.arrival_eta IS NOT NULL");
        }
        if ("ACCEPTED".equals(stage)) {
            source.append(" AND o.start_at<=?");
            args.add(now);
        }
        if ("SOON".equals(timing)) {
            source.append(" AND o.start_at<=? AND o.end_at>?");
            args.add(clock.plusHours(2).format(Rules.SLOT));
            args.add(now);
        } else if ("ETA_PASSED".equals(timing)) {
            source.append(" AND o.arrival_eta<?");
            args.add(now);
        } else if ("EXPIRED".equals(timing)) {
            source.append(" AND o.end_at<=?");
            args.add(now);
        }
        if (!day.isEmpty()) {
            var date = BookingService.date(day);
            source.append(" AND o.start_at>=? AND o.start_at<?");
            args.add(date+"T00:00");
            args.add(date.plusDays(1)+"T00:00");
        }
        return new Selection(source.toString(),List.copyOf(args));
    }

    private long count(Selection selection) {
        return store.count("SELECT COUNT(*)"+selection.sql(),selection.args().toArray());
    }

    /** 独立于报表期间，待办跟随订单状态自动进入和移出。 */
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String,Object> attention(Identity.Actor actor) {
        Rules.role(actor,"ADMIN","DISPATCH");
        var clock=Instant.ofEpochMilli(store.now()).atZone(Rules.ZONE);
        return Map.of("asOf",clock.format(Rules.SLOT),"onsitePending",store.count("SELECT COUNT(*) FROM onsite_change WHERE state='OPEN'"),
                "reviewDue",ReviewReminder.count(store,clock.toInstant().toEpochMilli()),
                "feedbackDue",store.count("SELECT COUNT(*) FROM visit_feedback f WHERE "+VisitFeedback.DUE,
                clock.toInstant().toEpochMilli()),"counts",Map.of(
                "EN_ROUTE",count(select("EN_ROUTE","ETA_PASSED","",clock)),
                "ACCESS_ISSUE",count(select("ACCESS_ISSUE","ALL","",clock)),
                "STALLED",count(select("STALLED","ALL","",clock)),
                "OVERTIME",count(select("OVERTIME","ALL","",clock))));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> list(Identity.Actor actor, int page, String stage, String timing, String day) {
        Rules.role(actor,"ADMIN","DISPATCH");
        Rules.require(page >= 1 && page <= 5000,"页码无效");
        var clock=Instant.ofEpochMilli(store.now()).atZone(Rules.ZONE);
        String now=clock.format(Rules.SLOT);
        Selection selection=select(stage,timing,day,clock);
        String source=selection.sql();
        var args=new ArrayList<>(selection.args());
        long total=count(selection);
        args.add(now);
        args.add((page-1)*20);
        var rows = store.rows("SELECT o.id,o.order_no,o.service_title,o.start_at,o.end_at,o.accepted_at,o.arrival_eta,o.access_issue,"
                + "w.display_name AS worker_name,a.title AS area_title,"
                + "(SELECT e.gmt_create FROM order_event e WHERE e.order_id=o.id AND e.action_code IN ('ASSIGN','EXTRAS_CHANGE') AND e.after_state='ASSIGNED' "
                + "ORDER BY e.id DESC LIMIT 1) AS assigned_at,"
                + REMINDER_TIME + " AS reminder_at" + source
                + " ORDER BY CASE WHEN o.end_at<=? THEN 1 ELSE 0 END,o.start_at,o.id LIMIT 20 OFFSET ?",args.toArray());
        for (var row : rows) {
            row.put("arrival_eta_passed",ArrivalEstimate.passed(row,now));
            String start = CleaningStore.str(row,"start_at");
            String end = CleaningStore.str(row,"end_at");
            row.put("timing",end.compareTo(now)<=0 ? "EXPIRED" : start.compareTo(now)<=0 ? "DUE"
                    : start.compareTo(clock.plusHours(2).format(Rules.SLOT))<=0 ? "SOON" : "FUTURE");
        }
        return Map.of("rows",rows,"total",total);
    }
}
