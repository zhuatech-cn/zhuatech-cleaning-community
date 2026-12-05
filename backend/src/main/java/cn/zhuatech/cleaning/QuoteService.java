package cn.zhuatech.cleaning;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static cn.zhuatech.cleaning.CleaningStore.amount;
import static cn.zhuatech.cleaning.CleaningStore.number;
import static cn.zhuatech.cleaning.CleaningStore.str;

/**
 * 基础服务和选购项统一由服务端计价，金额用分，工时用分钟。
 *
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 * @since 2026-11-29
 */
@Service
class QuoteService {
    private final CleaningStore store;

    record Selection(String extraId, int quantity) {
    }

    record Input(String serviceId, List<Selection> extras) {
    }

    record Line(String type, String id, String title, int quantity, long unitCent, int unitMin, int version) {
    }

    record Quote(String fingerprint, long amountCent, int durationMin, List<Line> lines, String checklist) {
    }

    record SeriesInput(String serviceId,List<Selection> extras,int visits,List<String> firstOnlyExtraIds) { }
    record SeriesQuote(Quote first,Quote following,int visits,long totalCent,String fingerprint) {
        Quote visit(int index) { return index==0?first:following; }
    }

    /** 首次项仅进入第一单；其余各次从同一份已读目录快照计算，避免分次报价读到不同价目。 */
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public SeriesQuote series(SeriesInput input) {
        Rules.require(input.visits()>=1 && input.visits()<=12,"预约次数须为1至12");
        Quote first=quote(new Input(input.serviceId(),input.extras()));
        var ids=input.firstOnlyExtraIds()==null?List.<String>of():input.firstOnlyExtraIds();
        Rules.require(ids.size()<=15 && (ids.isEmpty() || input.visits()>1),"首次加购仅适用于周期预约，最多15项");
        var only=new HashSet<>(ids);
        Rules.require(only.size()==ids.size() && first.lines().stream()
                .filter(x->"EXTRA".equals(x.type()) && only.contains(x.id())).count()==only.size(),"首次加购必须是已选的不同项目");
        var following=only.isEmpty()?first:summary(first.lines().stream()
                .filter(x->!"EXTRA".equals(x.type()) || !only.contains(x.id())).toList(),first.checklist());
        long total=first.amountCent()+(input.visits()-1L)*following.amountCent();
        return new SeriesQuote(first,following,input.visits(),total,Identity.digest(first.fingerprint()+":"+following.fingerprint()+":"+input.visits()));
    }

    QuoteService(CleaningStore store) {
        this.store = store;
    }

    /** 指纹包含服务、加购版本及数量，价格或内容变化后须重新确认。 */
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Quote quote(Input input) {
        var service = store.one("SELECT * FROM service_catalog WHERE id=? AND active=1",
                Rules.required(input.serviceId(), 36, "服务"));
        var selected = input.extras() == null ? List.<Selection>of() : input.extras();
        Rules.require(selected.size() <= 15 && selected.stream().noneMatch(x -> x == null || x.extraId() == null),
                "加购最多15项且须选定项目");
        var lines = new ArrayList<Line>();
        lines.add(line("SERVICE", service, 1));
        var ids = new HashSet<String>();
        for (Selection selection : selected.stream().sorted(Comparator.comparing(Selection::extraId)).toList()) {
            Rules.require(ids.add(selection.extraId()), "不可重复选择同一加购项");
            var extra = store.one("SELECT * FROM service_extra WHERE id=? AND service_id=? AND active=1",
                    selection.extraId(), input.serviceId());
            Rules.require(selection.quantity() >= 1 && selection.quantity() <= number(extra, "max_qty"),
                    "加购数量超过限购范围：" + str(extra, "title"));
            lines.add(line("EXTRA", extra, selection.quantity()));
        }
        return summary(lines,str(service,"checklist"));
    }

    private static Quote summary(List<Line> lines,String checklist) {
        long total = lines.stream().mapToLong(line -> line.unitCent() * line.quantity()).sum();
        int minutes = lines.stream().mapToInt(line -> line.unitMin() * line.quantity()).sum();
        Rules.require(minutes <= 960, "单次服务总工时不得超过16小时");
        return new Quote(Identity.digest(lines.toString()), total, minutes, List.copyOf(lines),
                checklist);
    }

    private static Line line(String type, Map<String, Object> row, int quantity) {
        return new Line(type, str(row, "id"), str(row, "title"), quantity, amount(row, "price_cent"),
                number(row, "duration_min"), number(row, "version"));
    }
}
