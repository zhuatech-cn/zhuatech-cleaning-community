package cn.zhuatech.cleaning;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 维护服务、加购、客户地址及排班；历史订单保留快照。
 *
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 * @since 2026-11-29
 */
@Service
class DirectoryService {
    private final CleaningStore store;
    private final Identity identity;

    record AreaInput(String title, boolean active) {
    }

    record ServiceInput(String title, String description, long priceCent, int durationMin,
                        List<String> checklist, int version, boolean active) {
    }

    record ExtraInput(String serviceId, String title, long priceCent, int durationMin, int maxQty,
                      int version, boolean active) {
    }

    record AddressInput(String customerId, String areaId, String name, String phone, String address,Integer version,
                        String entryMode,String petNotice) {
    }

    record ShiftInput(String workerId, String areaId, String start, String end) {
    }

    record ShiftChange(Integer version, String start, String end, String reason) {
    }

    record BlockInput(Integer version, String start, String end, String kind) { }

    DirectoryService(CleaningStore store, Identity identity) {
        this.store = store;
        this.identity = identity;
    }

    /** 返回可供当前账号使用的资料，禁止向客户提供其他客户列表。 */
    Map<String, Object> read(Identity.Actor actor, String shiftDay) {
        boolean staff = List.of("ADMIN", "DISPATCH").contains(actor.role());
        String active = staff ? "" : " WHERE active=1";
        List<Map<String, Object>> users = staff ? store.rows("""
                SELECT id,username,display_name,role_code,active FROM account
                WHERE role_code IN ('CUSTOMER','WORKER') OR ?='ADMIN' ORDER BY display_name
                """, actor.role()) : List.of();
        String day = shiftDay == null ? LocalDateTime.now(Rules.ZONE).toLocalDate().toString()
                : Rules.slot(shiftDay + "T00:00").toLocalDate().toString();
        return Map.of("areas", store.rows("SELECT * FROM service_area" + active + " ORDER BY title"),
                "services", store.rows("SELECT * FROM service_catalog" + active + " ORDER BY title"),
                "extras", store.rows("SELECT * FROM service_extra" + active + " ORDER BY title"),
                "users", users,
                "addresses", actor.role().equals("CUSTOMER") ? addresses(actor, actor.id(), false) : List.of(),
                "shifts", staff || actor.role().equals("WORKER") ? shifts(actor, day, 1) : List.of());
    }

    /** 读取与所选日期窗口有交集的班次，保洁员只读本人，结束边界不重复计算。 */
    List<Map<String, Object>> shifts(Identity.Actor actor, String day, int days) {
        Rules.role(actor, "ADMIN", "DISPATCH", "WORKER");
        Rules.require(days == 1 || days == 7, "仅支持单日或一周班次");
        var next = BookingService.date(day).plusDays(days);
        return store.rows("""
                        SELECT s.*,a.display_name,b.title AS area_title FROM worker_shift s
                        JOIN account a ON a.id=s.worker_id JOIN service_area b ON b.id=s.area_id
                        WHERE s.active=1 AND s.start_at<? AND s.end_at>?
                        AND (?=1 OR s.worker_id=?) ORDER BY s.start_at,s.id
                        """, next + "T00:00", day + "T00:00", actor.role().equals("WORKER") ? 0 : 1, actor.id());
    }

    /** 日历按同一数据库快照读取班次和在办任务；不返回客户地址、联系方式及交接备注。 */
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public List<Map<String, Object>> shiftCalendar(Identity.Actor actor, String day, int days) {
        var roster = shifts(actor, day, days);
        if (roster.isEmpty()) {
            return roster;
        }
        var grouped = new HashMap<String, List<Map<String, Object>>>();
        var blocks = new HashMap<String, List<Map<String, Object>>>();
        for (var row : roster) {
            var tasks = new ArrayList<Map<String, Object>>();
            grouped.put(CleaningStore.str(row, "id"), tasks);
            row.put("tasks", tasks);
            var periods = new ArrayList<Map<String,Object>>();
            blocks.put(CleaningStore.str(row,"id"), periods);
            row.put("blocks", periods);
        }
        var tasks = store.rows("""
                SELECT s.id AS shift_id,o.id AS order_id,o.order_no,o.service_title,o.state,o.start_at,o.end_at
                FROM worker_shift s JOIN cleaning_order o ON o.worker_id=s.worker_id AND o.area_id=s.area_id
                  AND o.start_at<s.end_at AND o.end_at>s.start_at
                WHERE s.active=1 AND s.start_at<? AND s.end_at>? AND (?=1 OR s.worker_id=?)
                  AND o.state IN ('ASSIGNED','ACCEPTED','ARRIVED','WORKING')
                ORDER BY s.id,o.start_at,o.order_no
                """, BookingService.date(day).plusDays(days) + "T00:00", day + "T00:00",
                actor.role().equals("WORKER") ? 0 : 1, actor.id());
        for (var task : tasks) {
            grouped.get(task.remove("shift_id")).add(task);
        }
        var periods = store.rows("""
                SELECT b.shift_id,b.id,b.start_at,b.end_at,b.kind FROM shift_block b
                JOIN worker_shift s ON s.id=b.shift_id WHERE b.active=1 AND s.active=1
                AND s.start_at<? AND s.end_at>? AND (?=1 OR s.worker_id=?) ORDER BY b.start_at,b.id
                """, BookingService.date(day).plusDays(days) + "T00:00", day + "T00:00",
                actor.role().equals("WORKER") ? 0 : 1, actor.id());
        for (var period : periods) {
            blocks.get(period.remove("shift_id")).add(period);
        }
        return roster;
    }

    /** 按客户读取地址簿。 */
    List<Map<String, Object>> addresses(Identity.Actor actor, String customerId, boolean includeInactive) {
        Rules.permitted(actor.id().equals(customerId) || List.of("ADMIN", "DISPATCH").contains(actor.role()));
        return store.rows("""
                SELECT a.*,b.title AS area_title,b.active AS area_active FROM customer_address a
                JOIN service_area b ON a.area_id=b.id WHERE a.customer_id=? AND (?=1 OR a.active=1)
                ORDER BY a.active DESC,a.contact_name,a.id
                """, customerId, includeInactive ? 1 : 0);
    }

    @Transactional(rollbackFor = Exception.class)
    public String createAccount(Identity.Actor actor, Identity.AccountInput input) {
        Rules.role(actor, "ADMIN");
        store.lock(actor);
        String id = identity.create(input);
        store.audit(actor, "ACCOUNT_CREATE", id);
        return id;
    }

    @Transactional(rollbackFor = Exception.class)
    public String accountActive(Identity.Actor actor, String id, boolean active) {
        Rules.role(actor, "ADMIN");
        store.lock(actor);
        Rules.conflict(!actor.id().equals(id), "不能停用当前管理员");
        var account = store.one("SELECT id,role_code FROM account WHERE id=?", id);
        if (!active && "WORKER".equals(account.get("role_code"))) {
            Rules.conflict(store.count("""
                    SELECT COUNT(*) FROM cleaning_order WHERE worker_id=?
                    AND state IN ('ASSIGNED','ACCEPTED','ARRIVED','WORKING','REVIEW')
                    """, id) == 0, "保洁员有未完成任务，请先处理派工");
        }
        store.update("UPDATE account SET active=? WHERE id=?", active ? 1 : 0, id);
        if (!active) {
            store.update("DELETE FROM login_session WHERE account_id=?", id);
        }
        store.audit(actor, active ? "ACCOUNT_ENABLE" : "ACCOUNT_DISABLE", id);
        return id;
    }

    @Transactional(rollbackFor = Exception.class)
    public String area(Identity.Actor actor, String id, AreaInput input) {
        Rules.role(actor, "ADMIN");
        store.lock(actor);
        String title = Rules.required(input.title(), 80, "区域");
        if (id == null) {
            id = Rules.id();
            store.update("INSERT INTO service_area(id,title,active) VALUES (?,?,?)", id, title, input.active() ? 1 : 0);
        } else {
            store.one("SELECT id FROM service_area WHERE id=?", id);
            store.update("UPDATE service_area SET title=?,active=? WHERE id=?", title, input.active() ? 1 : 0, id);
        }
        store.audit(actor, "AREA_SAVE", id);
        return id;
    }

    @Transactional(rollbackFor = Exception.class)
    public String service(Identity.Actor actor, String id, ServiceInput input) {
        Rules.role(actor, "ADMIN");
        store.lock(actor);
        String title = Rules.required(input.title(), 80, "服务名称");
        String description = Rules.optional(input.description(), 500, "服务说明");
        Rules.require(input.priceCent() > 0 && input.priceCent() <= 10_000_000L, "服务价格超出范围");
        Rules.require(input.durationMin() >= 15 && input.durationMin() <= 720, "服务工时须为15至720分钟");
        Rules.require(input.checklist() != null && !input.checklist().isEmpty()
                && input.checklist().size() <= 12, "须配置1至12项验收标准");
        List<String> items = input.checklist().stream().map(item -> Rules.required(item, 80, "验收项")).toList();
        Rules.require(items.stream().noneMatch(item -> item.contains("\n") || item.contains("\r"))
                && items.stream().distinct().count() == items.size(), "验收项不可重复或包含换行");
        String checks = String.join("\n", items);
        int enabled = input.active() ? 1 : 0;
        if (id == null) {
            id = Rules.id();
            store.update("""
                    INSERT INTO service_catalog(id,title,description,price_cent,duration_min,checklist,version,active)
                    VALUES (?,?,?,?,?,?,0,?)
                    """, id, title, description, input.priceCent(), input.durationMin(), checks, enabled);
        } else {
            Rules.conflict(store.update("""
                    UPDATE service_catalog SET title=?,description=?,price_cent=?,duration_min=?,checklist=?,
                    version=version+1,active=? WHERE id=? AND version=?
                    """, title, description, input.priceCent(), input.durationMin(), checks, enabled,
                    id, input.version()) == 1, "服务已更新，请刷新");
        }
        store.audit(actor, "SERVICE_SAVE", id);
        return id;
    }

    @Transactional(rollbackFor = Exception.class)
    public String extra(Identity.Actor actor, String id, ExtraInput input) {
        Rules.role(actor, "ADMIN");
        store.lock(actor);
        store.one("SELECT id FROM service_catalog WHERE id=?", input.serviceId());
        Rules.require(input.priceCent() >= 0 && input.priceCent() <= 10_000_000L
                && input.durationMin() >= 0 && input.durationMin() <= 360
                && input.maxQty() >= 1 && input.maxQty() <= 20, "加购金额、工时或限购数量无效");
        String title = Rules.required(input.title(), 80, "加购名称");
        int active = input.active() ? 1 : 0;
        if (id == null) {
            id = Rules.id();
            store.update("""
                    INSERT INTO service_extra(id,service_id,title,price_cent,duration_min,max_qty,version,active)
                    VALUES (?,?,?,?,?,?,0,?)
                    """, id, input.serviceId(), title, input.priceCent(), input.durationMin(), input.maxQty(), active);
        } else {
            Rules.conflict(store.update("""
                    UPDATE service_extra SET title=?,price_cent=?,duration_min=?,max_qty=?,version=version+1,
                    active=? WHERE id=? AND service_id=? AND version=?
                    """, title, input.priceCent(), input.durationMin(), input.maxQty(), active, id,
                    input.serviceId(), input.version()) == 1, "加购已更新或不属于该服务，请刷新");
        }
        store.audit(actor, "EXTRA_SAVE", id);
        return id;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String,Object> address(Identity.Actor actor, String id, AddressInput input,String key) {
        Rules.role(actor, "ADMIN", "DISPATCH", "CUSTOMER");
        // 旧客户端不传请求键仍兼容；控制台提交与网络重试只返回第一次成功写入的地址。
        if(key!=null) return store.once(actor,key,"ADDRESS_SAVE:"+(id==null?"NEW":id),input,()->Map.of("id",saveAddress(actor,id,input)));
        store.lock(actor);
        return Map.of("id",saveAddress(actor,id,input));
    }

    private String saveAddress(Identity.Actor actor,String id,AddressInput input) {
        String customerId = actor.role().equals("CUSTOMER") ? actor.id() : input.customerId();
        store.one("SELECT id FROM account WHERE id=? AND role_code='CUSTOMER' AND active=1", customerId);
        store.one("SELECT id FROM service_area WHERE id=? AND active=1", input.areaId());
        String name = Rules.required(input.name(), 80, "联系人");
        String phone = Rules.required(input.phone(), 32, "联系电话");
        Rules.require(phone.matches("[+0-9() -]{5,32}") && phone.chars().filter(Character::isDigit).count() >= 5,
                "联系电话格式无效");
        String address = Rules.required(input.address(), 300, "详细地址");
        Rules.require(input.entryMode()==null || List.of("UNSPECIFIED","DOORBELL","CALL","RECEPTION").contains(input.entryMode()),"入户方式无效");
        Rules.require(input.petNotice()==null || List.of("UNSPECIFIED","PRESENT","SEPARATED").contains(input.petNotice()),"宠物提示无效");
        Rules.require(id==null || (input.entryMode()==null && input.petNotice()==null) || input.version()!=null,"修改上门约定须提交地址版本");
        if (id == null) {
            id = Rules.id();
            store.update("""
                    INSERT INTO customer_address(id,customer_id,area_id,contact_name,phone,address_text,active,entry_mode,pet_notice)
                    VALUES (?,?,?,?,?,?,1,?,?)
                    """, id, customerId, input.areaId(), name, phone, address,
                    input.entryMode()==null?"UNSPECIFIED":input.entryMode(),input.petNotice()==null?"UNSPECIFIED":input.petNotice());
        } else {
            if (input.version()!=null) {
                var current=store.one("SELECT version FROM customer_address WHERE id=? AND customer_id=?",id,customerId);
                Rules.conflict(CleaningStore.number(current,"version")==input.version(),"地址已更新，请刷新");
            }
            Rules.permitted(store.update("""
                    UPDATE customer_address SET area_id=?,contact_name=?,phone=?,address_text=?,version=version+1,
                    entry_mode=COALESCE(?,entry_mode),pet_notice=COALESCE(?,pet_notice)
                    WHERE id=? AND customer_id=?
                    """, input.areaId(), name, phone, address,input.entryMode(),input.petNotice(),id,customerId) == 1);
        }
        store.audit(actor, "ADDRESS_SAVE", id);
        return id;
    }

    /** 地址只停用，不改写历史订单中的地址与联系人快照。 */
    @Transactional(rollbackFor = Exception.class)
    public String addressActive(Identity.Actor actor, String id, boolean active) {
        Rules.role(actor, "CUSTOMER");
        store.lock(actor);
        var row = store.one("""
                SELECT a.active,b.active AS area_active FROM customer_address a
                JOIN service_area b ON a.area_id=b.id WHERE a.id=? AND a.customer_id=?
                """, id, actor.id());
        int target = active ? 1 : 0;
        if (CleaningStore.number(row, "active") != target) {
            Rules.conflict(!active || CleaningStore.number(row, "area_active") == 1,
                    "区域已停用，请先将地址改到有效区域");
            store.update("UPDATE customer_address SET active=?,version=version+1 WHERE id=? AND customer_id=?",
                    target, id, actor.id());
            store.audit(actor, active ? "ADDRESS_ENABLE" : "ADDRESS_DISABLE", id);
        }
        return id;
    }

    @Transactional(rollbackFor = Exception.class)
    public String shift(Identity.Actor actor, ShiftInput input) {
        Rules.role(actor, "ADMIN", "DISPATCH");
        store.lock(actor);
        store.one("SELECT id FROM account WHERE id=? AND role_code='WORKER' AND active=1", input.workerId());
        store.one("SELECT id FROM service_area WHERE id=? AND active=1", input.areaId());
        validateShiftRange(input.workerId(), "", input.start(), input.end());
        String id = Rules.id();
        store.update("INSERT INTO worker_shift(id,worker_id,area_id,start_at,end_at,active) VALUES (?,?,?,?,?,1)",
                id, input.workerId(), input.areaId(), input.start(), input.end());
        store.audit(actor, "SHIFT_CREATE", id);
        return id;
    }

    /** 调整时间须保持原服务人员和区域，并完整覆盖该班次已有的在办订单。 */
    @Transactional(rollbackFor = Exception.class)
    public String editShift(Identity.Actor actor, String id, ShiftChange change) {
        Rules.role(actor, "ADMIN", "DISPATCH");
        store.lock(actor);
        var shift = currentShift(id, change.version());
        String reason = Rules.required(change.reason(), 300, "调整原因");
        var oldStart = shift.get("start_at");
        var oldEnd = shift.get("end_at");
        Rules.conflict(!oldStart.equals(change.start()) || !oldEnd.equals(change.end()), "班次时间未发生变化");
        validateShiftRange(shift.get("worker_id"), id, change.start(), change.end());
        Rules.conflict(store.count("SELECT COUNT(*) FROM shift_block WHERE shift_id=? AND active=1 AND (start_at<? OR end_at>?)",
                id, change.start(), change.end()) == 0, "新班次未覆盖停派时段，请先解除停派");
        Rules.conflict(store.count("""
                SELECT COUNT(*) FROM cleaning_order
                WHERE worker_id=? AND area_id=? AND start_at<? AND end_at>?
                  AND state IN ('ASSIGNED','ACCEPTED','ARRIVED','WORKING')
                  AND (start_at<? OR end_at>?)
                """, shift.get("worker_id"), shift.get("area_id"), oldEnd, oldStart,
                change.start(), change.end()) == 0, "新班次未覆盖已有任务，请先调整相应订单");
        store.update("UPDATE worker_shift SET start_at=?,end_at=?,version=version+1 WHERE id=?",
                change.start(), change.end(), id);
        store.audit(actor, "SHIFT_EDIT", id,
                oldStart + " 至 " + oldEnd + " → " + change.start() + " 至 " + change.end() + "；" + reason);
        return id;
    }

    @Transactional(rollbackFor = Exception.class)
    public String cancelShift(Identity.Actor actor, String id, Integer version) {
        Rules.role(actor, "ADMIN", "DISPATCH");
        store.lock(actor);
        var shift = currentShift(id, version);
        Rules.conflict(store.count("SELECT COUNT(*) FROM shift_block WHERE shift_id=? AND active=1",id)==0,
                "班次有停派记录，请先解除停派");
        Rules.conflict(store.count("""
                SELECT COUNT(*) FROM cleaning_order WHERE worker_id=? AND start_at<? AND end_at>?
                AND state IN ('ASSIGNED','ACCEPTED','ARRIVED','WORKING')
                """, shift.get("worker_id"), shift.get("end_at"), shift.get("start_at")) == 0,
                "该班次仍有任务，请先调整派工");
        store.update("UPDATE worker_shift SET active=0,version=version+1 WHERE id=?", id);
        store.audit(actor, "SHIFT_CANCEL", id);
        return id;
    }

    private Map<String, Object> currentShift(String id, Integer version) {
        var row = store.one("SELECT * FROM worker_shift WHERE id=?", id);
        Rules.conflict(version != null && version == CleaningStore.number(row, "version")
                && CleaningStore.number(row, "active") == 1, "班次已变更，请刷新排班");
        return row;
    }

    /** 停派与派工竞争同一事务锁，不挤掉既有预约。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String,Object> block(Identity.Actor actor, String key, String id, BlockInput input) {
        Rules.role(actor,"ADMIN","DISPATCH");
        return store.once(actor,key,"BLOCK:"+id,input,() -> applyBlock(actor,id,input));
    }

    /** 调用方已经持有写事务锁；普通停派与替班后停派沿用同一套复核。 */
    Map<String,Object> applyBlock(Identity.Actor actor, String id, BlockInput input) {
            var shift = currentShift(id,input.version());
            var start = Rules.slot(input.start());
            var end = Rules.slot(input.end());
            Rules.require(end.isAfter(start) && end.isAfter(java.time.Instant.ofEpochMilli(store.now())
                    .atZone(Rules.ZONE).toLocalDateTime()), "停派结束须晚于开始且未过期");
            Rules.require(input.start().compareTo(CleaningStore.str(shift,"start_at"))>=0
                    && input.end().compareTo(CleaningStore.str(shift,"end_at"))<=0, "停派时段须在本班次内");
            Rules.require(input.kind()!=null && List.of("BREAK","TRAINING","UNAVAILABLE").contains(input.kind()),
                    "请选择停派类型");
            Rules.conflict(store.count("SELECT COUNT(*) FROM worker_busy_slot WHERE worker_id=? AND start_at<? AND end_at>?",
                    shift.get("worker_id"),input.end(),input.start())==0, "该时段有在办订单或已停派，请先调整");
            String blockId = Rules.id();
            store.update("INSERT INTO shift_block(id,shift_id,start_at,end_at,kind,active) VALUES (?,?,?,?,?,1)",
                    blockId,id,input.start(),input.end(),input.kind());
            store.update("UPDATE worker_shift SET version=version+1 WHERE id=?",id);
            store.audit(actor,"SHIFT_BLOCK",id,blockId+" "+input.kind()+" "+input.start()+" 至 "+input.end());
            return Map.of("id",blockId);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String,Object> release(Identity.Actor actor, String key, String id, String blockId, Integer version) {
        Rules.role(actor,"ADMIN","DISPATCH");
        return store.once(actor,key,"UNBLOCK:"+blockId,Map.of("shift",id,"version",version),() -> {
            currentShift(id,version);
            Rules.conflict(store.update("UPDATE shift_block SET active=0 WHERE id=? AND shift_id=? AND active=1",
                    blockId,id)==1,"停派记录已变更，请刷新");
            store.update("UPDATE worker_shift SET version=version+1 WHERE id=?",id);
            store.audit(actor,"SHIFT_UNBLOCK",id,blockId);
            return Map.of("id",blockId);
        });
    }

    private void validateShiftRange(Object workerId, String id, String from, String to) {
        var start = Rules.slot(from);
        var end = Rules.slot(to);
        Rules.require(end.isAfter(start) && !end.isAfter(start.plusHours(16)), "班次须大于0且不超过16小时");
        Rules.conflict(store.count("""
                SELECT COUNT(*) FROM worker_shift WHERE worker_id=? AND id<>? AND active=1
                AND start_at<? AND end_at>?
                """, workerId, id, to, from) == 0, "该保洁员班次重叠");
    }
}
