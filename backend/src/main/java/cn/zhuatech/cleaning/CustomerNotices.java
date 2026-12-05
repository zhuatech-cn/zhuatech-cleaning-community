package cn.zhuatech.cleaning;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 客户的预约变更回执。仅运营代办时产生，每次业务落单与收件记录共用一个事务。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 */
@Service
class CustomerNotices {
    private final CleaningStore store;
    CustomerNotices(CleaningStore store) { this.store=store; }

    static void publish(CleaningStore store,Identity.Actor actor,Map<String,Object> order,String action,
                        int version,Object start,Object end,Long before,Long after) {
        if(!Set.of("ADMIN","DISPATCH").contains(actor.role()) || !Set.of("CANCEL","RESCHEDULE","EXTRAS_CHANGE","ONSITE_DECLINE").contains(action)) return;
        boolean hasNewSchedule=!Set.of("CANCEL","ONSITE_DECLINE").contains(action);
        store.update("""
                INSERT INTO customer_booking_notice(id,recipient_id,order_id,order_version,kind,snapshot_start,snapshot_end,
                  new_start,new_end,before_amount,after_amount,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                """,Rules.id(),order.get("customer_id"),order.get("id"),version,action,order.get("start_at"),order.get("end_at"),
                hasNewSchedule?start:null,hasNewSchedule?end:null,before,after,store.now());
    }

    public long unread(Identity.Actor actor) {
        Rules.role(actor,"CUSTOMER");
        return store.count("SELECT COUNT(*) FROM customer_booking_notice WHERE recipient_id=? AND seen_at IS NULL",actor.id());
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> list(Identity.Actor actor,String filter,int page) {
        Rules.role(actor,"CUSTOMER");
        Rules.require(Set.of("ALL","UNREAD").contains(filter) && page>=1 && page<=5000,"提醒筛选或页码无效");
        String source=" FROM customer_booking_notice n JOIN cleaning_order o ON o.id=n.order_id AND o.customer_id=n.recipient_id WHERE n.recipient_id=?"
                +("UNREAD".equals(filter)?" AND n.seen_at IS NULL":"");
        var rows=store.rows("SELECT n.id,n.kind,n.snapshot_start,n.snapshot_end,n.new_start,n.new_end,n.before_amount,n.after_amount,"
                +"n.created_at,n.seen_at,o.order_no,o.id AS accessible_order"+source
                +" ORDER BY n.created_at DESC,n.order_version DESC,n.id DESC LIMIT 20 OFFSET ?",actor.id(),(page-1)*20);
        return Map.of("rows",rows,"total",store.count("SELECT COUNT(*)"+source,actor.id()),"pageSize",20);
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> mark(Identity.Actor actor,String key,WorkerNotices.Mark input) {
        Rules.role(actor,"CUSTOMER");
        Rules.require(input!=null && input.ids()!=null && !input.ids().isEmpty() && input.ids().size()<=20,"请选择1至20条提醒");
        var ids=input.ids();
        Rules.require(ids.stream().allMatch(id->id!=null && id.length()==36) && new HashSet<>(ids).size()==ids.size(),"提醒编号无效或重复");
        return store.once(actor,key,"MARK_CUSTOMER_NOTICE",input,()->{
            int marked=0;
            for(String id:ids) {
                store.one("SELECT id FROM customer_booking_notice WHERE id=? AND recipient_id=?",id,actor.id());
                marked+=store.update("UPDATE customer_booking_notice SET seen_at=? WHERE id=? AND recipient_id=? AND seen_at IS NULL",store.now(),id,actor.id());
            }
            return Map.of("marked",marked);
        });
    }
}
