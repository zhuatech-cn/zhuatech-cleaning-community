package cn.zhuatech.cleaning;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static cn.zhuatech.cleaning.CleaningStore.amount;
import static cn.zhuatech.cleaning.CleaningStore.number;
import static cn.zhuatech.cleaning.CleaningStore.str;

/**
 * 管理派工、接单、履约、复检和收款，所有变化串联到同一预约。
 *
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 * @since 2026-11-29
 */
@Service
class FulfillmentService {
    private static final Set<String> PRE_ARRIVAL = Set.of("PENDING", "ASSIGNED", "ACCEPTED");
    private static final Set<String> CHANNELS = Set.of("CASH", "BANK", "POS", "OTHER");
    /** 列表人数和提交派工使用同一口径：在岗、覆盖整个服务、无占用。o 是预约，a 是账号。 */
    private static final String HAS_SHIFT = """
            EXISTS (SELECT 1 FROM worker_shift s WHERE s.worker_id=a.id AND s.area_id=o.area_id
              AND s.active=1 AND s.start_at<=o.start_at AND s.end_at>=o.end_at)
            """;
    private static final String IS_FREE = """
            NOT EXISTS (SELECT 1 FROM worker_busy_slot busy WHERE busy.worker_id=a.id
              AND busy.start_at<o.end_at AND busy.end_at>o.start_at)
            """;
    private static final String MATCH = "a.role_code='WORKER' AND a.active=1 AND (o.worker_id IS NULL OR a.id<>o.worker_id)"
            + " AND " + ServiceWorkerScope.FOR_ORDER + " AND " + HAS_SHIFT + " AND " + IS_FREE;
    private static final Set<String> QUEUE_CAUSES = Set.of("BOOK", "DECLINE", "UNASSIGN", "RESCHEDULE", "REWORK");
    private static final String QUEUE_FROM = """
             FROM cleaning_order o JOIN service_area ar ON ar.id=o.area_id JOIN service_catalog svc ON svc.id=o.service_id
             JOIN order_event e ON e.id=(SELECT MAX(ev.id) FROM order_event ev WHERE ev.order_id=o.id
               AND ev.action_code IN ('BOOK','DECLINE','UNASSIGN','RESCHEDULE','REWORK') AND ev.after_state='PENDING')
             WHERE o.state='PENDING' AND o.worker_id IS NULL
            """;
    private final CleaningStore store;
    private final BookingService bookings;
    private final TravelAdvice travel;
    private final VisitChecklist checklist;

    record Change(String action, Integer version, String workerId, String start, String reason,
                  List<String> checkedItems, Long amountCent, String channel, String reference, String receiptId,
                  @JsonInclude(JsonInclude.Include.NON_NULL) List<String> checkedExtraIds,
                  @JsonInclude(JsonInclude.Include.NON_NULL) Integer etaMinutes) {
    }

    FulfillmentService(CleaningStore store, BookingService bookings, TravelAdvice travel, VisitChecklist checklist) {
        this.store = store;
        this.bookings = bookings;
        this.travel = travel;
        this.checklist=checklist;
    }

    /** 推荐名单仅供参考，派工提交时在事务内再次校验。 */
    @Transactional(readOnly = true)
    public List<Map<String, Object>> eligible(Identity.Actor actor, String id) {
        Rules.role(actor, "ADMIN", "DISPATCH");
        var order = bookings.scoped(actor, id);
        if (bookings.slotExpired(order) || !PRE_ARRIVAL.contains(str(order, "state"))) {
            return List.of();
        }
        return store.rows("SELECT a.id,a.display_name,CASE WHEN p.worker_id=a.id THEN 1 ELSE 0 END AS preferred "
                +"FROM cleaning_order o CROSS JOIN account a LEFT JOIN order_worker_preference p ON p.order_id=o.id "
                +"WHERE o.id=? AND "+MATCH+" ORDER BY preferred DESC,a.display_name,a.id", id);
    }

    /** 只向调度展示短转场。是否可派仍由原来的班次和占用规则决定。 */
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public List<Map<String,Object>> suggestedWorkers(Identity.Actor actor, String id) {
        var rows=eligible(actor,id);
        if (rows.isEmpty()) return rows;
        var order=bookings.scoped(actor,id);
        var hints=travel.evaluate(rows.stream().map(r->TravelAdvice.Stop.of(order,str(r,"id"),str(r,"id"))).toList());
        rows.forEach(r->{if (hints.containsKey(str(r,"id"))) r.put("travel_advice",hints.get(str(r,"id")));});
        return rows;
    }

    /** 同一人员逐次核对整段班次与占用；只读建议不会预留工时。 */
    Map<String,String> seriesCapacity(Map<String,Object> anchor, String workerId) {
        Rules.required(workerId,36,"保洁员");
        var matches = store.rows("SELECT o.id, CASE WHEN NOT ("+ServiceWorkerScope.FOR_ORDER+") THEN 'NOT_QUALIFIED' WHEN NOT (" + HAS_SHIFT + ") THEN 'NO_SHIFT' WHEN "
                + IS_FREE + " THEN 'READY' ELSE 'BUSY' END AS capacity FROM cleaning_order o JOIN account a"
                + " ON a.id=? AND a.role_code='WORKER' AND a.active=1 WHERE o.series_id=? AND o.customer_id=?",
                workerId,anchor.get("series_id"),anchor.get("customer_id"));
        Rules.conflict(!matches.isEmpty(),"保洁员不存在或已停用，请重新选择");
        var result = new java.util.HashMap<String,String>();
        matches.forEach(r -> result.put(str(r,"id"),str(r,"capacity")));
        return result;
    }

    /** 从订单与真实流转记录读取当前待派任务，不复制状态；交底备注不能覆盖退单来源。 */
    @Transactional(readOnly = true)
    public Map<String, Object> queue(Identity.Actor actor, int page, String cause, String window, String day) {
        Rules.role(actor, "ADMIN", "DISPATCH");
        Rules.require(page >= 1 && page <= 5000, "页码无效");
        Rules.require(cause.isEmpty() || QUEUE_CAUSES.contains(cause), "待派来源无效");
        Rules.require(Set.of("OPEN", "EXPIRED").contains(window), "预约时段筛选无效");
        boolean expired = "EXPIRED".equals(window);
        var sql = new StringBuilder(QUEUE_FROM).append(expired ? " AND o.end_at<=?" : " AND o.end_at>?");
        var args = new ArrayList<Object>();
        args.add(Instant.ofEpochMilli(store.now()).atZone(Rules.ZONE).format(Rules.SLOT));
        if (!cause.isEmpty()) {
            sql.append(" AND e.action_code=?");
            args.add(cause);
        }
        if (!day.isEmpty()) {
            var date = BookingService.date(day);
            sql.append(" AND o.start_at>=? AND o.start_at<?");
            args.add(date + "T00:00");
            args.add(date.plusDays(1) + "T00:00");
        }
        long total = store.count("SELECT COUNT(*)" + sql, args.toArray());
        args.add((page - 1) * 20);
        // 过期单已不能派工；正常单优先最近上门时段，过期单优先最近错过的时段。
        var rows = store.rows("SELECT o.id,o.order_no,o.service_id,o.service_title,svc.restricted_workers,o.start_at,o.end_at,o.area_id,ar.title AS area_title,"
                + "e.action_code AS cause,e.note,e.gmt_create AS queued_at,"
                + (expired ? "0" : "(SELECT COUNT(*) FROM account a WHERE " + MATCH + ")")
                + " AS matched_count" + sql + (expired ? " ORDER BY o.end_at DESC,o.id" : " ORDER BY o.start_at,o.id")
                + " LIMIT 20 OFFSET ?", args.toArray());
        return Map.of("total", total, "rows", rows);
    }

    /** 业务状态、版本和幂等键一起校验。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> change(Identity.Actor actor, String key, String id, Change input) {
        return store.once(actor, key, "CHANGE:" + id, input, () -> apply(actor, id, input));
    }

    // 调用方（单笔或周期批次）均须先通过 store.once 在事务内持有写锁。
    Map<String, Object> apply(Identity.Actor actor, String id, Change input) {
        var order = bookings.scoped(actor, id);
        int version = number(order, "version");
        Rules.conflict(input.version() != null && input.version() == version, "订单已更新，请刷新");
        String before = str(order, "state");
        String after = before;
        String action = Rules.required(input.action(), 24, "操作");
        String note = Rules.optional(input.reason(), 500, "办理说明");
        Object worker = order.get("worker_id");
        Object start = order.get("start_at");
        Object end = order.get("end_at");
        Object work = order.get("work_note");
        Object acceptedAt = order.get("accepted_at");
        Object finishedAt = order.get("finished_at");
        Object eta = order.get("arrival_eta");
        Object accessIssue = order.get("access_issue");
        long paid = amount(order, "paid_cent");
        switch (action) {
            case "REPORT_ACCESS" -> {
                Rules.role(actor,"WORKER");
                expect(before,"ARRIVED");
                Rules.conflict(accessIssue == null,"本次入户问题已登记，请等待调度处理");
                Rules.require(Set.of("未能联系到现场联系人","无法进入服务地址","现场尚未具备开工条件").contains(note),
                        "请选择入户受阻原因");
                accessIssue = note;
            }
            case "CLEAR_ACCESS" -> {
                Rules.role(actor,"ADMIN","DISPATCH");
                expect(before,"ARRIVED");
                Rules.conflict(accessIssue != null,"本单没有待处理的入户问题");
                requireOpenSlot(order);
                accessIssue = null;
                note = "已核实现场具备开工条件，等待保洁员实际开工";
            }
            case "ON_MY_WAY" -> {
                Rules.role(actor,"WORKER");
                expect(before,"ACCEPTED");
                var now = ArrivalEstimate.minute(store.now());
                Rules.require(input.etaMinutes()!=null && ArrivalEstimate.MINUTES.contains(input.etaMinutes()),"请选择有效的预计到达用时");
                Rules.conflict(ArrivalEstimate.options(order,now).contains(input.etaMinutes()),
                        "已登记出发或可选到达时间已变化，请刷新订单");
                eta = now.plusMinutes(input.etaMinutes()).format(Rules.SLOT);
                note = "保洁员已出发，预计到达时间：" + eta.toString().replace('T',' ');
            }
            case "REMIND_ACCEPT" -> {
                Rules.role(actor, "ADMIN", "DISPATCH");
                expect(before, "ASSIGNED");
                requireOpenSlot(order);
                Rules.conflict(store.one("SELECT " + DispatchFollowup.REMINDER_TIME
                        + " AS reminder_at FROM cleaning_order o WHERE o.id=?", id).get("reminder_at")==null,
                        "本次派工已经提醒，请刷新");
                note = "已向 " + workerName(worker) + " 的任务页发送接单提醒";
            }
            // 交接随单留痕，但不改变预约状态、工时或金额。
            case "VISIT_BRIEF" -> {
                Rules.role(actor, "ADMIN", "DISPATCH");
                expect(before, "PENDING", "ASSIGNED", "ACCEPTED", "ARRIVED", "WORKING");
                note = Rules.required(note, 500, "上门交底");
            }
            case "FIELD_UPDATE" -> {
                Rules.role(actor, "WORKER");
                expect(before, "ACCEPTED", "ARRIVED", "WORKING");
                note = Rules.required(note, 500, "现场反馈");
            }
            case "ASSIGN" -> {
                Rules.role(actor, "ADMIN", "DISPATCH");
                Rules.conflict(PRE_ARRIVAL.contains(before), "仅待上门订单可以派工或改派");
                requireOpenSlot(order);
                var selected = Rules.required(input.workerId(), 36, "保洁员");
                Rules.conflict(!selected.equals(worker), "该订单已派给此保洁员");
                Rules.conflict(eligible(actor, id).stream().anyMatch(entry -> selected.equals(entry.get("id"))),
                        "人员不在服务接单范围、未排班、区域不符、已停派或预约冲突");
                note = worker == null ? "派发给 " + workerName(selected)
                        : "由 " + workerName(worker) + " 改派给 " + workerName(selected)
                        + "；" + Rules.required(note, 500, "改派原因");
                worker = selected;
                after = "ASSIGNED";
                acceptedAt = null;
            }
            case "UNASSIGN" -> {
                Rules.role(actor, "ADMIN", "DISPATCH");
                expect(before, "ASSIGNED", "ACCEPTED");
                note = "撤回 " + workerName(worker) + " 的任务；" + Rules.required(note, 500, "撤回原因");
                worker = null;
                acceptedAt = null;
                after = "PENDING";
            }
            case "RESCHEDULE", "REWORK" -> {
                if (action.equals("REWORK")) {
                    Rules.role(actor, "ADMIN", "DISPATCH", "CUSTOMER");
                    expect(before, "REVIEW");
                } else {
                    Rules.role(actor, "ADMIN", "DISPATCH", "CUSTOMER");
                    requireUnstarted(actor, before);
                    checkOnsiteRequest(before,id);
                }
                var time = Rules.slot(input.start());
                String nextStart = time.format(Rules.SLOT);
                Rules.conflict(!nextStart.equals(start), "请选择不同的预约时段");
                String nextEnd = bookings.end(time, number(order, "duration_min"));
                bookings.checkCustomerSlot(order.get("customer_id"), order.get("address_text"), order.get("area_id"),
                        nextStart, nextEnd, id);
                note = start + " → " + nextStart + "；" + Rules.required(note, 500, "原因");
                start = nextStart;
                end = nextEnd;
                worker = null;
                acceptedAt = null;
                finishedAt = null;
                work = null;
                after = "PENDING";
            }
            case "CANCEL" -> {
                Rules.role(actor, "ADMIN", "DISPATCH", "CUSTOMER");
                requireUnstarted(actor, before);
                checkOnsiteRequest(before,id);
                note = Rules.required(note, 500, "取消原因");
                worker = null;
                acceptedAt = null;
                after = "CANCELLED";
            }
            case "ACCEPT", "DECLINE" -> {
                Rules.role(actor, "WORKER");
                expect(before, "ASSIGNED");
                if (action.equals("ACCEPT")) {
                    requireOpenSlot(order);
                    acceptedAt = store.now();
                    after = "ACCEPTED";
                } else {
                    note = Rules.required(note, 500, "退单原因");
                    worker = null;
                    after = "PENDING";
                }
            }
            case "ARRIVE" -> {
                Rules.role(actor, "WORKER");
                expect(before, "ACCEPTED");
                requireOpenSlot(order);
                Rules.conflict(bookings.fieldWindow(order).canArrive(), "尚不在本单到场登记时段，请核对预约时间");
                after = "ARRIVED";
            }
            case "START" -> {
                Rules.role(actor, "WORKER");
                expect(before, "ARRIVED");
                checkOnsiteRequest(before,id);
                requireOpenSlot(order);
                Rules.conflict(bookings.fieldWindow(order).canStart(), "尚不在本单开工时段，请核对预约时间");
                Rules.conflict(accessIssue == null,"入户问题尚未解除，请先联系调度");
                Rules.conflict(store.count("""
                        SELECT COUNT(*) FROM cleaning_order WHERE worker_id=? AND id<>? AND state='WORKING'
                        """, worker, id) == 0, "已有服务正在进行，请先提交上一单");
                after = "WORKING";
            }
            case "SAVE_CHECKS","COMPLETE" -> {
                Rules.role(actor, "WORKER");
                expect(before, "WORKING");
                boolean complete="COMPLETE".equals(action);
                String progress=checklist.save(actor,order,bookings.extraLineIds(id),input.checkedItems(),input.checkedExtraIds(),complete);
                if (complete) {
                    work = Rules.required(note, 500, "履约说明");
                    note = progress+"；"+work;
                    finishedAt = store.now();
                    after = "REVIEW";
                } else {
                    note=progress;
                }
            }
            case "REMIND_REVIEW" -> {
                Rules.role(actor,"ADMIN","DISPATCH");
                expect(before,"REVIEW");
                Rules.conflict(ReviewReminder.due(order,ReviewReminder.last(store,id),store.now()),
                        "提交验收或上次提醒尚未满24小时，请稍后再试");
                note="调度已在客户预约中提醒核对本轮服务并验收";
            }
            case "CONFIRM" -> {
                Rules.role(actor, "ADMIN", "DISPATCH", "CUSTOMER");
                expect(before, "REVIEW");
                if (!actor.role().equals("CUSTOMER")) {
                    note = "代验收：" + Rules.required(note, 500, "代验收依据");
                }
                after = "DONE";
            }
            case "RECEIPT" -> {
                Rules.role(actor, "ADMIN", "FINANCE");
                expect(before, "DONE");
                long remaining = amount(order, "amount_cent") - paid;
                Rules.require(input.amountCent() != null && input.amountCent() > 0 && input.amountCent() <= remaining,
                        "实收金额须大于0且不得超过待收余额");
                Rules.require(input.channel() != null && CHANNELS.contains(input.channel()), "收款方式无效");
                String reference = Rules.required(input.reference(), 80, "线下凭证号");
                Rules.conflict(store.count("SELECT COUNT(*) FROM receipt WHERE channel=? AND current_reference_no=?",
                        input.channel(), reference) == 0, "该收款凭证已登记");
                store.update("""
                        INSERT INTO receipt(id,order_id,amount_cent,channel,reference_no,current_reference_no,actor_id,gmt_create)
                        VALUES (?,?,?,?,?,?,?,?)
                        """, Rules.id(), id, input.amountCent(), input.channel(), reference, reference, actor.id(), store.now());
                paid += input.amountCent();
                note = input.amountCent() + "分；" + input.channel() + "；" + reference;
            }
            case "VOID_RECEIPT" -> {
                Rules.role(actor, "ADMIN", "FINANCE");
                expect(before, "DONE");
                var receipt = store.one("SELECT * FROM receipt WHERE id=? AND order_id=?", input.receiptId(), id);
                long amount = amount(receipt, "amount_cent");
                Rules.conflict(receipt.get("voided_at") == null && paid >= amount, "收款已作废或余额异常");
                String reason = Rules.required(note, 500, "作废原因");
                store.update("UPDATE receipt SET voided_at=?,voided_by=?,void_reason=?,current_reference_no=NULL WHERE id=?",
                        store.now(), actor.id(), reason, input.receiptId());
                paid -= amount;
                note = "作废登记 " + receipt.get("reference_no") + "（" + amount + "分）；" + reason;
            }
            default -> Rules.require(false, "不支持的业务操作");
        }
        int changed = store.update("""
                UPDATE cleaning_order SET state=?,worker_id=?,start_at=?,end_at=?,work_note=?,accepted_at=?,
                finished_at=?,paid_cent=?,arrival_eta=?,access_issue=?,version=version+1,gmt_modified=? WHERE id=? AND version=?
                """, after, worker, start, end, work, acceptedAt, finishedAt, paid, "ACCEPTED".equals(after)?eta:null,
                "ARRIVED".equals(after)?accessIssue:null, store.now(), id, version);
        Rules.conflict(changed == 1, "订单已更新，请刷新");
        bookings.event(actor, id, action, before, after, note);
        WorkerNotices.dispatch(store,order,action,worker,version+1);
        CustomerNotices.publish(store,actor,order,action,version+1,start,end,null,null);
        return Map.of("id", id, "state", after, "version", version + 1);
    }

    private String workerName(Object id) {
        return str(store.one("SELECT display_name FROM account WHERE id=?", id), "display_name");
    }

    private void checkOnsiteRequest(String state,String id) {
        if ("ARRIVED".equals(state)) Rules.conflict(!OnsiteChange.pending(store,id),"客户现场变更申请待处理，请先核实或撤回申请");
    }

    private void requireOpenSlot(Map<String, Object> order) {
        Rules.conflict(!bookings.slotExpired(order), "预约时段已结束，请先改约");
    }

    /** 到场但未开工的异常只由调度处理；开工后必须走提交及返工。 */
    private static void requireUnstarted(Identity.Actor actor, String before) {
        if ("ARRIVED".equals(before)) {
            Rules.role(actor, "ADMIN", "DISPATCH");
        } else {
            Rules.conflict(PRE_ARRIVAL.contains(before), "此订单已开工或结束，不能直接改约或取消");
        }
    }

    private static void expect(String current, String... states) {
        Rules.conflict(List.of(states).contains(current), "当前状态不支持该操作");
    }
}
