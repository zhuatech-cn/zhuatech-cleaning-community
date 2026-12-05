package cn.zhuatech.cleaning;

import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * 以本次开工记录标识履约轮次。按订单快照校验，不因当前服务目录改价或停用而改变清单。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 */
@Service
class VisitChecklist {
    private final CleaningStore store;
    private final JsonMapper json;
    record Checks(List<String> basic,List<String> extras) { }

    VisitChecklist(CleaningStore store,JsonMapper json) {
        this.store=store;
        this.json=json;
    }

    /** 部分保存与提交验收沿用相同白名单；提交验收额外要求全部完成。 */
    String save(Identity.Actor actor,Map<String,Object> order,List<String> extras,List<String> selected,
                List<String> selectedExtras,boolean complete) {
        String id=CleaningStore.str(order,"id");
        List<String> basic=Arrays.asList(CleaningStore.str(order,"checklist").split("\\n"));
        Checks checks=new Checks(validate(basic,selected,complete,"基础服务"),validate(extras,
                selectedExtras==null?List.of():selectedExtras,complete,"加购服务"));
        if (!complete) {
            var old=latest(id);
            Checks previous=old.isEmpty()?new Checks(List.of(),List.of()):(Checks)old.get("checks");
            Rules.conflict(!previous.equals(checks),"服务清单勾选没有变化");
        }
        long round=CleaningStore.amount(store.one("SELECT MAX(id) AS round_id FROM order_event WHERE order_id=? AND action_code='START'",id),"round_id");
        store.update("INSERT INTO visit_checkpoint(order_id,start_event_id,order_version,checked_json,actor_id,saved_at) VALUES (?,?,?,?,?,?)",
                id,round,CleaningStore.number(order,"version")+1,json.writeValueAsString(checks),actor.id(),store.now());
        return "基础服务 "+checks.basic().size()+"/"+basic.size()+" 项；加购 "+checks.extras().size()+"/"+extras.size()+" 项";
    }

    private static List<String> validate(List<String> allowed,List<String> values,boolean complete,String label) {
        Rules.require(values!=null && values.size()<=allowed.size() && values.stream().noneMatch(java.util.Objects::isNull)
                        && (!complete || values.size()==allowed.size()),
                "请核对"+label+"勾选数量");
        var picked=new HashSet<>(values);
        Rules.require(picked.size()==values.size() && allowed.containsAll(picked),"含重复或非本单的"+label+"项");
        return allowed.stream().filter(picked::contains).sorted().toList();
    }

    Map<String,Object> latest(String id) {
        var rows=store.rows("""
                SELECT checked_json,saved_at FROM visit_checkpoint WHERE order_id=? AND start_event_id=(
                SELECT MAX(id) FROM order_event WHERE order_id=? AND action_code='START')
                ORDER BY order_version DESC LIMIT 1
                """,id,id);
        if(rows.isEmpty()) return Map.of();
        var row=rows.getFirst();
        return Map.of("checks",json.readValue(CleaningStore.str(row,"checked_json"),Checks.class),"savedAt",row.get("saved_at"));
    }
}
