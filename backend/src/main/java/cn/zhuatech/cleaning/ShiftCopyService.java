package cn.zhuatech.cleaning;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 周排班复用；只复制班次，不复制预约、派工及履约记录。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 */
@Service
class ShiftCopyService {
    private static final int LIMIT = 200;
    private final CleaningStore store;

    ShiftCopyService(CleaningStore store) {
        this.store = store;
    }

    record Selection(String id, int version) { }
    record Copy(String day, String workerId, String areaId, List<Selection> selected) { }
    record Entry(String id, int version, String workerId, String name, String areaId, String area,
                 String start, String end, String status) { }

    /** 以开始日期决定归属周，周日跨夜班只复制一次。冲突检查不能受区域筛选影响。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Entry> preview(Identity.Actor actor, String day, String worker, String area) {
        Rules.role(actor, "ADMIN", "DISPATCH");
        var monday = BookingService.date(day);
        Rules.require(monday.getDayOfWeek() == DayOfWeek.MONDAY && monday.getYear() <= 9998, "请选择完整的排班周");
        String workerFilter = Rules.optional(worker, 36, "保洁员");
        String areaFilter = Rules.optional(area, 36, "区域");
        var next = monday.plusWeeks(1);
        var sources = store.rows("""
                SELECT s.*,a.display_name,a.active AS person_active,b.title,b.active AS area_active
                FROM worker_shift s JOIN account a ON a.id=s.worker_id JOIN service_area b ON b.id=s.area_id
                WHERE s.active=1 AND s.start_at>=? AND s.start_at<? AND (?='' OR s.worker_id=?)
                AND (?='' OR s.area_id=?) ORDER BY s.start_at,a.display_name,s.id LIMIT 201
                """, midnight(monday), midnight(next), workerFilter, workerFilter, areaFilter, areaFilter);
        Rules.require(sources.size() <= LIMIT, "超过200条班次，请先按保洁员或区域筛选");
        if (sources.isEmpty()) {
            return List.of();
        }
        var occupied = store.rows("""
                SELECT worker_id,area_id,start_at,end_at FROM worker_shift
                WHERE active=1 AND end_at>? AND start_at<? AND (?='' OR worker_id=?)
                ORDER BY worker_id,start_at
                """, midnight(next), midnight(next.plusDays(8)), workerFilter, workerFilter)
                .stream().collect(Collectors.groupingBy(r -> CleaningStore.str(r, "worker_id")));
        String now = Instant.ofEpochMilli(store.now()).atZone(Rules.ZONE).format(Rules.SLOT);
        return sources.stream().map(r -> {
            String person = CleaningStore.str(r, "worker_id");
            String start = plusWeek(r, "start_at");
            String end = plusWeek(r, "end_at");
            String status = "READY";
            if (CleaningStore.number(r, "person_active") == 0 || CleaningStore.number(r, "area_active") == 0) {
                status = "INACTIVE";
            } else if (start.compareTo(now) < 0) {
                status = "PAST";
            } else {
                for (var old : occupied.getOrDefault(person, List.of())) {
                    String a = CleaningStore.str(old, "start_at");
                    String b = CleaningStore.str(old, "end_at");
                    if (a.compareTo(end) < 0 && b.compareTo(start) > 0) {
                        status = a.equals(start) && b.equals(end) && old.get("area_id").equals(r.get("area_id"))
                                ? "EXISTS" : "CONFLICT";
                        break;
                    }
                }
            }
            return new Entry(CleaningStore.str(r, "id"), CleaningStore.number(r, "version"), person,
                    CleaningStore.str(r, "display_name"), CleaningStore.str(r, "area_id"),
                    CleaningStore.str(r, "title"), start, end, status);
        }).toList();
    }

    /** 全部选中项在写锁内复核并一次提交。任意一项过期或冲突，整批不写入。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> copy(Identity.Actor actor, String key, Copy input) {
        Rules.role(actor, "ADMIN", "DISPATCH");
        Rules.require(input.selected() != null && !input.selected().isEmpty() && input.selected().size() <= LIMIT,
                "请勾选1至200个可复制班次");
        return store.once(actor, key, "SHIFT_COPY", input, () -> {
            var entries = new HashMap<String, Entry>();
            preview(actor, input.day(), input.workerId(), input.areaId()).forEach(e -> entries.put(e.id(), e));
            var seen = new HashSet<String>();
            for (var choice : input.selected()) {
                Rules.require(choice != null && choice.id() != null && seen.add(choice.id()), "班次选择无效或重复");
                var row = entries.get(choice.id());
                Rules.conflict(row != null && row.version() == choice.version() && row.status().equals("READY"),
                        "排班已变化，请重新预览");
                String id = Rules.id();
                store.update("INSERT INTO worker_shift(id,worker_id,area_id,start_at,end_at,active) VALUES (?,?,?,?,?,1)",
                        id, row.workerId(), row.areaId(), row.start(), row.end());
                store.audit(actor, "SHIFT_COPY", id, "来源班次：" + row.id() + "；" + row.start() + " 至 " + row.end());
            }
            return Map.of("created", seen.size());
        });
    }

    private static String plusWeek(Map<String, Object> row, String field) {
        return Rules.slot(CleaningStore.str(row, field)).plusWeeks(1).format(Rules.SLOT);
    }

    private static String midnight(LocalDate day) {
        return day + "T00:00";
    }
}
