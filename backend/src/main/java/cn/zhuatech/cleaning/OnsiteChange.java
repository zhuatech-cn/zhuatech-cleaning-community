package cn.zhuatech.cleaning;

import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 保洁员到场后，客户可以申请而不能擅自释放现场派工。核实通过后沿用原单的改约或取消事务。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 */
@Service
class OnsiteChange {
    static final String PENDING="EXISTS (SELECT 1 FROM onsite_change x WHERE x.order_id=o.id AND x.open_marker=1)";
    static final String DISPLAY="id,change_type,proposed_start,reason,state,created_at,resolved_at,decision_note";
    private final CleaningStore store;
    private final BookingService bookings;
    private final FulfillmentService fulfillment;

    OnsiteChange(CleaningStore store,BookingService bookings,FulfillmentService fulfillment) {
        this.store=store;this.bookings=bookings;this.fulfillment=fulfillment;
    }
    record Request(Integer version,String type,String start,String reason) { }
    record Decision(Integer version,String requestId,String action,String note) { }

    static boolean pending(CleaningStore store,String id) {
        return store.count("SELECT COUNT(*) FROM onsite_change WHERE order_id=? AND open_marker=1",id)>0;
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> create(Identity.Actor actor,String id,String key,Request input) {
        Rules.role(actor,"CUSTOMER");
        return store.once(actor,key,"ONSITE_REQUEST:"+id,input,()->{
            var o=bookings.scoped(actor,id);
            int version=check(o,input.version());
            Rules.conflict(!pending(store,id),"已有申请待处理");
            Rules.require("CANCEL".equals(input.type()) || "RESCHEDULE".equals(input.type()),"变更类型无效");
            String reason=Rules.required(input.reason(),500,"申请原因");
            String start=null;
            if ("RESCHEDULE".equals(input.type())) {
                var at=Rules.slot(input.start());
                start=at.format(Rules.SLOT);
                Rules.require(!start.equals(o.get("start_at")),"请选择不同的预约时段");
                String end=bookings.end(at,CleaningStore.number(o,"duration_min"));
                bookings.checkCustomerSlot(o.get("customer_id"),o.get("address_text"),o.get("area_id"),start,end,id);
            } else {
                Rules.require(input.start()==null || input.start().isBlank(),"取消申请不接受新时段");
            }
            String rid=Rules.id();
            store.update("INSERT INTO onsite_change(id,order_id,order_version,change_type,proposed_start,reason,state,open_marker,created_at) "
                    +"VALUES (?,?,?,?,?,?,'OPEN',1,?)",rid,id,version+1,input.type(),start,reason,store.now());
            advance(actor,o,version,"ONSITE_REQUEST","客户提交到场后变更申请，待调度核实","CHANGE_PENDING");
            return Map.of("requestId",rid,"version",version+1);
        });
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> decide(Identity.Actor actor,String id,String key,Decision input) {
        Rules.require(input!=null && input.action()!=null,"办理方式必填");
        boolean withdraw="WITHDRAW".equals(input.action());
        if (withdraw) Rules.role(actor,"CUSTOMER"); else Rules.role(actor,"ADMIN","DISPATCH");
        return store.once(actor,key,"ONSITE_DECIDE:"+id,input,()->{
            var o=bookings.scoped(actor,id);
            int version=check(o,input.version());
            String rid=Rules.required(input.requestId(),36,"变更申请");
            var row=store.one("SELECT id,state,change_type,proposed_start FROM onsite_change WHERE order_id=? AND id=?",id,rid);
            Rules.conflict("OPEN".equals(row.get("state")),"该申请已处理");
            String state=switch(input.action()) {
                case "APPROVE" -> "APPROVED";
                case "DECLINE" -> "DECLINED";
                case "WITHDRAW" -> "WITHDRAWN";
                default -> throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"办理方式无效");
            };
            String note=withdraw?"客户撤回申请":Rules.required(input.note(),500,"核实说明");
            int changed=store.update("UPDATE onsite_change SET state=?,open_marker=NULL,resolved_by=?,resolved_at=?,decision_note=? WHERE id=? AND open_marker=1",
                    state,actor.id(),store.now(),note,rid);
            Rules.conflict(changed==1,"申请已变化，请刷新");
            if ("APPROVED".equals(state)) {
                // 同事务：时段被占或已过、他人并发办理时，申请仍待处理，原单不变。
                var result=fulfillment.apply(actor,id,new FulfillmentService.Change(CleaningStore.str(row,"change_type"),version,null,
                        CleaningStore.str(row,"proposed_start"),"核准客户的到场变更申请",null,null,null,null,null,null,null));
                return Map.of("requestId",rid,"version",result.get("version"));
            }
            advance(actor,o,version,withdraw?"ONSITE_WITHDRAW":"ONSITE_DECLINE",withdraw?"客户撤回现场变更申请":"调度未同意现场变更，按原预约办理","CHANGE_CLEARED");
            if(!withdraw) CustomerNotices.publish(store,actor,o,"ONSITE_DECLINE",version+1,null,null,null,null);
            return Map.of("requestId",rid,"version",version+1);
        });
    }

    private static int check(Map<String,Object> o,Integer supplied) {
        Rules.conflict("ARRIVED".equals(o.get("state")),"仅已到场、尚未开工的预约可办理现场变更");
        int version=CleaningStore.number(o,"version");
        Rules.conflict(supplied!=null && supplied==version,"订单已更新，请刷新");
        return version;
    }

    private void advance(Identity.Actor actor,Map<String,Object> order,int version,String action,String note,String kind) {
        String id=CleaningStore.str(order,"id");
        Rules.conflict(store.update("UPDATE cleaning_order SET version=version+1,gmt_modified=? WHERE id=? AND version=?",
                store.now(),id,version)==1,"订单已更新，请刷新");
        bookings.event(actor,id,action,"ARRIVED","ARRIVED",note);
        WorkerNotices.add(store,order,order.get("worker_id"),version+1,kind,order.get("end_at"));
    }

    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Map<String,Object> history(Identity.Actor actor,String id,int page) {
        Rules.role(actor,"ADMIN","DISPATCH","CUSTOMER");
        bookings.scoped(actor,id);Rules.require(page>=1 && page<=5000,"页码无效");
        return Map.of("total",store.count("SELECT COUNT(*) FROM onsite_change WHERE order_id=?",id),"pageSize",20,"rows",
                store.rows("SELECT "+DISPLAY+" FROM onsite_change WHERE order_id=? ORDER BY order_version DESC LIMIT 20 OFFSET ?",id,(page-1)*20));
    }
}
