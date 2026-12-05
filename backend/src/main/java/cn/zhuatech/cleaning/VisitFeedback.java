package cn.zhuatech.cleaning;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;

/**
 * 客户通过已验收原单评价；低分进入调度回访队列，与订单金额和履约状态分开记账。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 */
@Service
class VisitFeedback {
    private final CleaningStore store;
    private final BookingService bookings;
    static final String DUE="(f.follow_state='OPEN' OR (f.follow_state='FOLLOW_UP' AND f.next_contact<=?))";
    record Rating(Integer score,String comment) { }
    record Contact(Integer version,String action,String note,String nextAt,String reply) { }

    VisitFeedback(CleaningStore store,BookingService bookings) { this.store=store;this.bookings=bookings; }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> rate(Identity.Actor actor,String id,String key,Rating input) {
        Rules.role(actor,"CUSTOMER");
        return store.once(actor,key,"RATE:"+id,input,()->{
            var order=bookings.scoped(actor,id);
            Rules.conflict("DONE".equals(order.get("state")),"仅已验收的服务可评价");
            Rules.require(input.score()!=null && input.score()>=1 && input.score()<=5,"请选择 1 至 5 分");
            boolean low=input.score()<=3;
            String text=low?Rules.required(input.comment(),500,"需跟进的问题"):Rules.optional(input.comment(),500,"服务评价");
            Rules.conflict(store.count("SELECT COUNT(*) FROM visit_feedback WHERE order_id=?",id)==0,"本次服务已经评价");
            String state=low?"OPEN":"RECORDED";
            long now=store.now();
            store.update("INSERT INTO visit_feedback(order_id,customer_id,score,comment_text,follow_state,version,created_at,updated_at) VALUES (?,?,?,?,?,0,?,?)",
                    id,actor.id(),input.score(),text,state,now,now);
            return Map.of("id",id,"state",state,"version",0);
        });
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> contact(Identity.Actor actor,String id,String key,Contact input) {
        Rules.role(actor,"ADMIN","DISPATCH");
        return store.once(actor,key,"QUALITY_CONTACT:"+id,input,()->{
            var feedback=store.one("SELECT version,follow_state FROM visit_feedback WHERE order_id=?",id);
            int version=CleaningStore.number(feedback,"version");
            Rules.conflict(input.version()!=null && input.version()==version,"评价已更新，请刷新");
            Rules.conflict(Set.of("OPEN","FOLLOW_UP").contains(feedback.get("follow_state")),"本条评价没有待办回访");
            Rules.require("RETRY".equals(input.action()) || "RESOLVE".equals(input.action()),"回访操作无效");
            boolean retry="RETRY".equals(input.action());
            String state=retry?"FOLLOW_UP":"CLOSED";
            String note=Rules.required(input.note(),500,"内部办理记录");
            String reply=null;Long next=null;
            long now=store.now();
            if(retry) {
                Rules.require(input.reply()==null || input.reply().isBlank(),"预约下次联系不能填写结案答复");
                next=Rules.slot(input.nextAt()).atZone(Rules.ZONE).toInstant().toEpochMilli();
                Rules.require(next>now && next<=Instant.ofEpochMilli(now).atZone(Rules.ZONE).plusYears(1).toInstant().toEpochMilli(),
                        "下次回访须在未来一年内");
            } else {
                Rules.require(input.nextAt()==null || input.nextAt().isBlank(),"完成回访不应设置下次联系时间");
                reply=Rules.required(input.reply(),500,"给客户的处理结果");
            }
            store.update("UPDATE visit_feedback SET follow_state=?,next_contact=?,public_reply=?,version=?,updated_at=? WHERE order_id=?",
                    state,next,reply,version+1,now,id);
            store.update("INSERT INTO feedback_contact(order_id,feedback_version,action_code,staff_id,staff_name,internal_note,next_contact,public_reply,created_at)"
                    +" VALUES (?,?,?,?,?,?,?,?,?)",id,version+1,input.action(),actor.id(),actor.name(),note,next,reply,now);
            return Map.of("id",id,"state",state,"version",version+1);
        });
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> queue(Identity.Actor actor,String filter,int page) {
        Rules.role(actor,"ADMIN","DISPATCH");
        Rules.require(page>=1 && page<=5000,"页码无效");
        Rules.require(Set.of("DUE","LATER","CLOSED").contains(filter),"回访筛选无效");
        var args=new ArrayList<Object>();
        String where=switch(filter) {
            case "DUE" -> DUE;
            case "LATER" -> "(f.follow_state='FOLLOW_UP' AND f.next_contact>?)";
            default -> "f.follow_state='CLOSED'";
        };
        if(!"CLOSED".equals(filter)) args.add(store.now());
        String from=" FROM visit_feedback f JOIN cleaning_order o ON o.id=f.order_id WHERE "+where;
        long total=store.count("SELECT COUNT(*)"+from,args.toArray());
        args.add((page-1)*20);
        String sort="CLOSED".equals(filter)?"f.updated_at DESC":"COALESCE(f.next_contact,f.created_at)";
        var rows=store.rows("SELECT f.order_id AS id,o.order_no,o.service_title,o.start_at,f.score,f.comment_text,f.follow_state,f.next_contact,f.created_at,f.updated_at"
                +from+" ORDER BY "+sort+",f.order_id LIMIT 20 OFFSET ?",args.toArray());
        return Map.of("total",total,"rows",rows);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> history(Identity.Actor actor,String id,int page) {
        Rules.role(actor,"ADMIN","DISPATCH");
        Rules.require(page>=1 && page<=5000,"页码无效");
        bookings.scoped(actor,id);
        var rows=store.rows("SELECT feedback_version,action_code,staff_name,internal_note,next_contact,public_reply,created_at"
                +" FROM feedback_contact WHERE order_id=? ORDER BY feedback_version DESC LIMIT 20 OFFSET ?",id,(page-1)*20);
        return Map.of("rows",rows,"total",store.count("SELECT COUNT(*) FROM feedback_contact WHERE order_id=?",id));
    }
}
