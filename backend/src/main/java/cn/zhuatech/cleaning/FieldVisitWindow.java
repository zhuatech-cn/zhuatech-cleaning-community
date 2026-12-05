package cn.zhuatech.cleaning;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** 上门登记以服务端北京时间和本次预约为准，不用设备时间或预估抵达时间代替实际记录。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/ */
@Service
class FieldVisitWindow {
    private final Clock clock;
    private final int arrivalLead;

    FieldVisitWindow(Clock clock, @Value("${cleaning.arrival-lead-minutes:30}") int arrivalLead) {
        if (arrivalLead < 0 || arrivalLead > 120) {
            throw new IllegalArgumentException("提前到场窗口须为 0 至 120 分钟");
        }
        this.clock = clock;
        this.arrivalLead = arrivalLead;
    }

    record Status(String arrivalOpensAt, String startOpensAt, boolean canArrive, boolean canStart) { }

    LocalDateTime now() {
        return ArrivalEstimate.minute(clock.millis());
    }

    /** 开始分钟包含在窗口内，结束分钟不包含；跨日预约无需特殊分支。 */
    Status evaluate(Map<String, Object> order) {
        var start = Rules.slot(CleaningStore.str(order, "start_at"));
        var end = Rules.slot(CleaningStore.str(order, "end_at"));
        var arrival = start.minusMinutes(arrivalLead);
        var at = now();
        boolean open = at.isBefore(end);
        return new Status(arrival.format(Rules.SLOT), start.format(Rules.SLOT),
                open && !at.isBefore(arrival), open && !at.isBefore(start));
    }
}
