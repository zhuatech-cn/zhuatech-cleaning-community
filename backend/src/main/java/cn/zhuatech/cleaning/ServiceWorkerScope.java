package cn.zhuatech.cleaning;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 专项保洁的可派人员范围。工作类型、排班、区域、占用须同时满足，不以资格名单代替排班。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 */
@Service
class ServiceWorkerScope {
    private final CleaningStore store;
    record Edit(Integer version,Boolean restricted,List<String> workerIds,String reason) { }
    ServiceWorkerScope(CleaningStore store) { this.store=store; }

    // 两处仅替换固定的绑定参数或订单别名；不接受外部 SQL 标识符。
    private static final String MATCH="""
            EXISTS (SELECT 1 FROM service_catalog cfg WHERE cfg.id=%s AND (cfg.restricted_workers=0 OR EXISTS
            (SELECT 1 FROM service_worker_scope sw WHERE sw.service_id=cfg.id AND sw.scope_version=cfg.scope_version
            AND sw.worker_id=a.id)))
            """;
    static final String FOR_ORDER=MATCH.formatted("o.service_id");
    static final String FOR_SERVICE=MATCH.formatted("?");

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> read(Identity.Actor actor,String id) {
        Rules.role(actor,"ADMIN","DISPATCH");
        var cfg=store.one("SELECT scope_version,restricted_workers FROM service_catalog WHERE id=?",id);
        int version=CleaningStore.number(cfg,"scope_version");
        var workers=store.rows("SELECT a.id,a.display_name,a.active FROM service_worker_scope s JOIN account a ON a.id=s.worker_id"
                +" WHERE s.service_id=? AND s.scope_version=? ORDER BY a.display_name,a.id",id,version);
        return Map.of("version",version,"restricted",CleaningStore.number(cfg,"restricted_workers")==1,
                "workers",workers,"workerIds",workers.stream().map(r->CleaningStore.str(r,"id")).toList());
    }

    private List<String> workerIds(String id,int version) {
        return store.rows("SELECT worker_id FROM service_worker_scope WHERE service_id=? AND scope_version=? ORDER BY worker_id",
                id,version).stream().map(r->CleaningStore.str(r,"worker_id")).toList();
    }

    /** 在同一写锁内复查现有任务；不撤销已经安排的保洁员、不改变服务报价。 */
    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> save(Identity.Actor actor,String id,String key,Edit edit) {
        Rules.role(actor,"ADMIN");
        return store.once(actor,key,"WORKER_SCOPE:"+id,edit,()->{
            var cfg=store.one("SELECT scope_version,restricted_workers FROM service_catalog WHERE id=?",id);
            int version=CleaningStore.number(cfg,"scope_version");
            Rules.conflict(edit.version()!=null && version==edit.version(),"接单范围已更新，请刷新");
            Rules.require(edit.restricted()!=null && edit.workerIds()!=null && edit.workerIds().size()<=300,
                    "请指定接单范围；单项服务最多选择 300 人");
            var selected=new HashSet<>(edit.workerIds());
            Rules.require(selected.size()==edit.workerIds().size() && selected.stream().noneMatch(Objects::isNull)
                    && selected.stream().allMatch(s->s.length()==36),"人员列表无效或重复");
            boolean limited=edit.restricted();
            Rules.require(limited || selected.isEmpty(),"不限人员时无需提交名单");
            String reason=Rules.required(edit.reason(),200,"调整原因");
            if (!selected.isEmpty()) {
                String values=String.join(",",Collections.nCopies(selected.size(),"?"));
                Rules.require(store.count("SELECT COUNT(*) FROM account WHERE active=1 AND role_code='WORKER' AND id IN ("+values+")",
                        selected.toArray())==selected.size(),"只能选择启用的保洁员");
            }
            if (limited) {
                var occupied=store.rows("SELECT DISTINCT worker_id FROM cleaning_order WHERE service_id=? AND worker_id IS NOT NULL"
                        +" AND state IN ('ASSIGNED','ACCEPTED','ARRIVED','WORKING')",id);
                Rules.conflict(occupied.stream().allMatch(r->selected.contains(r.get("worker_id"))),"已有未完成派工不在新名单，请先改派或完成服务");
            }
            boolean previous=CleaningStore.number(cfg,"restricted_workers")==1;
            Rules.conflict(limited!=previous || !selected.equals(new HashSet<>(workerIds(id,version))),"接单范围没有变化");
            for(String worker:selected) store.update("INSERT INTO service_worker_scope(service_id,scope_version,worker_id) VALUES (?,?,?)",
                    id,version+1,worker);
            store.update("UPDATE service_catalog SET restricted_workers=?,scope_version=? WHERE id=?",limited?1:0,version+1,id);
            store.audit(actor,"SERVICE_WORKER_SCOPE",id,"版本 "+version+" → "+(version+1)+"；"+(previous?"指定人员":"不限人员")
                    +" → "+(limited?"指定 "+selected.size()+" 人":"不限人员")+"；"+reason);
            return Map.of("id",id,"version",version+1);
        });
    }
}
