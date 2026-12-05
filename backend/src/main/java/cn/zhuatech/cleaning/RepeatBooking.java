package cn.zhuatech.cleaning;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 从本人已验收单生成只读预约草稿；快照用于提示差异，不能成为新报价或派工依据。
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 */
@Service
class RepeatBooking {
    private final BookingService bookings;
    private final CleaningStore store;
    RepeatBooking(BookingService bookings,CleaningStore store) {
        this.bookings=bookings;
        this.store=store;
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> prepare(Identity.Actor actor,String id) {
        var source=bookings.repeatSource(actor,id);
        var notes=new ArrayList<String>();
        AddressSelection address=address(source,notes);
        var rows=store.rows("""
                SELECT l.title,l.item_type,l.item_id,l.quantity,l.unit_cent,l.unit_min,
                CASE WHEN l.item_type='SERVICE' THEN s.price_cent ELSE e.price_cent END AS price_now,
                CASE WHEN l.item_type='SERVICE' THEN s.duration_min ELSE e.duration_min END AS duration_now,
                CASE WHEN l.item_type='SERVICE' THEN s.active ELSE e.active END AS enabled,e.max_qty
                FROM order_line l LEFT JOIN service_catalog s ON l.item_type='SERVICE' AND s.id=l.item_id
                LEFT JOIN service_extra e ON l.item_type='EXTRA' AND e.id=l.item_id AND e.service_id=?
                WHERE l.order_id=? ORDER BY l.item_type DESC,l.id
                """,source.get("service_id"),id);
        String service="";
        var quantities=new LinkedHashMap<String,Integer>();
        for(var row:rows) {
            boolean base="SERVICE".equals(row.get("item_type"));
            String title=CleaningStore.str(row,"title");
            if (row.get("enabled")==null || CleaningStore.number(row,"enabled")!=1) {
                notes.add(title+"已停用，请重新选择"+(base?"服务。":"加购。"));
                continue;
            }
            if(base) service=CleaningStore.str(row,"item_id");
            else if (CleaningStore.number(row,"quantity")>CleaningStore.number(row,"max_qty")) {
                notes.add(title+"限购数量已调整，请重新选择数量。");
                continue;
            } else quantities.put(CleaningStore.str(row,"item_id"),CleaningStore.number(row,"quantity"));
            if (CleaningStore.amount(row,"unit_cent")!=CleaningStore.amount(row,"price_now") ||
                    CleaningStore.number(row,"unit_min")!=CleaningStore.number(row,"duration_now")) {
                notes.add(title+"的单价或服务时长与原单不同，请核对新报价。");
            }
        }
        return Map.of("sourceId",id,"orderNo",source.get("order_no"),"customerId",source.get("customer_id"),
                "addressId",address.id(),"addressVersion",address.version(),"serviceId",service,
                "quantities",service.isEmpty()?Map.of():quantities,"notes",notes,
                "previousWorkerName",bookings.availablePreviousWorker(source).getOrDefault("display_name",""));
    }

    private record AddressSelection(String id,int version) { }

    private AddressSelection address(Map<String,Object> source,List<String> notes) {
        if(source.get("booking_address_id")!=null) {
            var rows=store.rows("""
                    SELECT d.* FROM customer_address d JOIN service_area a ON a.id=d.area_id AND a.active=1
                    WHERE d.id=? AND d.customer_id=? AND d.active=1
                    """,source.get("booking_address_id"),source.get("customer_id"));
            if (!rows.isEmpty() && List.of("area_id","address_text","phone","contact_name","entry_mode","pet_notice").stream()
                    .allMatch(k->Objects.equals(source.get(k),rows.getFirst().get(k)))) {
                return new AddressSelection(CleaningStore.str(rows.getFirst(),"id"),CleaningStore.number(rows.getFirst(),"version"));
            }
        }
        notes.add("原地址未关联或地址资料已变化，请从当前地址簿重新选择。");
        return new AddressSelection("",-1);
    }
}
