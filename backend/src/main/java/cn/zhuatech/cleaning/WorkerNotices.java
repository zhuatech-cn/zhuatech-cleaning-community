package cn.zhuatech.cleaning;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 随派工事务写入上一经办人的变更回执；回执本身不提供对原客户资料的访问权限。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/ */
@Service
class WorkerNotices {
    private final CleaningStore store;
    WorkerNotices(CleaningStore store) { this.store=store; }
    record Mark(List<String> ids) { }

    /** 同一版本的收件人唯一，单单、周期改派及缺岗交接共用此入口。 */
    static void dispatch(CleaningStore store,Map<String,Object> order,String action,Object nextWorker,int version) {
        Object previous=order.get("worker_id");
        if ("ASSIGN".equals(action)) {
            add(store,order,nextWorker,version,"ASSIGNED",order.get("end_at"));
            if(previous!=null) add(store,order,previous,version,"REASSIGNED",order.get("end_at"));
        } else if (previous!=null && Set.of("CANCEL","UNASSIGN","RESCHEDULE","REWORK").contains(action)) {
            add(store,order,previous,version,action,order.get("end_at"));
        }
    }

    static void add(CleaningStore store,Map<String,Object> order,Object recipient,int version,String kind,Object end) {
        if(recipient==null) return;
        store.update("INSERT INTO worker_notice(id,recipient_id,order_id,order_version,kind,snapshot_start,snapshot_end,created_at)"
                +" VALUES (?,?,?,?,?,?,?,?)",Rules.id(),recipient,order.get("id"),version,kind,order.get("start_at"),end,store.now());
    }

    public long unread(Identity.Actor actor) {
        Rules.role(actor,"WORKER");
        return store.count("SELECT COUNT(*) FROM worker_notice WHERE recipient_id=? AND seen_at IS NULL",actor.id());
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> list(Identity.Actor actor,String filter,int page) {
        Rules.role(actor,"WORKER");
        Rules.require("UNREAD".equals(filter) || "ALL".equals(filter),"变更筛选无效");
        Rules.require(page>=1 && page<=5000,"页码无效");
        String source=" FROM worker_notice n JOIN cleaning_order o ON o.id=n.order_id WHERE n.recipient_id=?"
                +("UNREAD".equals(filter)?" AND n.seen_at IS NULL":"");
        long total=store.count("SELECT COUNT(*)"+source,actor.id());
        var rows=store.rows("SELECT n.id,n.kind,n.snapshot_start,n.snapshot_end,n.created_at,n.seen_at,o.order_no,"
                +"CASE WHEN o.worker_id=n.recipient_id AND o.state IN ('ASSIGNED','ACCEPTED','ARRIVED','WORKING','REVIEW','DONE') THEN o.id END AS accessible_order"
                +source+" ORDER BY n.created_at DESC,n.order_version DESC,n.id DESC LIMIT 20 OFFSET ?",actor.id(),(page-1)*20);
        return Map.of("rows",rows,"total",total,"pageSize",20);
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> mark(Identity.Actor actor,String key,Mark command) {
        Rules.role(actor,"WORKER");
        Rules.require(command!=null && command.ids()!=null && !command.ids().isEmpty() && command.ids().size()<=20,"请选择1至20条变更");
        var ids=command.ids();
        Rules.require(ids.stream().allMatch(id->id!=null && id.length()==36) && new HashSet<>(ids).size()==ids.size(),"变更编号无效或重复");
        return store.once(actor,key,"MARK_WORKER_NOTICE",command,()->{
            int marked=0;
            for(String id:ids) {
                store.one("SELECT id FROM worker_notice WHERE id=? AND recipient_id=?",id,actor.id());
                marked+=store.update("UPDATE worker_notice SET seen_at=? WHERE id=? AND recipient_id=? AND seen_at IS NULL",store.now(),id,actor.id());
            }
            return Map.of("marked",marked);
        });
    }
}
