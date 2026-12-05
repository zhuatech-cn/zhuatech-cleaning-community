package cn.zhuatech.cleaning;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static cn.zhuatech.cleaning.CleaningStore.number;
import static cn.zhuatech.cleaning.CleaningStore.str;

/**
 * 临时缺岗：在一个事务里交接全部受影响的原预约，再占用原人员的不可派时段。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 */
@Service
class ShiftCoverService {
    private static final String STALE="班次或任务已变化，请重新核对";
    private final CleaningStore store;
    private final FulfillmentService fulfillment;
    private final DirectoryService directory;

    ShiftCoverService(CleaningStore store,FulfillmentService fulfillment,DirectoryService directory) {
        this.store=store;
        this.fulfillment=fulfillment;
        this.directory=directory;
    }

    record Task(String id,String orderNo,String service,String start,String end,String state,int version,
                String result,List<Map<String,Object>> candidates) { }
    record Plan(int version,List<Task> tasks) { }
    record Choice(String id,Integer version,String workerId) { }
    record Command(Integer version,String start,String end,String reason,List<Choice> choices) { }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Plan preview(Identity.Actor actor,String id,String start,String end) {
        Rules.role(actor,"ADMIN","DISPATCH");
        var shift=store.one("SELECT * FROM worker_shift WHERE id=?",id);
        Rules.conflict(number(shift,"active")==1,"班次已取消");
        var until=Rules.slot(end);
        Rules.require(until.isAfter(Rules.slot(start)) && start.compareTo(str(shift,"start_at"))>=0
                && end.compareTo(str(shift,"end_at"))<=0,"请选择班次内的有效时段");
        String now=Instant.ofEpochMilli(store.now()).atZone(Rules.ZONE).format(Rules.SLOT);
        Rules.conflict(end.compareTo(now)>0,"停派时段已结束");
        Rules.conflict(store.count("SELECT COUNT(*) FROM shift_block WHERE shift_id=? AND active=1 AND start_at<? AND end_at>?",
                id,end,start)==0,"与已有停派重叠，请调整时段");
        var rows=store.rows("""
                SELECT id,order_no,service_title,start_at,end_at,state,version FROM cleaning_order
                WHERE worker_id=? AND start_at<? AND end_at>? AND state IN ('ASSIGNED','ACCEPTED','ARRIVED','WORKING')
                ORDER BY start_at,id
                """,shift.get("worker_id"),end,start);
        var tasks=new ArrayList<Task>();
        for(var row:rows) {
            String state=str(row,"state"),order=str(row,"id");
            String result=List.of("ARRIVED","WORKING").contains(state)?"ON_SITE":str(row,"end_at").compareTo(now)<=0?"EXPIRED":"READY";
            var candidates="READY".equals(result)?fulfillment.suggestedWorkers(actor,order):List.<Map<String,Object>>of();
            tasks.add(new Task(order,str(row,"order_no"),str(row,"service_title"),str(row,"start_at"),str(row,"end_at"),state,
                    number(row,"version"),"READY".equals(result)&&candidates.isEmpty()?"NO_COVER":result,candidates));
        }
        return new Plan(number(shift,"version"),tasks);
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> confirm(Identity.Actor actor,String key,String id,Command cmd) {
        Rules.role(actor,"ADMIN","DISPATCH");
        String reason=Rules.required(cmd.reason(),300,"内部交接说明");
        Rules.require(cmd.choices()!=null && !cmd.choices().isEmpty(),"请逐单选择替班人员");
        return store.once(actor,key,"SHIFT_COVER:"+id,cmd,()->{
            var plan=preview(actor,id,cmd.start(),cmd.end());
            Rules.conflict(cmd.version()!=null && cmd.version()==plan.version() && cmd.choices().size()==plan.tasks().size(),STALE);
            var chosen=new HashMap<String,Choice>();
            for(var choice:cmd.choices()) {
                Rules.require(choice!=null && choice.id()!=null && choice.version()!=null && choice.workerId()!=null
                        && chosen.putIfAbsent(choice.id(),choice)==null,"替班选择无效或重复");
            }
            for(var task:plan.tasks()) {
                var c=chosen.get(task.id());
                Rules.conflict(c!=null && c.version()==task.version() && "READY".equals(task.result())
                        && task.candidates().stream().anyMatch(w->c.workerId().equals(w.get("id"))),STALE);
                fulfillment.apply(actor,task.id(),new FulfillmentService.Change("ASSIGN",task.version(),c.workerId(),
                        null,"班次替班",null,null,null,null,null,null,null));
            }
            var block=directory.applyBlock(actor,id,new DirectoryService.BlockInput(plan.version(),cmd.start(),cmd.end(),"UNAVAILABLE"));
            store.audit(actor,"SHIFT_COVER",id,cmd.start()+" 至 "+cmd.end()+"；交接 "+chosen.size()+" 单；停派编号："+block.get("id")+"；"+reason);
            return Map.of("changed",chosen.size(),"blockId",block.get("id"));
        });
    }
}
