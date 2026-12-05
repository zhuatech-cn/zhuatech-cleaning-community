package cn.zhuatech.cleaning;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static cn.zhuatech.cleaning.CleaningStore.*;

/**
 * 周期加购只覆盖指定项目的数量；保留各次原有的其他项目、价格和排班。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 */
@Service
class SeriesExtras {
    private final BookingService bookings;
    private final CleaningStore store;
    private final ExtraAmendment amendments;
    SeriesExtras(BookingService bookings,CleaningStore store,ExtraAmendment amendments) {
        this.bookings=bookings;this.store=store;this.amendments=amendments;
    }
    record Pick(String id,String fingerprint) { }
    record Change(String extraId,Integer quantity,List<Pick> selected,String reason) { }
    record Row(String id,String orderNo,String start,String end,long amountCent,int currentQty,
               String message,ExtraAmendment.Proposal proposal) { }

    /** 不从请求接收客户或组号，避免跨客户、跨周期写入。 */
    private List<Map<String,Object>> group(Identity.Actor actor,String id) {
        Rules.role(actor,"ADMIN","DISPATCH","CUSTOMER");
        var anchor=bookings.scoped(actor,id);
        var rows=store.rows("""
                SELECT o.*, (SELECT COUNT(*) FROM order_event e WHERE e.order_id=o.id AND e.action_code='START') AS started
                FROM cleaning_order o WHERE o.series_id=? AND o.customer_id=? ORDER BY o.start_at,o.id
                """,anchor.get("series_id"),anchor.get("customer_id"));
        Rules.require(rows.size()>1 && rows.size()<=12,"仅适用于同组周期预约");
        return rows;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public List<Map<String,Object>> options(Identity.Actor actor,String id) {
        var rows=group(actor,id);var first=rows.getFirst();
        return store.rows("""
                SELECT x.id,x.title FROM service_extra x JOIN service_catalog s ON s.id=x.service_id
                WHERE x.service_id=? AND ((s.active=1 AND x.active=1) OR EXISTS
                (SELECT 1 FROM order_line l JOIN cleaning_order o ON l.order_id=o.id
                 WHERE o.series_id=? AND o.customer_id=? AND l.item_type='EXTRA' AND l.item_id=x.id)) ORDER BY x.title,x.id
                """,first.get("service_id"),first.get("series_id"),first.get("customer_id"));
    }

    private List<QuoteService.Selection> selections(List<ExtraAmendment.Choice> options,String extraId,int qty) {
        var result=new ArrayList<QuoteService.Selection>();
        for(var item:options) {
            int value=item.id().equals(extraId)?qty:item.quantity();
            if(value>0) result.add(new QuoteService.Selection(item.id(),value));
        }
        return result;
    }

    /** 不可办理的行仍显示具体原因；仅展示给有权查看该周期的账号。 */
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public List<Row> preview(Identity.Actor actor,String id,String extraId,Integer quantity) {
        var rows=group(actor,id);
        Rules.require(quantity!=null && quantity>=0 && quantity<=20,"加购数量须在0到20之间");
        Rules.require(options(actor,id).stream().anyMatch(x->x.get("id").equals(extraId)),"请选择本周期的加购项目");
        String anchor=rows.stream().filter(r->id.equals(r.get("id"))).map(r->str(r,"start_at")).findFirst().orElseThrow();
        String minute=ArrivalEstimate.minute(store.now()).format(Rules.SLOT);
        var result=new ArrayList<Row>();
        for(var row:rows) {
            var choices=amendments.choices(row);
            var item=choices.stream().filter(c->c.id().equals(extraId)).findFirst().orElse(null);
            int nowQty=item==null?0:item.quantity();
            String start=str(row,"start_at"),message="可办理";ExtraAmendment.Proposal proposal=null;
            if(start.compareTo(anchor)<0) message="早于当前次";
            else if(!ExtraAmendment.beforeVisit(row,minute) || number(row,"started")>0) message="已到时、已出发或不可变更的预约";
            else if(nowQty==quantity) message="数量未改变";
            else if(item==null || quantity>item.maxQty()) message="超过当前限购或项目已停用";
            else {
                try {
                    proposal=amendments.propose(row,new ExtraAmendment.Input(number(row,"version"),
                            selections(choices,extraId,quantity),null,null));
                } catch(ResponseStatusException ex) {
                    if(ex.getStatusCode().value()!=400 && ex.getStatusCode().value()!=409) throw ex;
                    message=ex.getReason();
                }
            }
            result.add(new Row(str(row,"id"),str(row,"order_no"),start,str(row,"end_at"),amount(row,"amount_cent"),
                    nowQty,message,proposal));
        }
        return result;
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> change(Identity.Actor actor,String anchor,String key,Change input) {
        Rules.role(actor,"CUSTOMER","DISPATCH","ADMIN");
        String reason=Rules.required(input.reason(),200,"原因或客户确认依据");
        Rules.require(input.selected()!=null && !input.selected().isEmpty() && input.selected().size()<=12,"请勾选1至12次预约");
        return store.once(actor,key,"SERIES_EXTRAS:"+anchor,input,()->{
            var rows=preview(actor,anchor,input.extraId(),input.quantity()).stream().collect(Collectors.toMap(Row::id,Function.identity()));
            var seen=new HashSet<String>();int reaccept=0;
            for(var choice:input.selected()) {
                Rules.require(choice!=null && choice.id()!=null && seen.add(choice.id()),"选择无效或重复");
                var row=rows.get(choice.id());
                Rules.conflict(row!=null && row.proposal()!=null && row.proposal().fingerprint().equals(choice.fingerprint()),"选中的预约或报价有变化，请重新预览");
                var order=bookings.scoped(actor,choice.id());
                var items=row.proposal().after().stream().map(i->new QuoteService.Selection(i.id(),i.quantity())).toList();
                amendments.applyOne(actor,choice.id(),new ExtraAmendment.Input(number(order,"version"),items,choice.fingerprint(),reason));
                if(row.proposal().mustAccept()) reaccept++;
            }
            return Map.of("changed",seen.size(),"reaccept",reaccept);
        });
    }
}
