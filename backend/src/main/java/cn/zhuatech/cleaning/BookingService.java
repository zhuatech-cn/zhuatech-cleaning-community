package cn.zhuatech.cleaning;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static cn.zhuatech.cleaning.CleaningStore.str;

/**
 * 创建、读取和追溯预约；周期预约每次生成独立订单，可分别派工结算。
 *
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 * @since 2026-11-29
 */
@Service
class BookingService {
    private static final int PAGE_SIZE = 20;
    private final CleaningStore store;
    private final Clock clock;
    private final QuoteService pricing;
    private final TravelAdvice travel;
    private final VisitChecklist visitChecklist;
    private final FieldVisitWindow visitWindow;

    record Create(String customerId, String addressId, String serviceId, List<QuoteService.Selection> extras,
                  String quoteFingerprint, String start, int visits, int intervalDays, String note,
                  @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String repeatSourceId,
                  @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Integer addressVersion,
                  @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) Boolean preferPreviousWorker,
                  @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) List<String> firstOnlyExtraIds,
                  @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String seriesFingerprint) {
    }

    record SlotQuery(String customerId, String addressId, String serviceId, List<QuoteService.Selection> extras,
                     String day) { }
    record SeriesCheck(String customerId,String addressId,String serviceId,List<QuoteService.Selection> extras,
                       String start,int visits,int intervalDays,List<String> firstOnlyExtraIds) { }

    /** 此查询不预占资源；只公布候选开始时间，不泄露人员、其他客户及其订单。 */
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String,Object> slots(Identity.Actor actor, SlotQuery input) {
        Rules.role(actor,"ADMIN","DISPATCH","CUSTOMER");
        String customer = actor.role().equals("CUSTOMER") ? actor.id() : input.customerId();
        var address = bookingAddress(input.addressId(),customer);
        int duration = pricing.quote(new QuoteService.Input(input.serviceId(),input.extras())).durationMin();
        return Map.of("durationMin",duration,"starts",openingTimes(address,customer,input.serviceId(),duration,date(input.day()),"",null));
    }

    /** 改约和返工使用原单快照；权限、客户和服务区域从订单读取，不信任客户端传入。 */
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String,Object> orderSlots(Identity.Actor actor,String id,String day) {
        Rules.role(actor,"ADMIN","DISPATCH","CUSTOMER");
        var order = scoped(actor,id);
        String state = str(order,"state");
        Rules.conflict(List.of("PENDING","ASSIGNED","ACCEPTED","REVIEW").contains(state)
                || "ARRIVED".equals(state), "当前状态不支持改约或返工");
        int duration = CleaningStore.number(order,"duration_min");
        var times = openingTimes(order,str(order,"customer_id"),str(order,"service_id"),duration,date(day),id,null);
        times.remove(str(order,"start_at"));
        return Map.of("durationMin",duration,"starts",times);
    }

    /** 逐次检查客户所选的精确分钟；无人员不等于已有预约，可人工建待派申请。 */
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String,Object> seriesCheck(Identity.Actor actor,SeriesCheck input) {
        Rules.role(actor,"ADMIN","DISPATCH","CUSTOMER");
        Rules.require(input.visits()>=2 && input.visits()<=12 && List.of(7,14,28).contains(input.intervalDays()),
                "周期须为2至12次，间隔7、14或28天");
        String customer = actor.role().equals("CUSTOMER") ? actor.id() : input.customerId();
        var address = bookingAddress(input.addressId(),customer);
        var plan=pricing.series(new QuoteService.SeriesInput(input.serviceId(),input.extras(),input.visits(),input.firstOnlyExtraIds()));
        var start = Rules.slot(input.start());
        var now = LocalDateTime.now(clock.withZone(Rules.ZONE));
        var rows = new ArrayList<Map<String,Object>>();
        for (int i=0;i<input.visits();i++) {
            int duration=plan.visit(i).durationMin();
            var when = start.plusDays((long)i*input.intervalDays());
            String slot = when.format(Rules.SLOT), end = when.plusMinutes(duration).format(Rules.SLOT);
            String state;
            if (!when.isAfter(now) || when.isAfter(now.plusDays(370))) state="OUT_OF_RANGE";
            else if (addressBusy(customer,address.get("address_text"),address.get("area_id"),slot,end,"")) state="ADDRESS_BUSY";
            else state=openingTimes(address,customer,input.serviceId(),duration,when.toLocalDate(),"",when).contains(slot)
                        ? "AVAILABLE" : "NO_CAPACITY";
            rows.add(Map.of("start",slot,"end",end,"status",state,"durationMin",duration));
        }
        return Map.of("durationMin",plan.first().durationMin(),"followingDurationMin",plan.following().durationMin(),"visits",rows);
    }

    private java.util.Set<String> openingTimes(Map<String,Object> address,String customer,String serviceId,int duration,
                                               LocalDate date,String exclude,LocalDateTime exact) {
        var now = LocalDateTime.now(clock.withZone(Rules.ZONE));
        Rules.require(!date.isBefore(now.toLocalDate()) && !date.isAfter(now.toLocalDate().plusDays(370)),
                "预约须在未来370天内");
        var lower = exact == null ? date.atStartOfDay() : exact;
        var tomorrow = exact == null ? lower.plusDays(1) : lower.plusMinutes(1);
        String from = lower.format(Rules.SLOT), until = tomorrow.plusMinutes(duration).format(Rules.SLOT);
        Object area = address.get("area_id");
        var shifts = store.rows("""
                SELECT s.worker_id,s.start_at,s.end_at FROM worker_shift s JOIN account a ON a.id=s.worker_id
                WHERE s.active=1 AND a.active=1 AND s.area_id=? AND s.start_at<? AND s.end_at>?
                """+" AND "+ServiceWorkerScope.FOR_SERVICE,area,tomorrow.format(Rules.SLOT),from,serviceId);
        var busy = store.rows("""
                SELECT b.worker_id,b.start_at,b.end_at FROM worker_busy_slot b
                WHERE b.start_at<? AND b.end_at>? AND (b.order_id IS NULL OR b.order_id<>?) AND EXISTS
                (SELECT 1 FROM worker_shift s WHERE s.worker_id=b.worker_id AND s.active=1 AND s.area_id=?
                 AND s.start_at<? AND s.end_at>?)
                """,until,from,exclude,area,tomorrow.format(Rules.SLOT),from).stream()
                .collect(java.util.stream.Collectors.groupingBy(r -> str(r,"worker_id")));
        var addressBusy = store.rows("""
                SELECT start_at,end_at FROM cleaning_order WHERE customer_id=? AND address_text=? AND area_id=?
                AND state<>'CANCELLED' AND start_at<? AND end_at>? AND id<>?
                """,customer,address.get("address_text"),area,until,from,exclude);
        var times = new java.util.TreeSet<String>();
        for (var shift : shifts) {
            var obstacles = new ArrayList<>(busy.getOrDefault(str(shift,"worker_id"),List.of()));
            obstacles.addAll(addressBusy);
            obstacles.sort(java.util.Comparator.comparing(r -> str(r,"start_at")));
            var cursor = Rules.slot(str(shift,"start_at"));
            if (cursor.isBefore(lower)) cursor = lower;
            if (!cursor.isAfter(now)) cursor = now.withSecond(0).withNano(0).plusMinutes(1);
            var end = Rules.slot(str(shift,"end_at"));
            for (var block : obstacles) {
                var a = Rules.slot(str(block,"start_at"));
                var b = Rules.slot(str(block,"end_at"));
                if (!a.isBefore(end)) break;
                if (!b.isAfter(cursor)) continue;
                collectStarts(times,cursor,a,duration,tomorrow,now.plusDays(370));
                cursor = b;
            }
            collectStarts(times,cursor,end,duration,tomorrow,now.plusDays(370));
        }
        return times;
    }

    /** 每个连续空档提供最早可用分钟及之后的整点、半点；跨日服务须由同一班次完整覆盖。 */
    private static void collectStarts(java.util.Set<String> out, LocalDateTime cursor, LocalDateTime end,
                                      int duration, LocalDateTime tomorrow, LocalDateTime latest) {
        while (cursor.isBefore(tomorrow) && !cursor.isAfter(latest) && !cursor.plusMinutes(duration).isAfter(end)) {
            out.add(cursor.format(Rules.SLOT));
            cursor = cursor.plusMinutes(30 - cursor.getMinute()%30);
        }
    }

    private Map<String,Object> bookingAddress(String addressId,String customer) {
        return store.one("""
                SELECT a.* FROM customer_address a JOIN service_area b ON a.area_id=b.id
                JOIN account c ON a.customer_id=c.id
                WHERE a.id=? AND a.customer_id=? AND a.active=1 AND b.active=1 AND c.active=1
                AND c.role_code='CUSTOMER'
                """,addressId,customer);
    }

    /** 统计区间按预约开始日归属，与派工按时段交集查询不同。 */
    record ReportPeriod(String start, String endExclusive) {
        static ReportPeriod of(String from, String to) {
            var start = date(from);
            var end = date(to);
            Rules.require(!end.isBefore(start), "截止日期不能早于起始日期");
            Rules.require(!end.isAfter(start.plusDays(366)), "查询区间不能超过367天");
            return new ReportPeriod(start + "T00:00", end.plusDays(1) + "T00:00");
        }
    }

    BookingService(CleaningStore store, Clock clock, QuoteService pricing, TravelAdvice travel, VisitChecklist visitChecklist, FieldVisitWindow visitWindow) {
        this.store = store;
        this.clock = clock;
        this.pricing = pricing;
        this.travel = travel;
        this.visitChecklist = visitChecklist;
        this.visitWindow = visitWindow;
    }

    FieldVisitWindow.Status fieldWindow(Map<String,Object> order) {
        return visitWindow.evaluate(order);
    }

    /** 同一批预约一次提交、全部成功或全部回滚。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> create(Identity.Actor actor, String key, Create input) {
        Rules.role(actor, "ADMIN", "DISPATCH", "CUSTOMER");
        return store.once(actor, key, "BOOK", input, () -> {
            String customer = actor.role().equals("CUSTOMER") ? actor.id() : input.customerId();
            boolean requestPrevious=Boolean.TRUE.equals(input.preferPreviousWorker());
            Rules.require(!requestPrevious || input.repeatSourceId()!=null,"仅再次预约可优先安排上次保洁员");
            Map<String,Object> preferred=Map.of();
            if(input.repeatSourceId()!=null) {
                var source=repeatSource(actor,input.repeatSourceId());
                Rules.require(source.get("customer_id").equals(customer),"再次预约不能更换原客户");
                if (requestPrevious) {
                    preferred=availablePreviousWorker(source);
                    Rules.conflict(!preferred.isEmpty(),"上次保洁员已不可用，请取消人员偏好后重新提交");
                }
            }
            var address = bookingAddress(input.addressId(),customer);
            if (input.addressVersion()!=null) {
                Rules.conflict(CleaningStore.number(address,"version")==input.addressVersion(),"服务地址已变化，请重新选择");
            }
            var plan=pricing.series(new QuoteService.SeriesInput(input.serviceId(),input.extras(),input.visits(),input.firstOnlyExtraIds()));
            Rules.conflict(plan.first().fingerprint().equals(input.quoteFingerprint()), "服务或加购已变更，请重新试算");
            if (input.seriesFingerprint()!=null || (input.firstOnlyExtraIds()!=null && !input.firstOnlyExtraIds().isEmpty())) {
                Rules.conflict(plan.fingerprint().equals(input.seriesFingerprint()),"周期次数或加购适用范围已变化，请重新试算");
            }
            Rules.require(input.visits() >= 1 && input.visits() <= 12, "预约次数须为1至12");
            Rules.require(input.visits() == 1 || input.intervalDays() == 7 || input.intervalDays() == 14
                    || input.intervalDays() == 28, "周期只支持每周、每两周或每四周");
            var start = Rules.slot(input.start());
            String note = Rules.optional(input.note(), 500, "预约备注");
            String series = Rules.id();
            var ids = new ArrayList<String>();
            for (int i = 0; i < input.visits(); i++) {
                var quote=plan.visit(i);
                var date = start.plusDays(i * (long) input.intervalDays());
                String slot = date.format(Rules.SLOT);
                String end = end(date, quote.durationMin());
                checkCustomerSlot(customer, str(address, "address_text"), str(address, "area_id"), slot, end, "");
                String id = Rules.id();
                String orderNo = "BJ" + UUID.randomUUID().toString().replace("-", "").substring(0, 24);
                store.update("""
                        INSERT INTO cleaning_order(id,order_no,series_id,customer_id,service_id,service_title,
                        area_id,address_text,contact_name,phone,start_at,end_at,duration_min,amount_cent,
                        state,customer_note,checklist,gmt_create,gmt_modified,booking_address_id,repeat_source_id,entry_mode,pet_notice)
                        VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,'PENDING',?,?,?,?,?,?,?,?)
                        """, id, orderNo, series, customer, input.serviceId(), quote.lines().getFirst().title(),
                        address.get("area_id"), address.get("address_text"), address.get("contact_name"),
                        address.get("phone"), slot, end, quote.durationMin(), quote.amountCent(),
                        note, quote.checklist(), store.now(), store.now(),input.addressId(),input.repeatSourceId(),
                        address.get("entry_mode"),address.get("pet_notice"));
                if (requestPrevious) {
                    store.update("INSERT INTO order_worker_preference(order_id,worker_id,worker_name) VALUES (?,?,?)",
                            id,preferred.get("id"),preferred.get("display_name"));
                }
                for (QuoteService.Line line : quote.lines()) {
                    store.update("""
                            INSERT INTO order_line(id,order_id,item_type,item_id,title,quantity,unit_cent,unit_min)
                            VALUES (?,?,?,?,?,?,?,?)
                            """, Rules.id(), id, line.type(), line.id(), line.title(),
                            line.quantity(), line.unitCent(), line.unitMin());
                }
                event(actor, id, "BOOK", null, "PENDING", slot + " · " + quote.amountCent() + "分");
                ids.add(id);
            }
            return Map.of("ids", ids, "seriesId", series);
        });
    }

    /** 分页、状态、查询和日期筛选都在授权范围内执行。 */
    @Transactional(readOnly = true)
    public Map<String, Object> list(Identity.Actor actor, int page, String state, String day, String query,
                                    String payment, String workerId, boolean itinerary, ReportPeriod period) {
        Rules.require(page >= 1 && page <= 5000, "页码超出范围");
        var args = new ArrayList<Object>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        scope(actor, where, args);
        if (period != null) {
            Rules.role(actor, "ADMIN", "DISPATCH", "FINANCE");
            Rules.require(day == null || day.isBlank(), "统计区间与派工日期不能同时使用");
            where.append(" AND o.start_at>=? AND o.start_at<?");
            args.add(period.start());
            args.add(period.endExclusive());
        }
        if (workerId != null && !workerId.isBlank()) {
            Rules.role(actor, "ADMIN", "DISPATCH");
            where.append(" AND o.worker_id=?");
            args.add(Rules.required(workerId, 36, "保洁员"));
        }
        if (itinerary) {
            Rules.role(actor, "ADMIN", "DISPATCH", "WORKER");
        }
        // 收款进度按有效实收与订单金额实时计算，作废凭证不产生第二套状态。
        if (payment != null && !payment.isBlank()) {
            Rules.role(actor, "FINANCE", "ADMIN");
            where.append(" AND o.state='DONE'");
            switch (payment) {
                case "UNPAID" -> where.append(" AND o.paid_cent=0");
                case "PARTIAL" -> where.append(" AND o.paid_cent>0 AND o.paid_cent<o.amount_cent");
                case "PAID" -> where.append(" AND o.paid_cent=o.amount_cent");
                default -> Rules.require(false, "不支持的收款进度");
            }
        }
        if ("ONSITE_PENDING".equals(state)) {
            Rules.role(actor,"ADMIN","DISPATCH");
            where.append(" AND o.state='ARRIVED' AND ").append(OnsiteChange.PENDING);
        } else if ("REVIEW_DUE".equals(state)) {
            Rules.role(actor,"ADMIN","DISPATCH");
            long cutoff=store.now()-ReviewReminder.INTERVAL;
            where.append(" AND ").append(ReviewReminder.DUE);
            args.add(cutoff);
            args.add(cutoff);
        } else if (state != null && !state.isBlank()) {
            where.append(" AND o.state=?");
            args.add(state);
        }
        if (day != null && !day.isBlank()) {
            LocalDate date = date(day);
            where.append(" AND o.start_at<? AND o.end_at>?");
            args.add(date.plusDays(1) + "T00:00");
            args.add(date + "T00:00");
        }
        String q = Rules.optional(query, 80, "搜索词").toLowerCase(java.util.Locale.ROOT);
        if (!q.isEmpty()) {
            where.append(" AND (LOWER(o.order_no) LIKE ? ESCAPE '!' OR LOWER(o.service_title) LIKE ? ESCAPE '!')");
            String like = "%" + q.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            args.add(like);
            args.add(like);
        }
        long total = store.count("SELECT COUNT(*) FROM cleaning_order o" + where, args.toArray());
        args.add(PAGE_SIZE);
        args.add((page - 1) * PAGE_SIZE);
        // 日程按上门顺序分页；普通订单列表保留原有倒序。
        String ordering = itinerary ? " ORDER BY o.start_at,o.id" : " ORDER BY o.start_at DESC,o.id DESC";
        String workerReminder = actor.role().equals("WORKER") ? "CASE WHEN o.state='ASSIGNED' THEN "
                + DispatchFollowup.REMINDER_TIME + " END AS reminder_at," : "";
        String reviewTime=canReadSeries(actor) ? "CASE WHEN o.state='REVIEW' THEN "+ReviewReminder.LAST+" END AS review_reminded_at," : "";
        if ("REVIEW_DUE".equals(state)) ordering=" ORDER BY o.finished_at,o.id";
        var rows = store.rows("SELECT " + (itinerary?"o.area_id,o.address_text,":"") + workerReminder + reviewTime + """
                o.id,o.order_no,o.service_title,o.start_at,o.end_at,o.state,o.amount_cent,o.paid_cent,
                o.worker_id,o.arrival_eta,o.access_issue,a.display_name AS worker_name,b.title AS area_title
                FROM cleaning_order o LEFT JOIN account a ON a.id=o.worker_id JOIN service_area b ON b.id=o.area_id
                """ + where + ordering + " LIMIT ? OFFSET ?", args.toArray());
        if (itinerary) {
            var hints=travel.evaluate(rows.stream().filter(r->TravelAdvice.ACTIVE.contains(str(r,"state")) && r.get("worker_id")!=null)
                    .map(r->TravelAdvice.Stop.of(r,str(r,"id"),str(r,"worker_id"))).toList());
            for (var row : rows) {
                row.remove("area_id");
                row.remove("address_text");
                if (hints.containsKey(str(row,"id"))) row.put("travel_advice",hints.get(str(row,"id")));
            }
        }
        String minuteNow = ArrivalEstimate.minute(store.now()).format(Rules.SLOT);
        rows.forEach(row -> {
            row.put("slot_expired", slotExpired(row));
            row.put("arrival_eta_passed",ArrivalEstimate.passed(row,minuteNow));
            if (actor.role().equals("WORKER")) {
                row.remove("amount_cent");
                row.remove("paid_cent");
            }
        });
        return Map.of("rows", rows, "total", total, "pageSize", PAGE_SIZE);
    }

    /** 客户首页只统计本人当前待验收订单，不允许代传 customerId。 */
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String,Object> reviewInbox(Identity.Actor actor) {
        Rules.role(actor,"CUSTOMER");
        String source=" FROM cleaning_order o WHERE o.state='REVIEW' AND o.customer_id=?";
        return Map.of("waiting",store.count("SELECT COUNT(*)"+source,actor.id()),
                "reminded",store.count("SELECT COUNT(*)"+source+" AND "+ReviewReminder.LAST+" IS NOT NULL",actor.id()));
    }

    /** 明细、报价快照、收款和操作记录使用同一个访问边界。 */
    @Transactional(readOnly = true)
    public Map<String, Object> detail(Identity.Actor actor, String id, boolean includeRecords) {
        var order = scoped(actor, id);
        boolean worker = actor.role().equals("WORKER");
        var publicOrder = new java.util.LinkedHashMap<>(order);
        publicOrder.remove("booking_address_id");
        if("FINANCE".equals(actor.role())) {
            publicOrder.remove("entry_mode");
            publicOrder.remove("pet_notice");
        }
        if (worker && "ARRIVED".equals(order.get("state"))) publicOrder.put("onsite_pending",OnsiteChange.pending(store,id));
        if (canReadSeries(actor)) {
            var latest=store.rows("SELECT "+OnsiteChange.DISPLAY+" FROM onsite_change WHERE order_id=? ORDER BY order_version DESC LIMIT 1",id);
            if(!latest.isEmpty()) {
                publicOrder.put("onsite_change",latest.getFirst());
                publicOrder.put("onsite_pending","OPEN".equals(latest.getFirst().get("state")));
            }
        }
        if ("REVIEW".equals(order.get("state")) && canReadSeries(actor)) {
            Long last=ReviewReminder.last(store,id);
            publicOrder.put("review_reminded_at",last);
            if(!"CUSTOMER".equals(actor.role())) publicOrder.put("can_remind_review",ReviewReminder.due(order,last,store.now()));
        }
        if (canReadSeries(actor)) {
            if(order.get("repeat_source_id")!=null) {
                var preference=store.rows("SELECT worker_name FROM order_worker_preference WHERE order_id=?",id);
                if(!preference.isEmpty()) publicOrder.put("preferred_worker_name",preference.getFirst().get("worker_name"));
            }
            publicOrder.put("can_amend_extras",ExtraAmendment.beforeVisit(order,ArrivalEstimate.minute(store.now()).format(Rules.SLOT))
                    && store.count("SELECT COUNT(*) FROM order_event WHERE order_id=? AND action_code='START'",id)==0);
        }
        if(!worker) publicOrder.put("extra_change_count",store.count("SELECT COUNT(*) FROM order_extra_change WHERE order_id=?",id));
        if(canReadSeries(actor) && "DONE".equals(order.get("state"))) {
            var feedback=store.rows("SELECT score,comment_text,follow_state,next_contact,public_reply,version,created_at,updated_at FROM visit_feedback WHERE order_id=?",id);
            if(!feedback.isEmpty()) publicOrder.put("feedback",feedback.getFirst());
        }
        if(!canReadSeries(actor)) publicOrder.remove("repeat_source_id");
        if (List.of("REVIEW","DONE").contains(str(order,"state")) ||
                ("WORKING".equals(str(order,"state")) && canReadHandover(actor))) {
            var checkpoint=visitChecklist.latest(id);
            if(!checkpoint.isEmpty()) publicOrder.put("checkpoint",checkpoint);
        }
        publicOrder.put("slot_expired", slotExpired(order));
        publicOrder.put("arrival_eta_passed",ArrivalEstimate.passed(order,ArrivalEstimate.minute(store.now()).format(Rules.SLOT)));
        if (worker) {
            if (List.of("ACCEPTED","ARRIVED").contains(str(order,"state"))) {
                publicOrder.put("field_window",fieldWindow(order));
            }
            publicOrder.put("eta_options",ArrivalEstimate.options(order,ArrivalEstimate.minute(store.now())));
        }
        if (canReadHandover(actor) && TravelAdvice.ACTIVE.contains(str(order,"state")) && order.get("worker_id")!=null) {
            var hint = travel.evaluate(List.of(TravelAdvice.Stop.of(order,id,str(order,"worker_id")))).get(id);
            if (hint!=null) publicOrder.put("travel_advice",hint);
        }
        if (canReadHandover(actor) && "ASSIGNED".equals(order.get("state"))) {
            publicOrder.putAll(store.one("SELECT " + DispatchFollowup.REMINDER_TIME
                    + " AS reminder_at FROM cleaning_order o WHERE o.id=?",id));
        }
        if (canReadHandover(actor)) {
            var recent = store.rows("SELECT note FROM order_event WHERE order_id=? AND action_code='VISIT_BRIEF' ORDER BY id DESC LIMIT 1", id);
            if (!recent.isEmpty()) {
                publicOrder.put("visit_brief", recent.getFirst().get("note"));
            }
        }
        if (canReadSeries(actor)) {
            publicOrder.put("series_size", store.count(
                    "SELECT COUNT(*) FROM cleaning_order WHERE series_id=? AND customer_id=?",
                    order.get("series_id"), order.get("customer_id")));
        }
        var lines = worker
                ? store.rows("SELECT id,item_type,title,quantity,unit_min FROM order_line WHERE order_id=? ORDER BY item_type DESC,id", id)
                : store.rows("SELECT * FROM order_line WHERE order_id=? ORDER BY item_type DESC,id", id);
        if (worker) {
            publicOrder.remove("amount_cent");
            publicOrder.remove("paid_cent");
        }
        var events = includeRecords ? queryRecords(actor, id, "events", 100, 0) : List.of();
        return Map.of("order", publicOrder, "lines", lines,
                "events", events,
                "receipts", includeRecords && !worker ? queryRecords(actor, id, "receipts", 100, 0) : List.of());
    }

    /** 明细记录在相同的订单权限范围内分页，不静默丢弃旧记录。 */
    @Transactional(readOnly = true)
    public Map<String, Object> records(Identity.Actor actor, String id, String stream, int page) {
        scoped(actor, id);
        Rules.require(page >= 1 && page <= 5000, "页码超出范围");
        String source = recordSource(actor, stream);
        long total = store.count("SELECT COUNT(*) " + source, id);
        return Map.of("total", total, "pageSize", PAGE_SIZE,
                "rows", queryRecords(actor, id, stream, PAGE_SIZE, (page - 1) * PAGE_SIZE));
    }

    /** 通过已获授权的订单定位同组预约；每次仍是独立工单。 */
    @Transactional(readOnly = true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public List<Map<String, Object>> series(Identity.Actor actor, String id) {
        Rules.permitted(canReadSeries(actor));
        var order = scoped(actor, id);
        var rows=store.rows("""
                SELECT o.id,o.order_no,o.start_at,o.end_at,o.state,o.amount_cent,o.duration_min,w.display_name AS worker_name FROM cleaning_order o
                LEFT JOIN account w ON w.id=o.worker_id WHERE o.series_id=? AND o.customer_id=? ORDER BY o.start_at,o.id
                """, order.get("series_id"), order.get("customer_id"));
        // 至多12次，一次关联取出原单冻结的加购，避免逐单查目录或把停用项目错误隐藏。
        var byOrder=new java.util.HashMap<String,List<Map<String,Object>>>();
        var lines=store.rows("""
                SELECT l.order_id,l.title,l.quantity FROM order_line l JOIN cleaning_order o ON o.id=l.order_id
                WHERE o.series_id=? AND o.customer_id=? AND l.item_type='EXTRA' ORDER BY l.order_id,l.title,l.id
                """,order.get("series_id"),order.get("customer_id"));
        for(var line:lines) byOrder.computeIfAbsent(str(line,"order_id"),unused->new ArrayList<>())
                .add(Map.of("title",line.get("title"),"quantity",line.get("quantity")));
        for(var row:rows) row.put("extras",byOrder.getOrDefault(str(row,"id"),List.of()));
        return rows;
    }

    private static boolean canReadSeries(Identity.Actor actor) {
        return List.of("ADMIN", "DISPATCH", "CUSTOMER").contains(actor.role());
    }

    Map<String,Object> repeatSource(Identity.Actor actor,String id) {
        Rules.role(actor,"CUSTOMER","ADMIN","DISPATCH");
        var order=scoped(actor,Rules.required(id,36,"来源预约"));
        Rules.conflict("DONE".equals(order.get("state")),"仅已验收预约可再次预约");
        Rules.conflict(store.count("SELECT COUNT(*) FROM account WHERE id=? AND active=1",order.get("customer_id"))==1,
                "原客户已停用，不能再次预约");
        return order;
    }

    /** 来自已授权的完工原单，不接受客户端指定人员标识。 */
    Map<String,Object> availablePreviousWorker(Map<String,Object> source) {
        if(source.get("worker_id")==null) return Map.of();
        var matches=store.rows("SELECT id,display_name FROM account WHERE id=? AND role_code='WORKER' AND active=1",
                source.get("worker_id"));
        return matches.isEmpty()?Map.of():matches.getFirst();
    }

    private List<Map<String, Object>> queryRecords(Identity.Actor actor, String id, String stream, int limit,
                                                   int offset) {
        String source = recordSource(actor, stream);
        if ("events".equals(stream) || "handover".equals(stream)) {
            return store.rows("SELECT id,actor_name,action_code,before_state,after_state,note,gmt_create "
                    + source + " ORDER BY id DESC LIMIT ? OFFSET ?", id, limit, offset);
        }
        String occupancy = List.of("ADMIN", "FINANCE").contains(actor.role()) ? """
                , CASE WHEN r.voided_at IS NOT NULL AND EXISTS (
                    SELECT 1 FROM receipt live WHERE live.channel=r.channel
                    AND live.current_reference_no=r.reference_no
                  ) THEN 1 ELSE 0 END AS reference_in_use
                """ : "";
        return store.rows("SELECT r.id,r.amount_cent,r.channel,r.reference_no,r.gmt_create,r.voided_at,r.void_reason "
                + occupancy + source + " ORDER BY r.gmt_create DESC,r.id DESC LIMIT ? OFFSET ?", id, limit, offset);
    }

    private static boolean canReadHandover(Identity.Actor actor) {
        return List.of("ADMIN", "DISPATCH", "WORKER").contains(actor.role());
    }

    private static String recordSource(Identity.Actor actor, String stream) {
        if ("handover".equals(stream)) {
            Rules.permitted(canReadHandover(actor));
            return "FROM order_event WHERE order_id=? AND action_code IN ('VISIT_BRIEF','FIELD_UPDATE')";
        }
        if ("events".equals(stream)) {
            return "FROM order_event WHERE order_id=? AND action_code NOT IN ('VISIT_BRIEF','FIELD_UPDATE')" + (actor.role().equals("WORKER")
                    ? " AND action_code NOT IN ('RECEIPT','VOID_RECEIPT','BOOK','REMIND_ACCEPT')"
                    : canReadHandover(actor) ? "" : " AND action_code NOT IN ('REMIND_ACCEPT','SAVE_CHECKS')");
        }
        Rules.require("receipts".equals(stream), "不支持的明细类型");
        Rules.permitted(!actor.role().equals("WORKER"));
        return "FROM receipt r WHERE r.order_id=?";
    }

    Map<String, Object> scoped(Identity.Actor actor, String id) {
        var args = new ArrayList<Object>();
        args.add(id);
        StringBuilder where = new StringBuilder(" WHERE o.id=?");
        scope(actor, where, args);
        return store.one("""
                SELECT o.*,a.display_name AS worker_name,b.title AS area_title
                FROM cleaning_order o LEFT JOIN account a ON o.worker_id=a.id JOIN service_area b ON o.area_id=b.id
                """ + where, args.toArray());
    }

    /** 从冻结的订单明细取加购验收项，不依赖当前目录价格和启停。 */
    List<String> extraLineIds(String orderId) {
        return store.rows("SELECT id FROM order_line WHERE order_id=? AND item_type='EXTRA'", orderId)
                .stream().map(row -> str(row, "id")).toList();
    }

    /** 地址相同的未取消预约不允许重叠，区间按左闭右开处理。 */
    void checkCustomerSlot(Object customer, Object address, Object area, String start, String end, String exclude) {
        Rules.conflict(!addressBusy(customer,address,area,start,end,exclude),"该地址在这个时段已有预约");
    }

    boolean addressBusy(Object customer,Object address,Object area,String start,String end,String exclude) {
        return store.count("""
                SELECT COUNT(*) FROM cleaning_order WHERE customer_id=? AND address_text=? AND area_id=?
                AND id<>? AND state<>'CANCELLED' AND start_at<? AND end_at>?
                """, customer, address, area, exclude, end, start)>0;
    }

    /** 周期改约沿用原单工时及单笔可约建议的占用口径。 */
    boolean availableAt(Map<String,Object> order, LocalDateTime when) {
        return openingTimes(order,str(order,"customer_id"),str(order,"service_id"),CleaningStore.number(order,"duration_min"),
                when.toLocalDate(),str(order,"id"),when).contains(when.format(Rules.SLOT));
    }

    String end(LocalDateTime start, int duration) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(Rules.ZONE));
        Rules.require(start.isAfter(now) && !start.isAfter(now.plusDays(370)), "预约须在未来370天内");
        return start.plusMinutes(duration).format(Rules.SLOT);
    }

    /** 时段结束后仅允许改约或关闭未开工订单；不阻断正在履约的提交。 */
    boolean slotExpired(Map<String, Object> order) {
        return str(order, "end_at").compareTo(LocalDateTime.now(clock.withZone(Rules.ZONE)).format(Rules.SLOT)) <= 0;
    }

    void event(Identity.Actor actor, String id, String action, String before, String after, String note) {
        store.update("""
                INSERT INTO order_event(order_id,actor_id,actor_name,action_code,before_state,after_state,note,gmt_create)
                VALUES (?,?,?,?,?,?,?,?)
                """, id, actor.id(), actor.name(), action, before, after, note, store.now());
    }

    private static void scope(Identity.Actor actor, StringBuilder sql, List<Object> args) {
        switch (actor.role()) {
            case "CUSTOMER" -> {
                sql.append(" AND o.customer_id=?");
                args.add(actor.id());
            }
            case "WORKER" -> {
                sql.append(" AND o.worker_id=? AND o.state<>'CANCELLED'");
                args.add(actor.id());
            }
            case "FINANCE" -> sql.append(" AND o.state='DONE'");
            case "ADMIN", "DISPATCH" -> {
                // 内部调度按本组织范围办理。
            }
            default -> Rules.permitted(false);
        }
    }

    static LocalDate date(String value) {
        try {
            Rules.require(value != null && value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"), "日期格式无效");
            return LocalDate.parse(value);
        } catch (DateTimeParseException ex) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "日期无效");
        }
    }
}
