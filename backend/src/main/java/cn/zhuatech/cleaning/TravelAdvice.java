package cn.zhuatech.cleaning;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import static cn.zhuatech.cleaning.CleaningStore.str;

/**
 * 依据计划时段比较同一人员的相邻上门任务；不查询地图，也不向客户端返回相邻客户的地址。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 */
@Service
class TravelAdvice {
    static final Set<String> ACTIVE = Set.of("ASSIGNED","ACCEPTED","ARRIVED","WORKING");
    record Hint(int thresholdMinutes, Integer beforeMinutes, Integer afterMinutes) { }
    record Stop(String key, String id, String worker, String area, String address, LocalDateTime start, LocalDateTime end) {
        static Stop of(Map<String,Object> row, String key, String worker) {
            return new Stop(key,str(row,"id"),worker,str(row,"area_id"),str(row,"address_text"),
                    Rules.slot(str(row,"start_at")),Rules.slot(str(row,"end_at")));
        }
    }
    private final CleaningStore store;
    private final int minutes;

    TravelAdvice(CleaningStore store,@Value("${cleaning.travel-warning-minutes:30}") int minutes) {
        if (minutes < 0 || minutes > 240) throw new IllegalArgumentException("转场提示阈值须为 0–240 分钟");
        this.store = store;
        this.minutes = minutes;
    }

    /** 以服务日和有限人员批次读取前后相邻记录；不受页面筛选、分页和午夜边界影响。 */
    Map<String,Hint> evaluate(List<Stop> visits) {
        var result = new HashMap<String,Hint>();
        if (minutes == 0) return result;
        for (var group : visits.stream().collect(Collectors.groupingBy(v->v.start().toLocalDate())).values()) {
            var lower = group.stream().map(Stop::start).min(LocalDateTime::compareTo).orElseThrow().minusMinutes(minutes);
            var upper = group.stream().map(Stop::end).max(LocalDateTime::compareTo).orElseThrow().plusMinutes(minutes);
            var byWorker = group.stream().collect(Collectors.groupingBy(Stop::worker));
            var workers = new ArrayList<>(byWorker.keySet());
            for (int i=0;i<workers.size();i+=200) {
                var batch=workers.subList(i, Math.min(i+200,workers.size()));
                var args = new ArrayList<Object>(batch);
                args.add(upper.format(Rules.SLOT));
                args.add(lower.format(Rules.SLOT));
                var nearby = store.rows("SELECT id,worker_id,area_id,address_text,start_at,end_at FROM cleaning_order"
                        +" WHERE worker_id IN ("+String.join(",",Collections.nCopies(batch.size(),"?"))+")"
                        +" AND state IN ('ASSIGNED','ACCEPTED','ARRIVED','WORKING') AND start_at<? AND end_at>?",
                        args.toArray()).stream().map(r->Stop.of(r,str(r,"id"),str(r,"worker_id")))
                        .collect(Collectors.groupingBy(Stop::worker));
                for (String worker : batch) {
                    for (var visit : byWorker.get(worker)) {
                        var hint = compare(visit,nearby.getOrDefault(worker,List.of()),minutes);
                        if (hint != null) result.put(visit.key(),hint);
                    }
                }
            }
        }
        return result;
    }

    static Hint compare(Stop visit,List<Stop> nearby,int threshold) {
        Stop previous=null, next=null;
        for (Stop other : nearby) {
            if (other.id().equals(visit.id())) continue;
            if (!other.end().isAfter(visit.start()) && (previous==null || other.end().isAfter(previous.end()))) previous=other;
            if (!other.start().isBefore(visit.end()) && (next==null || other.start().isBefore(next.start()))) next=other;
        }
        Integer before = gap(previous,visit,threshold), after = gap(visit,next,threshold);
        return before==null && after==null ? null : new Hint(threshold,before,after);
    }

    private static Integer gap(Stop left,Stop right,int threshold) {
        if (left==null || right==null || (left.area().equals(right.area()) && left.address().strip().equals(right.address().strip()))) return null;
        long gap = Duration.between(left.end(),right.start()).toMinutes();
        return gap >= 0 && gap < threshold ? (int)gap : null;
    }
}
