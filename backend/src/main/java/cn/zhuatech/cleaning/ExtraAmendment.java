package cn.zhuatech.cleaning;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static cn.zhuatech.cleaning.CleaningStore.*;

/**
 * 上门前单次调整：原有项目沿用订单约定单价和工时，新项目才使用当前目录。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 */
@Service
class ExtraAmendment {
    private final CleaningStore store;
    private final BookingService bookings;
    private final JsonMapper json;
    ExtraAmendment(CleaningStore store,BookingService bookings,JsonMapper json) {
        this.store=store;this.bookings=bookings;this.json=json;
    }

    record Input(Integer version,List<QuoteService.Selection> extras,String fingerprint,String reason) { }
    record Item(String id,String title,long unitCent,int unitMin,int quantity) { }
    record Choice(String id,String title,long unitCent,int unitMin,int quantity,int maxQty,boolean expandable) { }
    record Proposal(String fingerprint,long beforeAmount,long afterAmount,String beforeEnd,String afterEnd,
                    int durationMin,List<Item> before,List<Item> after,boolean mustAccept) { }

    static boolean beforeVisit(Map<String,Object> order,String minute) {
        return List.of("PENDING","ASSIGNED","ACCEPTED").contains(str(order,"state"))
                && order.get("arrival_eta")==null && str(order,"start_at").compareTo(minute)>0;
    }

    private Map<String,Object> editable(Identity.Actor actor,String id) {
        Rules.role(actor,"CUSTOMER","ADMIN","DISPATCH");
        var order=bookings.scoped(actor,id);
        Rules.conflict(beforeVisit(order,ArrivalEstimate.minute(store.now()).format(Rules.SLOT))
                && store.count("SELECT COUNT(*) FROM order_event WHERE order_id=? AND action_code='START'",id)==0,
                "仅未出发、未到预约时间且未履约过的预约可调整加购");
        return order;
    }

    List<Choice> choices(Map<String,Object> order) {
        // 曾购项目停用仍可减量，不允许增量；现限购低于历史数量时不强制削减旧单。
        var rows=store.rows("""
                SELECT e.id,e.title,e.price_cent,e.duration_min,e.max_qty,e.active,s.active AS service_active,
                l.title AS booked_title,l.quantity,l.unit_cent,l.unit_min FROM service_extra e
                JOIN service_catalog s ON s.id=e.service_id
                LEFT JOIN order_line l ON l.order_id=? AND l.item_type='EXTRA' AND l.item_id=e.id
                WHERE e.service_id=? AND ((s.active=1 AND e.active=1) OR l.id IS NOT NULL) ORDER BY e.id
                """,order.get("id"),order.get("service_id"));
        return rows.stream().map(r->{
            boolean old=r.get("quantity")!=null;
            int qty=old?number(r,"quantity"):0;
            int limit=number(r,"active")==1 && number(r,"service_active")==1?number(r,"max_qty"):0;
            return new Choice(str(r,"id"),str(r,old?"booked_title":"title"),amount(r,old?"unit_cent":"price_cent"),
                    number(r,old?"unit_min":"duration_min"),qty,Math.max(qty,limit),limit>qty);
        }).toList();
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> options(Identity.Actor actor,String id) {
        var order=editable(actor,id);
        return Map.of("version",order.get("version"),"choices",choices(order));
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Proposal preview(Identity.Actor actor,String id,Input input) {
        return propose(editable(actor,id),input);
    }

    Proposal propose(Map<String,Object> order,Input input) {
        Rules.conflict(input.version()!=null && input.version()==number(order,"version"),"订单已更新，请刷新");
        Rules.require(input.extras()!=null && input.extras().size()<=15,"请提交本次完整加购选择，最多15项");
        var selected=new HashMap<String,Integer>();
        for(var x:input.extras()) {
            Rules.require(x!=null && x.extraId()!=null && x.quantity()>0 && selected.put(x.extraId(),x.quantity())==null,
                    "加购项目或数量无效，不能重复");
        }
        long original=amount(order,"amount_cent"),price=original;
        int duration=number(order,"duration_min");
        var before=new ArrayList<Item>();var after=new ArrayList<Item>();
        for(var c:choices(order)) {
            int qty=selected.getOrDefault(c.id(),0);
            selected.remove(c.id());
            Rules.require(qty<=c.maxQty(),"所选数量超过当前可调整范围："+c.title());
            if(c.quantity()>0) before.add(new Item(c.id(),c.title(),c.unitCent(),c.unitMin(),c.quantity()));
            if(qty>0) after.add(new Item(c.id(),c.title(),c.unitCent(),c.unitMin(),qty));
            price+=(qty-c.quantity())*c.unitCent();duration+=(qty-c.quantity())*c.unitMin();
        }
        Rules.require(selected.isEmpty(),"含已停用或不属于本服务的加购");
        Rules.conflict(!before.equals(after),"加购项目没有变化");
        Rules.require(duration>0 && duration<=960 && price>=0,"调整后单次工时须在16小时内且金额不能为负");
        String id=str(order,"id"),start=str(order,"start_at"),oldEnd=str(order,"end_at");
        String end=bookings.end(Rules.slot(start),duration);
        if(end.compareTo(oldEnd)>0) verifyExtension(order,id,start,end);
        String fingerprint=Identity.digest(json.writeValueAsString(List.of(id,input.version(),before,after,price,end)));
        return new Proposal(fingerprint,original,price,oldEnd,end,duration,before,after,"ACCEPTED".equals(order.get("state")));
    }

    private void verifyExtension(Map<String,Object> order,String id,String start,String end) {
        bookings.checkCustomerSlot(order.get("customer_id"),order.get("address_text"),order.get("area_id"),start,end,id);
        Object worker=order.get("worker_id");
        if(worker==null) return;
        Rules.conflict(store.count("SELECT COUNT(*) FROM worker_shift WHERE worker_id=? AND area_id=? AND active=1 AND start_at<=? AND end_at>=?",
                worker,order.get("area_id"),start,end)>0,"加购后的结束时间超出原保洁员班次，请调整预约安排");
        Rules.conflict(store.count("SELECT COUNT(*) FROM worker_busy_slot WHERE worker_id=? AND start_at<? AND end_at>? AND (order_id IS NULL OR order_id<>?)",
                worker,end,start,id)==0,"加购后的时段与原保洁员其他任务或停派冲突");
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> confirm(Identity.Actor actor,String id,String key,Input input) {
        Rules.role(actor,"ADMIN","DISPATCH","CUSTOMER");
        return store.once(actor,key,"EXTRA_CHANGE:"+id,input,()->applyOne(actor,id,input));
    }

    /** 调用者持有业务写锁；单笔或周期办理都重新核对现场、约定价格和时段占用。 */
    Map<String,Object> applyOne(Identity.Actor actor,String id,Input input) {
            var order=editable(actor,id);
            var p=propose(order,input);
            Rules.conflict(p.fingerprint().equals(input.fingerprint()),"加购试算已变化，请重新核对");
            String reason=Rules.required(input.reason(),200,"调整原因或客户确认依据");
            int version=number(order,"version")+1;
            // 基础服务及未移除项目的行 ID 不变，现场与历史不按可变的目录标题关联。
            for(Item old:p.before()) if (p.after().stream().noneMatch(x->x.id().equals(old.id()))) {
                store.update("DELETE FROM order_line WHERE order_id=? AND item_type='EXTRA' AND item_id=?",id,old.id());
            }
            for(Item x:p.after()) {
                if(p.before().stream().anyMatch(old->old.id().equals(x.id()))) {
                    store.update("UPDATE order_line SET quantity=? WHERE order_id=? AND item_type='EXTRA' AND item_id=?",x.quantity(),id,x.id());
                } else {
                    store.update("INSERT INTO order_line(id,order_id,item_type,item_id,title,quantity,unit_cent,unit_min) VALUES (?,?,'EXTRA',?,?,?,?,?)",
                            Rules.id(),id,x.id(),x.title(),x.quantity(),x.unitCent(),x.unitMin());
                }
            }
            String state=str(order,"state"),next=p.mustAccept()?"ASSIGNED":state;
            int changed=store.update("UPDATE cleaning_order SET amount_cent=?,duration_min=?,end_at=?,state=?,accepted_at=NULL,version=?,gmt_modified=? WHERE id=? AND version=?",
                    p.afterAmount(),p.durationMin(),p.afterEnd(),next,version,store.now(),id,input.version());
            Rules.conflict(changed==1,"订单已更新，请刷新");
            store.update("INSERT INTO order_extra_change(order_id,order_version,before_json,after_json,before_amount,after_amount,before_end,after_end,reason,actor_name,saved_at)"
                    +" VALUES (?,?,?,?,?,?,?,?,?,?,?)",id,version,json.writeValueAsString(p.before()),json.writeValueAsString(p.after()),
                    p.beforeAmount(),p.afterAmount(),p.beforeEnd(),p.afterEnd(),reason,actor.name(),store.now());
            bookings.event(actor,id,"EXTRAS_CHANGE",state,next,"调整本次加购，结束时间 "+p.afterEnd().replace('T',' ')+(p.mustAccept()?"；原保洁员须重新接单":""));
            WorkerNotices.add(store,order,order.get("worker_id"),version,"EXTRAS_CHANGE",p.afterEnd());
            CustomerNotices.publish(store,actor,order,"EXTRAS_CHANGE",version,order.get("start_at"),p.afterEnd(),p.beforeAmount(),p.afterAmount());
            return Map.of("id",id,"version",version,"state",next);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> history(Identity.Actor actor,String id,int page) {
        Rules.role(actor,"ADMIN","DISPATCH","CUSTOMER","FINANCE");
        bookings.scoped(actor,id);
        Rules.require(page>=1 && page<=5000,"页码无效");
        var rows=store.rows("SELECT * FROM order_extra_change WHERE order_id=? ORDER BY order_version DESC LIMIT 20 OFFSET ?",id,(page-1)*20);
        for(var row:rows) {
            row.put("before",json.readValue((String)row.remove("before_json"),Item[].class));
            row.put("after",json.readValue((String)row.remove("after_json"),Item[].class));
        }
        return Map.of("rows",rows,"total",store.count("SELECT COUNT(*) FROM order_extra_change WHERE order_id=?",id));
    }
}
