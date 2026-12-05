package cn.zhuatech.cleaning;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 使用真实 HTTP、会话、事务和 Flyway 数据库验证各角色业务链。
 *
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 * @since 2026-11-29
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${CLEANING_TEST_DB:jdbc:h2:mem:cleaning-tests;MODE=MySQL;DATABASE_TO_LOWER=TRUE}",
        "spring.datasource.username=${CLEANING_TEST_DB_USER:sa}",
        "spring.datasource.password=${CLEANING_TEST_DB_PASSWORD:}",
        "cleaning.local-database-allowed=true",
        "cleaning.admin-password=Testing-Admin-Long1!"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CleaningHttpTest {
    /** 仅替换履约窗口的时间：登录、幂等和审计仍使用真实服务端时钟。 */
    @org.springframework.boot.test.context.TestConfiguration
    static class FixtureConfig {
        @org.springframework.context.annotation.Bean
        @org.springframework.context.annotation.Primary
        FixtureWindow fixtureWindow(java.time.Clock clock) { return new FixtureWindow(clock); }
    }
    static class FixtureWindow extends FieldVisitWindow {
        private volatile java.time.LocalDateTime at;
        FixtureWindow(java.time.Clock clock) { super(clock,30); }
        @Override java.time.LocalDateTime now() { return at == null ? super.now() : at; }
    }
    @Autowired private FixtureWindow fixtureWindow;
    private static final String PASSWORD = "Testing-Account-Long2!";
    private final HttpClient http = HttpClient.newHttpClient();
    @LocalServerPort
    private int port;
    @Autowired
    private JsonMapper json;
    @Autowired
    private JdbcTemplate db;
    private String admin;
    private String customer;
    private String other;
    private String worker;
    private String finance;
    private String customerId;
    private String otherId;
    private String workerId;
    private String area;
    private String address;
    private String otherAddress;
    private String service;
    private String extra;

    @BeforeAll
    void setup() throws Exception {
        admin = login("admin", "Testing-Admin-Long1!");
        customerId = createAccount("customer", "CUSTOMER");
        otherId = createAccount("other", "CUSTOMER");
        workerId = createAccount("worker", "WORKER");
        createAccount("finance", "FINANCE");
        customer = login("customer", PASSWORD);
        other = login("other", PASSWORD);
        worker = login("worker", PASSWORD);
        finance = login("finance", PASSWORD);
        area = id(post(admin, "/areas", Map.of("title", "浦东", "active", true), 200));
        address = id(post(customer, "/addresses", addressInput(customerId, "东路 1 号"), 200));
        otherAddress = id(post(other, "/addresses", addressInput(otherId, "东路 2 号"), 200));
        service = id(post(admin, "/services", serviceInput("日常保洁", 12_800, 0), 200));
        extra = id(post(admin, "/extras", Map.of("serviceId", service, "title", "擦窗", "priceCent", 3_000,
                "durationMin", 25, "maxQty", 2, "version", 0, "active", true), 200));
    }

    @Test
    void fullChainPreservesPricesAndReceiptsAcrossRoles() throws Exception {
        String day = day(10);
        shift(day);
        var quote = quote(customer, service, extras(2));
        assertEquals(18_800, quote.path("amountCent").asLong());
        assertEquals(170, quote.path("durationMin").asInt());
        var input = booking(customerId, address, service, extras(2), quote, day + "T09:00", 1);
        String key = UUID.randomUUID().toString();
        var first = request(customer, "/orders", input, key, 200);
        assertEquals(first, request(customer, "/orders", input, key, 200));
        input.put("note", "different");
        request(customer, "/orders", input, key, 409);
        String id = first.path("ids").get(0).asText();
        get(other, "/orders/" + id, 404);
        get(worker, "/orders/" + id, 404);
        get(finance, "/orders/" + id, 404);
        assertEquals(workerId, get(admin, "/orders/" + id + "/workers", 200).get(0).path("id").asText());
        act(admin, id, "ASSIGN", 0, Map.of("workerId", workerId), 200);
        act(worker, id, "ACCEPT", 0, Map.of(), 409);
        act(worker, id, "ACCEPT", 1, Map.of(), 200);
        assertFalse(get(worker, "/orders?day=" + day, 200).path("rows").get(0).has("amount_cent"));
        assertFalse(get(worker, "/orders/" + id, 200).path("order").has("amount_cent"));
        act(customer, id, "ARRIVE", 2, Map.of(), 403);
        atStart(worker, id, "ARRIVE", 2, Map.of(), 200);
        atStart(worker, id, "START", 3, Map.of(), 200);
        act(worker, id, "COMPLETE", 4, Map.of("checkedItems", List.of("地面"), "reason", "完成"), 400);
        act(worker, id, "COMPLETE", 4, Map.of("checkedItems", List.of("地面", "台面"), "reason", "全部完成"), 400);
        var workerDetail = get(worker, "/orders/" + id, 200);
        var addon = workerDetail.path("lines").get(1);
        assertEquals("EXTRA", addon.path("item_type").asText());
        assertEquals(2, addon.path("quantity").asInt());
        assertFalse(addon.has("unit_cent"));
        String addonLineId = addon.path("id").asText();
        act(worker, id, "COMPLETE", 4, Map.of("checkedItems", List.of("地面", "台面"), "reason", "全部完成",
                "checkedExtraIds", List.of(UUID.randomUUID().toString())), 400);
        act(worker, id, "COMPLETE", 4, Map.of("checkedItems", List.of("地面", "台面"), "reason", "全部完成",
                "checkedExtraIds", List.of(addonLineId)), 200);
        act(admin, id, "CONFIRM", 5, Map.of(), 400);
        String ledger = "/orders?day=" + day + "&payment=";
        assertEquals(0, get(finance, ledger + "UNPAID", 200).path("total").asInt());
        act(customer, id, "CONFIRM", 5, Map.of(), 200);
        assertEquals(id, get(finance, ledger + "UNPAID", 200).path("rows").get(0).path("id").asText());
        get(worker, ledger + "PARTIAL", 403);
        get(customer, ledger + "PAID", 403);
        get(finance, ledger + "UNKNOWN", 400);
        act(finance, id, "RECEIPT", 6, Map.of("amountCent", 19_000, "channel", "BANK", "reference", "REF-100"), 400);
        act(finance, id, "RECEIPT", 6, Map.of("amountCent", 10_000, "channel", "BANK", "reference", "REF-100"), 200);
        assertEquals(1, get(finance, ledger + "PARTIAL", 200).path("total").asInt());
        assertEquals(0, get(finance, ledger + "UNPAID", 200).path("total").asInt());
        act(finance, id, "RECEIPT", 7, Map.of("amountCent", 8_800, "channel", "BANK", "reference", "REF-100"), 409);
        act(finance, id, "RECEIPT", 7, Map.of("amountCent", 8_800, "channel", "BANK", "reference", "REF-101"), 200);
        assertEquals(1, get(finance, ledger + "PAID", 200).path("total").asInt());
        var detail = get(customer, "/orders/" + id, 200);
        assertEquals(18_800, detail.path("order").path("paid_cent").asLong());
        assertEquals(2, detail.path("receipts").size());
        assertEquals(2, detail.path("lines").size());
        assertEquals(9, detail.path("events").size());
        assertEquals(0, get(finance, "/summary?from=" + day + "&to=" + day, 200).get(0).path("balance_cent").asLong());
        String receipt = detail.path("receipts").get(0).path("id").asText();
        long receiptAmount = detail.path("receipts").get(0).path("amount_cent").asLong();
        var voidInput = Map.<String, Object>of("receiptId", receipt, "reason", "凭证误登记");
        act(customer, id, "VOID_RECEIPT", 8, voidInput, 403);
        act(finance, id, "VOID_RECEIPT", 8, voidInput, 200);
        assertEquals(1, get(finance, ledger + "PARTIAL", 200).path("total").asInt());
        assertEquals(0, get(finance, ledger + "PAID", 200).path("total").asInt());
        act(finance, id, "VOID_RECEIPT", 9, voidInput, 409);
        var corrected = get(finance, "/orders/" + id, 200);
        assertEquals(18_800 - receiptAmount, corrected.path("order").path("paid_cent").asLong());
        assertEquals(2, corrected.path("receipts").size());
        assertEquals("凭证误登记", corrected.path("receipts").get(0).path("void_reason").asText());
        String records = "/orders/" + id + "/records?";
        get(worker, records + "stream=receipts", 403);
        get(other, records + "stream=events", 404);
        int workerEvents = get(worker, records + "stream=events", 200).path("total").asInt();
        assertEquals(6, workerEvents);
        assertEquals(2, get(customer, records + "stream=receipts", 200).path("total").asInt());
        String reused = corrected.path("receipts").get(0).path("reference_no").asText();
        var replacement = Map.<String, Object>of("amountCent", receiptAmount - 100, "channel", "BANK", "reference", reused);
        act(finance, id, "RECEIPT", 9, replacement, 200);
        act(finance, id, "RECEIPT", 10, Map.of("amountCent", 100, "channel", "BANK", "reference", reused), 409);
        var reentered = get(finance, "/orders/" + id, 200);
        assertEquals(18_700, reentered.path("order").path("paid_cent").asLong());
        assertEquals(3, reentered.path("receipts").size());
        assertEquals(2, reentered.path("receipts").valueStream()
                .filter(row -> reused.equals(row.path("reference_no").asText())).count());
        assertEquals(1, reentered.path("receipts").valueStream()
                .filter(row -> reused.equals(row.path("reference_no").asText()) && row.path("voided_at").isNull()).count());
        assertEquals(1, reentered.path("receipts").valueStream()
                .filter(row -> reused.equals(row.path("reference_no").asText()) && !row.path("voided_at").isNull())
                .findFirst().orElseThrow().path("reference_in_use").asInt());
        assertFalse(get(customer, records + "stream=receipts", 200).path("rows").get(0).has("reference_in_use"));
    }

    @Test
    void inactiveAddressCannotBeBookedButPreservesExistingSnapshot() throws Exception {
        String saved = id(post(customer, "/addresses", addressInput(customerId, "独立地址 5 号"), 200));
        String existing = book(customer, customerId, saved, day(71) + "T09:00");
        String toggle = "/addresses/" + saved + "/active?active=";
        post(other, toggle + "false", Map.of(), 404);
        post(customer, toggle + "false", Map.of(), 200);
        String addresses = "/addresses?customerId=" + customerId;
        assertFalse(get(customer, addresses, 200).toString().contains(saved));
        assertTrue(get(customer, addresses + "&includeInactive=true", 200).toString().contains(saved));
        var q = quote(customer, service, List.of());
        post(customer, "/orders", booking(customerId, saved, service, List.of(), q, day(72) + "T09:00", 1), 404);
        assertEquals("独立地址 5 号", get(customer, "/orders/" + existing, 200).path("order").path("address_text").asText());
        post(customer, "/addresses/" + saved, addressInput(customerId, "独立地址 6 号"), 200);
        post(customer, toggle + "true", Map.of(), 200);
        String newest = book(customer, customerId, saved, day(72) + "T09:00");
        assertEquals("独立地址 6 号", get(customer, "/orders/" + newest, 200).path("order").path("address_text").asText());
        assertEquals("独立地址 5 号", get(customer, "/orders/" + existing, 200).path("order").path("address_text").asText());
    }

    @Test
    void expiredSlotRequiresRescheduleButCanFinishOngoingWork() throws Exception {
        String date = day(141);
        shift(date);
        String expired = book(customer, customerId, address, date + "T09:00");
        expireFixture(expired);
        assertTrue(get(admin, "/orders/" + expired, 200).path("order").path("slot_expired").asBoolean());
        assertTrue(get(admin, "/orders/" + expired + "/workers", 200).isEmpty());
        act(admin, expired, "ASSIGN", 0, Map.of("workerId", workerId), 409);
        act(admin, expired, "RESCHEDULE", 0, Map.of("start", date + "T09:00", "reason", "重新排班"), 200);
        act(admin, expired, "ASSIGN", 1, Map.of("workerId", workerId), 200);
        expireFixture(expired);
        act(worker, expired, "ACCEPT", 2, Map.of(), 409);
        act(admin, expired, "CANCEL", 2, Map.of("reason", "超时取消"), 200);
        String ongoing = book(customer, customerId, address, date + "T14:00");
        act(admin, ongoing, "ASSIGN", 0, Map.of("workerId", workerId), 200);
        act(worker, ongoing, "ACCEPT", 1, Map.of(), 200);
        atStart(worker, ongoing, "ARRIVE", 2, Map.of(), 200);
        atStart(worker, ongoing, "START", 3, Map.of(), 200);
        expireFixture(ongoing);
        act(worker, ongoing, "COMPLETE", 4, Map.of("checkedItems", List.of("地面", "台面"), "reason", "完成"), 200);
    }

    @Test
    void qualityFeedbackIsCustomerOwnedDueAwareAndSeparateFromFinance() throws Exception {
        String date=day(321);
        shift(date);
        String id=book(customer,customerId,address,date+"T09:00"), path="/orders/"+id, feed=path+"/feedback";
        Map<String,Object> text=Map.of("score",2,"comment","地毯边缘有遗漏");
        String dashboard="/dispatch-attention", queue="/service-feedback";
        int baseline=get(admin,dashboard,200).get("feedbackDue").asInt();
        post(customer,feed,text,409);
        act(admin,id,"ASSIGN",0,Map.of("workerId",workerId),200);
        act(worker,id,"ACCEPT",1,Map.of(),200);
        atStart(worker,id,"ARRIVE",2,Map.of(),200);
        atStart(worker,id,"START",3,Map.of(),200);
        act(worker,id,"COMPLETE",4,Map.of("checkedItems",List.of("地面","台面"),"reason","本次完成"),200);
        post(customer,feed,text,409);
        act(customer,id,"CONFIRM",5,Map.of(),200);
        for(String denied:List.of(admin,worker,finance)) post(denied,feed,text,403);
        post(other,feed,text,404);
        post(customer,feed,Map.of("score",6),400);
        post(customer,feed,Map.of("score",3,"comment"," "),400);
        String key=UUID.randomUUID().toString();
        assertEquals(request(customer,feed,text,key,200),request(customer,feed,text,key,200));
        post(customer,feed,text,409);
        assertEquals(baseline+1,get(admin,dashboard,200).get("feedbackDue").asInt());
        assertEquals(baseline+1,get(admin,queue+"?filter=DUE",200).get("total").asInt());
        assertFalse(get(worker,path,200).get("order").has("feedback"));
        assertFalse(get(finance,path,200).get("order").has("feedback"));
        for(String denied:List.of(customer,worker,finance)) {
            get(denied,queue,403);get(denied,feed+"/contacts",403);
            post(denied,feed+"/contact",Map.of("action","RETRY","version",0),403);
        }
        get(admin,queue+"?filter=UNKNOWN",400);get(admin,queue+"?page=0",400);
        String after=day(1)+"T12:00", secret="内部回访轮值交接";
        var retry=Map.<String,Object>of("action","RETRY","version",0,"nextAt",after,"note",secret);
        post(admin,feed+"/contact",Map.of("action","RETRY","version",0,"nextAt",day(-1)+"T12:00","note","日期错"),400);
        post(admin,feed+"/contact",retry,200);
        assertEquals(baseline,get(admin,dashboard,200).get("feedbackDue").asInt());
        assertTrue(get(admin,queue+"?filter=LATER",200).get("rows").valueStream().anyMatch(r->id.equals(id(r))));
        var view=get(customer,path,200);
        assertEquals("FOLLOW_UP",view.at("/order/feedback/follow_state").asText());
        assertFalse(view.toString().contains(secret));
        // 仅推进隔离库的到期边界，不依赖系统等待。
        db.update("UPDATE visit_feedback SET next_contact=? WHERE order_id=?",System.currentTimeMillis()-60000,id);
        assertEquals(baseline+1,get(admin,queue,200).get("total").asInt());
        post(admin,feed+"/contact",retry,409);
        post(admin,feed+"/contact",Map.of("version",1,"action","RESOLVE","note",secret,"reply"," "),400);
        post(admin,feed+"/contact",Map.of("version",1,"action","RESOLVE","note",secret,"reply","已与您确认整改结果"),200);
        assertEquals(baseline,get(admin,dashboard,200).get("feedbackDue").asInt());
        assertEquals("已与您确认整改结果",get(customer,path,200).at("/order/feedback/public_reply").asText());
        assertEquals(2,get(admin,feed+"/contacts",200).get("total").asInt());
        assertTrue(get(admin,queue+"?filter=CLOSED",200).get("rows").valueStream().anyMatch(r->id.equals(id(r))));
        post(admin,feed+"/contact",Map.of("version",2,"action","RESOLVE","note","重复","reply","重复"),409);
        var order=get(customer,path,200).get("order");
        assertEquals("DONE",order.get("state").asText());assertEquals(6,order.get("version").asInt());
        assertEquals(0,order.get("paid_cent").asInt());
        act(finance,id,"RECEIPT",6,Map.of("amountCent",12800,"channel","BANK","reference","回访后收款"),200);
    }

    @Test
    void positiveRatingDoesNotCreatePendingFollowup() throws Exception {
        String date=day(322);shift(date);
        String id=book(customer,customerId,address,date+"T09:00"), path="/orders/"+id;
        act(admin,id,"ASSIGN",0,Map.of("workerId",workerId),200);act(worker,id,"ACCEPT",1,Map.of(),200);
        atStart(worker,id,"ARRIVE",2,Map.of(),200);atStart(worker,id,"START",3,Map.of(),200);
        act(worker,id,"COMPLETE",4,Map.of("checkedItems",List.of("地面","台面"),"reason","完工"),200);
        act(admin,id,"CONFIRM",5,Map.of("reason","客户电话确认"),200);
        int start=get(admin,"/service-feedback",200).get("total").asInt();
        post(customer,path+"/feedback",Map.of("score",5),200);
        assertEquals("RECORDED",get(customer,path,200).at("/order/feedback/follow_state").asText());
        assertEquals(start,get(admin,"/service-feedback",200).get("total").asInt());
        post(admin,path+"/feedback/contact",Map.of("action","RESOLVE","version",0,"note","复核","reply","复核"),409);
    }

    @Test
    void amendedExtrasRepriceOnlyNewItemsPreserveOneVisitAndRequireReacceptance() throws Exception {
        String date=day(304);
        shift(date);
        String svc=id(post(admin,"/services",serviceInput("局部清洁",10000,0),200));
        var item=new LinkedHashMap<String,Object>(Map.of("title","灶台","serviceId",svc,"priceCent",2000,"durationMin",20,"maxQty",3,"active",true,"version",0));
        String a=id(post(admin,"/extras",item,200));
        item.put("title","窗台");String b=id(post(admin,"/extras",item,200));
        List<Map<String,Object>> oldExtras=List.of(Map.of("extraId",a,"quantity",1));
        var ids=post(customer,"/orders",booking(customerId,address,svc,oldExtras,quote(customer,svc,oldExtras),date+"T09:00",2),200).get("ids");
        String first=ids.get(0).asText(),next=ids.get(1).asText(), path="/orders/"+first, amend=path+"/extra-change";
        String originalLine=id(get(customer,path,200).get("lines").get(1));
        act(admin,first,"ASSIGN",0,Map.of("workerId",workerId),200);
        act(admin,first,"REMIND_ACCEPT",1,Map.of(),200);
        act(worker,first,"ACCEPT",2,Map.of(),200);
        post(admin,"/services/"+svc,serviceInput("局部清洁",18000,0),200);
        item.put("title","灶台"); item.put("priceCent",2800);
        post(admin,"/extras/"+a,item,200);
        var changes=new LinkedHashMap<String,Object>(Map.of("version",3,"extras",List.of(Map.of("extraId",a,"quantity",2),Map.of("extraId",b,"quantity",1))));
        get(other,amend,404);
        get(worker,amend,403);
        post(finance,amend+"/preview",changes,403);
        var proposal=post(customer,amend+"/preview",changes,200);
        assertEquals(16000,proposal.get("afterAmount").asInt());
        assertTrue(proposal.get("mustAccept").asBoolean());
        assertEquals(12000,get(customer,path,200).at("/order/amount_cent").asInt());
        changes.put("fingerprint",proposal.get("fingerprint").asText());changes.put("reason","本次追加窗台");
        item.put("title","窗台");item.put("priceCent",3000);post(admin,"/extras/"+b,item,200);
        post(customer,amend,changes,409);
        assertEquals(0,get(customer,amend+"s",200).get("total").asInt());
        var fresh=post(customer,amend+"/preview",changes,200);
        assertEquals(17000,fresh.get("afterAmount").asInt());
        assertEquals(date+"T12:00",fresh.get("afterEnd").asText());
        changes.put("fingerprint",fresh.get("fingerprint").asText());
        String key=UUID.randomUUID().toString();
        assertEquals(request(customer,amend,changes,key,200),request(customer,amend,changes,key,200));
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM worker_notice WHERE order_id=? AND recipient_id=? AND kind='EXTRAS_CHANGE' AND snapshot_end=?",
                Integer.class,first,workerId,fresh.get("afterEnd").asText()));
        var updated=get(customer,path,200);
        assertEquals("ASSIGNED",updated.at("/order/state").asText());
        assertEquals(workerId,updated.at("/order/worker_id").asText());
        assertEquals(0,updated.at("/order/paid_cent").asInt());
        assertTrue(updated.get("lines").valueStream().anyMatch(x->originalLine.equals(id(x)) && x.get("quantity").asInt()==2));
        var history=get(customer,amend+"s",200).get("rows");
        assertEquals(1,history.size());assertEquals(2,history.get(0).get("after").size());
        get(worker,amend+"s",403);get(other,amend+"s",404);
        assertEquals(12000,get(customer,"/orders/"+next,200).at("/order/amount_cent").asInt());
        act(admin,first,"REMIND_ACCEPT",4,Map.of(),200);
        atStart(worker,first,"ARRIVE",5,Map.of(),409);
        act(worker,first,"ACCEPT",5,Map.of(),200);
        atStart(worker,first,"ARRIVE",6,Map.of(),200);
        get(customer,amend,409);
        atStart(worker,first,"START",7,Map.of(),200);
        act(worker,first,"COMPLETE",8,Map.of("checkedItems",List.of("地面","台面"),"checkedExtraIds",List.of(originalLine),"reason","已做"),400);
        var nowLines=updated.get("lines").valueStream().filter(r->"EXTRA".equals(r.get("item_type").asText())).map(CleaningHttpTest::id).toList();
        act(worker,first,"COMPLETE",8,Map.of("checkedItems",List.of("地面","台面"),"checkedExtraIds",nowLines,"reason","已做"),200);
        act(customer,first,"REWORK",9,Map.of("reason","局部复检","start",day(307)+"T13:00"),200);
        get(customer,amend,409);
    }

    @Test
    void extrasExtensionRechecksCapacityAtConfirmAndCanReleaseUnusedTime() throws Exception {
        String date=day(305);
        shift(date);
        String first=book(customer,customerId,address,date+"T09:00");
        String amend="/orders/"+first+"/extra-change";
        act(admin,first,"ASSIGN",0,Map.of("workerId",workerId),200);
        var req=new LinkedHashMap<String,Object>(Map.of("version",1,"extras",extras(2),"reason","客户确认加擦窗"));
        var plan=post(admin,amend+"/preview",req,200);
        req.put("fingerprint",plan.get("fingerprint").asText());
        // 试算之后同一人接到相邻预约；不可把新工时压到另一客户的订单上。
        String otherOrder=book(other,otherId,otherAddress,date+"T11:15");
        act(admin,otherOrder,"ASSIGN",0,Map.of("workerId",workerId),200);
        post(admin,amend,req,409);
        assertEquals(date+"T11:00",get(customer,"/orders/"+first,200).at("/order/end_at").asText());
        act(admin,otherOrder,"UNASSIGN",1,Map.of("reason","调整人员"),200);
        // 同址占用由客户订单约束单独拦住，即便该单还没有派人。
        String same=book(customer,customerId,address,date+"T11:25");
        post(customer,amend,req,409);
        act(customer,same,"CANCEL",0,Map.of("reason","变更时间"),200);
        post(customer,amend,req,200);
        var remove=new LinkedHashMap<String,Object>(Map.of("version",2,"extras",List.of(),"reason","取消加购"));
        remove.put("fingerprint",post(customer,amend+"/preview",remove,200).get("fingerprint").asText());
        post(customer,amend,remove,200);
        var detail=get(customer,"/orders/"+first,200);
        assertEquals(1,detail.get("lines").size());
        assertEquals(12800,detail.at("/order/amount_cent").asInt());
        assertEquals(date+"T11:00",detail.at("/order/end_at").asText());
        assertEquals(2,get(customer,amend+"s",200).get("total").asInt());
    }

    @Test
    void retiredExtraMayBeReducedButNotIncreasedOrRestoredFromCatalog() throws Exception {
        String svc=id(post(admin,"/services",serviceInput("退市加购检验",8000,0),200));
        var sku=new LinkedHashMap<String,Object>(Map.of("serviceId",svc,"title","旧加购","priceCent",1100,"durationMin",10,"maxQty",4,"active",true,"version",0));
        String add=id(post(admin,"/extras",sku,200));
        List<Map<String,Object>> selected=List.of(Map.of("extraId",add,"quantity",2));
        String id=post(customer,"/orders",booking(customerId,address,svc,selected,quote(customer,svc,selected),day(309)+"T09:00",1),200)
                .at("/ids/0").asText(), amend="/orders/"+id+"/extra-change";
        sku.put("active",false);
        post(admin,"/extras/"+add,sku,200);
        var opts=get(customer,amend,200).at("/choices/0");
        assertEquals(2,opts.get("maxQty").asInt());
        assertFalse(opts.get("expandable").asBoolean());
        post(customer,amend+"/preview",Map.of("version",0,"extras",List.of(Map.of("extraId",add,"quantity",3))),400);
        post(customer,amend+"/preview",Map.of("version",0,"extras",selected),409);
        var remove=new LinkedHashMap<String,Object>(Map.of("version",0,"extras",List.of(),"reason","不再需要旧项目"));
        remove.put("fingerprint",post(customer,amend+"/preview",remove,200).get("fingerprint").asText());
        post(customer,amend,remove,200);
        assertTrue(get(customer,amend,200).get("choices").isEmpty());
        post(customer,amend+"/preview",Map.of("version",1,"extras",selected),400);
        assertEquals(2,get(customer,amend+"s",200).at("/rows/0/before/0/quantity").asInt());
        expireFixture(id);
        get(customer,amend,409);
    }

    @Test
    void specialistRosterControlsSlotsQueueCoverAndSeriesWithoutChangingQuote() throws Exception {
        String svc=id(post(admin,"/services",serviceInput("地毯深洗专项",36000,0),200));
        String qualified=createAccount("carpet-worker","WORKER");
        createAccount("carpet-dispatch","DISPATCH");
        String dispatcher=login("carpet-dispatch",PASSWORD);
        String scope="/services/"+svc+"/worker-scope", date=day(294), later=day(301);
        shift(date);
        shift(later);
        var edit=Map.<String,Object>of("version",0,"restricted",true,"workerIds",List.of(qualified),"reason","仅安排地毯清洗培训合格人员");
        var query=Map.<String,Object>of("customerId",customerId,"addressId",address,"serviceId",svc,"day",date);
        var price=quote(customer,svc,List.of());
        assertFalse(get(dispatcher,scope,200).get("restricted").asBoolean());
        assertFalse(post(customer,"/booking-slots",query,200).get("starts").isEmpty());
        for (String denied:List.of(finance,customer,worker)) get(denied,scope,403);
        post(dispatcher,scope,edit,403);
        post(admin,scope,Map.of("version",0,"restricted",true,"workerIds",List.of(customerId),"reason","误选客户"),400);
        post(admin,scope,Map.of("version",0,"restricted",true,"workerIds",List.of(qualified,qualified),"reason","重复人员"),400);
        String key=UUID.randomUUID().toString();
        assertEquals(request(admin,scope,edit,key,200),request(admin,scope,edit,key,200));
        post(admin,scope,edit,409);
        assertEquals(price.get("fingerprint"),quote(customer,svc,List.of()).get("fingerprint"));
        assertTrue(post(customer,"/booking-slots",query,200).get("starts").isEmpty());
        var body=booking(customerId,address,svc,List.of(),price,date+"T09:00",2);
        var seriesQuery=new LinkedHashMap<>(body);
        seriesQuery.remove("quoteFingerprint");
        var check=post(customer,"/booking-slots/series",seriesQuery,200);
        assertEquals("NO_CAPACITY",check.at("/visits/0/status").asText());
        var ids=post(customer,"/orders",body,200).get("ids");
        String first=ids.get(0).asText(), second=ids.get(1).asText(),order="/orders/"+first;
        assertTrue(get(admin,order+"/workers",200).isEmpty());
        String queue="/dispatch-queue?day="+date;
        assertEquals(0,get(dispatcher,queue,200).at("/rows/0/matched_count").asInt());
        assertEquals(1,get(dispatcher,queue,200).at("/rows/0/restricted_workers").asInt());
        act(admin,first,"ASSIGN",0,Map.of("workerId",workerId),409);
        String preview=order+"/series/preview?action=ASSIGN&workerId=";
        assertEquals("NOT_QUALIFIED",get(dispatcher,preview+workerId,200).get(0).get("result").asText());
        assertEquals("NO_SHIFT",get(dispatcher,preview+qualified,200).get(0).get("result").asText());
        String cover=id(post(admin,"/shifts",Map.of("workerId",qualified,"areaId",area,"start",date+"T08:00","end",date+"T18:00"),200));
        post(admin,"/shifts",Map.of("workerId",qualified,"areaId",area,"start",later+"T08:00","end",later+"T18:00"),200);
        assertTrue(get(customer,order+"/slots?day="+later,200).get("starts").size()>0);
        assertEquals(1,get(dispatcher,queue,200).at("/rows/0/matched_count").asInt());
        assertEquals(qualified,id(get(dispatcher,order+"/workers",200).get(0)));
        assertEquals("READY",get(dispatcher,preview+qualified,200).get(1).get("result").asText());
        var selected=List.of(Map.of("id",first,"version",0,"result","READY"),Map.of("id",second,"version",0,"result","READY"));
        post(dispatcher,order+"/series/change",Map.of("action","ASSIGN","workerId",qualified,"selected",selected),200);
        assertEquals(qualified,get(customer,"/orders/"+second,200).at("/order/worker_id").asText());
        assertTrue(get(admin,"/shifts/"+cover+"/cover-preview?start="+date+"T09:00&end="+date+"T11:00",200).toString().contains("NO_COVER"));
        post(admin,scope,Map.of("version",1,"restricted",true,"workerIds",List.of(),"reason","暂不接单"),409);
        assertEquals(1,get(admin,scope,200).get("version").asInt());
        for(String orderId:List.of(first,second)) act(admin,orderId,"UNASSIGN",1,Map.of("reason","重新安排"),200);
        post(admin,scope,Map.of("version",1,"restricted",true,"workerIds",List.of(),"reason","暂不接单"),200);
        assertTrue(get(admin,order+"/workers",200).isEmpty());
        post(admin,scope,Map.of("version",2,"restricted",false,"workerIds",List.of(),"reason","恢复全员接单"),200);
        assertEquals(2,get(admin,order+"/workers",200).size());
    }

    @Test
    void addressRevisionGuardsBothOpenEditorsAndBookingConfirmation() throws Exception {
        String saved=id(post(customer,"/addresses",addressInput(customerId,"松江 1 号"),200));
        String path="/addresses/"+saved, list="/addresses?customerId="+customerId;
        var draft=booking(customerId,saved,service,List.of(),quote(customer,service,List.of()),day(291)+"T09:00",2);
        draft.put("addressVersion",0);
        var first=new LinkedHashMap<>(addressInput(customerId,"松江 2 号"));
        first.put("version",0);
        post(customer,path,first,200);
        var conflicting=new LinkedHashMap<>(addressInput(customerId,"过时表单地址"));
        conflicting.put("version",0);
        post(admin,path,conflicting,409);
        long before=db.queryForObject("SELECT COUNT(*) FROM cleaning_order WHERE customer_id=?",Long.class,customerId);
        post(customer,"/orders",draft,409);
        assertEquals(before,db.queryForObject("SELECT COUNT(*) FROM cleaning_order WHERE customer_id=?",Long.class,customerId));
        var version=get(customer,list,200).valueStream().filter(r->saved.equals(id(r))).findFirst().orElseThrow();
        assertEquals(1,version.get("version").asInt());
        assertEquals("松江 2 号",version.get("address_text").asText());
        post(customer,path+"/active?active=false",Map.of(),200);
        post(customer,path+"/active?active=true",Map.of(),200);
        draft.put("addressVersion",1);
        post(customer,"/orders",draft,409);
        draft.put("addressVersion",3);
        var batch=post(customer,"/orders",draft,200);
        assertEquals(2,batch.get("ids").size());
        for (var booked:batch.get("ids")) {
            assertEquals("松江 2 号",get(customer,"/orders/"+booked.asText(),200).at("/order/address_text").asText());
        }
    }

    @Test
    void repeatVisitIsScopedAndRequotesWithoutCopyingDispatchOrMoney() throws Exception {
        String date=day(289);
        shift(date);
        String addr=id(post(customer,"/addresses",addressInput(customerId,"复约专用地址"),200));
        String svc=id(post(admin,"/services",serviceInput("复约清洁",9000,0),200));
        var item=new LinkedHashMap<String,Object>(Map.of("serviceId",svc,"title","家具","priceCent",2500,
                "durationMin",25,"maxQty",3,"version",0,"active",true));
        String add=id(post(admin,"/extras",item,200));
        List<Map<String,Object>> adds=List.of(Map.of("extraId",add,"quantity",2));
        var prevQuote=quote(customer,svc,adds);
        var body=booking(customerId,addr,svc,adds,prevQuote,date+"T09:00",1);
        String orig=post(customer,"/orders",body,200).at("/ids/0").asText(), path="/orders/"+orig, draft=path+"/rebook";
        get(customer,draft,409);
        act(admin,orig,"ASSIGN",0,Map.of("workerId",workerId),200);
        act(worker,orig,"ACCEPT",1,Map.of(),200);
        atStart(worker,orig,"ARRIVE",2,Map.of(),200);
        atStart(worker,orig,"START",3,Map.of(),200);
        String line=id(get(worker,path,200).get("lines").get(1));
        act(worker,orig,"COMPLETE",4,Map.of("checkedItems",List.of("地面","台面"),"checkedExtraIds",List.of(line),"reason","完工"),200);
        act(customer,orig,"CONFIRM",5,Map.of(),200);
        act(admin,orig,"RECEIPT",6,Map.of("amountCent",500,"channel","BANK","reference","复约流水"),200);
        get(other,draft,404);
        get(worker,draft,403);
        get(finance,draft,403);
        var original=get(admin,draft,200);
        assertEquals(addr,original.get("addressId").asText());
        assertEquals(2,original.get("quantities").get(add).asInt());
        assertTrue(original.get("notes").isEmpty());
        post(admin,"/services/"+svc,serviceInput("复约清洁",9900,0),200);
        item.put("maxQty",1);
        post(admin,"/extras/"+add,item,200);
        post(customer,"/addresses/"+addr,addressInput(customerId,"复约新地址"),200);
        var updated=get(customer,draft,200);
        assertTrue(updated.get("quantities").isEmpty());
        assertEquals("",updated.get("addressId").asText());
        assertEquals(3,updated.get("notes").size());
        body.put("start",day(290)+"T10:00");
        body.put("repeatSourceId",orig);
        body.put("extras",List.of());
        post(customer,"/orders",body,409);
        body.put("quoteFingerprint",quote(customer,svc,List.of()).get("fingerprint").asText());
        body.put("customerId",otherId);
        post(admin,"/orders",body,400);
        post(other,"/orders",body,404);
        body.put("customerId",customerId);
        String key=UUID.randomUUID().toString();
        var created=request(customer,"/orders",body,key,200);
        assertEquals(created,request(customer,"/orders",body,key,200));
        var fresh=get(customer,"/orders/"+created.at("/ids/0").asText(),200).get("order");
        assertEquals(orig,fresh.get("repeat_source_id").asText());
        assertEquals("PENDING",fresh.get("state").asText());
        assertEquals(9900,fresh.get("amount_cent").asInt());
        assertTrue(fresh.get("worker_id").isNull());
        assertEquals(0,fresh.get("paid_cent").asInt());
        assertEquals("复约新地址",fresh.get("address_text").asText());
        var old=get(customer,path,200).get("order");
        assertEquals("复约专用地址",old.get("address_text").asText());
        assertEquals(14000,old.get("amount_cent").asInt());
        assertEquals(500,old.get("paid_cent").asInt());
        var off=new LinkedHashMap<>(serviceInput("复约清洁",9900,1));
        off.put("active",false);
        post(admin,"/services/"+svc,off,200);
        var stopped=get(customer,draft,200);
        assertEquals("",stopped.get("serviceId").asText());
        assertTrue(stopped.get("quantities").isEmpty());
    }

    @Test
    void checkpointSurvivesReloadAndStartsFreshForRework() throws Exception {
        String date=day(287);
        shift(date);
        var booking=post(customer,"/orders",booking(customerId,address,service,extras(1),quote(customer,service,extras(1)),date+"T09:00",1),200);
        String id=booking.get("ids").get(0).asText(), path="/orders/"+id;
        String line=id(get(admin,path,200).get("lines").valueStream().filter(r->"EXTRA".equals(r.get("item_type").asText())).findFirst().orElseThrow());
        act(admin,id,"ASSIGN",0,Map.of("workerId",workerId),200);
        act(worker,id,"ACCEPT",1,Map.of(),200);
        atStart(worker,id,"ARRIVE",2,Map.of(),200);
        Map<String,Object> half=Map.of("checkedItems",List.of("地面"),"checkedExtraIds",List.of(line));
        act(worker,id,"SAVE_CHECKS",3,half,409);
        atStart(worker,id,"START",3,Map.of(),200);
        act(customer,id,"SAVE_CHECKS",4,half,403);
        act(admin,id,"SAVE_CHECKS",4,half,403);
        act(worker,id,"SAVE_CHECKS",4,Map.of("checkedItems",List.of("地面","地面")),400);
        act(worker,id,"SAVE_CHECKS",4,Map.of("checkedItems",List.of(),"checkedExtraIds",List.of("非本单")),400);
        act(worker,id,"SAVE_CHECKS",4,half,200);
        act(worker,id,"SAVE_CHECKS",4,half,409);
        act(worker,id,"SAVE_CHECKS",5,half,409);
        assertEquals("地面",get(worker,path,200).at("/order/checkpoint/checks/basic/0").asText());
        assertEquals(line,get(admin,path,200).at("/order/checkpoint/checks/extras/0").asText());
        assertFalse(get(customer,path,200).get("order").has("checkpoint"));
        assertFalse(get(customer,path+"/records?stream=events",200).toString().contains("SAVE_CHECKS"));
        get(other,path,404);
        act(worker,id,"COMPLETE",5,half,400);
        var full=Map.of("checkedItems",List.of("台面","地面"),"checkedExtraIds",List.of(line),"reason","已完成");
        act(worker,id,"COMPLETE",5,full,200);
        assertEquals(2,get(customer,path,200).at("/order/checkpoint/checks/basic").size());
        act(customer,id,"REWORK",6,Map.of("start",date+"T14:00","reason","玻璃重做"),200);
        act(admin,id,"ASSIGN",7,Map.of("workerId",workerId),200);
        act(worker,id,"ACCEPT",8,Map.of(),200);
        atStart(worker,id,"ARRIVE",9,Map.of(),200);
        atStart(worker,id,"START",10,Map.of(),200);
        assertFalse(get(worker,path,200).get("order").has("checkpoint"));
        act(worker,id,"SAVE_CHECKS",11,half,200);
        act(worker,id,"SAVE_CHECKS",12,Map.of("checkedItems",List.of()),200);
        assertEquals(0,get(worker,path,200).at("/order/checkpoint/checks/basic").size());
        act(worker,id,"COMPLETE",13,full,200);
        assertEquals(5,db.queryForObject("SELECT COUNT(*) FROM visit_checkpoint WHERE order_id=?",Integer.class,id));
    }

    @Test
    void attentionCategoriesTrackOpenWorkAndDisappearOnResolution() throws Exception {
        String path="/dispatch-attention", list="/dispatch-followup?stage=";
        for(String forbidden:List.of(customer,worker,finance)) {
            get(forbidden,path,403);
            get(forbidden,list+"OVERTIME",403);
        }
        get(admin,list+"STALLED&timing=SOON",400);
        String date=day(285);
        shift(date);
        String id=book(customer,customerId,address,date+"T09:00");
        act(admin,id,"ASSIGN",0,Map.of("workerId",workerId),200);
        act(worker,id,"ACCEPT",1,Map.of(),200);
        atStart(worker,id,"ARRIVE",2,Map.of(),200);
        var before=get(admin,path,200).get("counts");
        expireFixture(id);
        assertEquals(before.get("STALLED").asInt()+1,get(admin,path,200).at("/counts/STALLED").asInt());
        assertTrue(get(admin,list+"STALLED&day="+day(-1),200).get("rows").valueStream().anyMatch(r->id.equals(id(r))));
        assertEquals(0,get(admin,list+"STALLED&day="+date,200).get("total").asInt());
        act(worker,id,"REPORT_ACCESS",3,Map.of("reason","无法进入服务地址"),200);
        var blocked=get(admin,path,200).get("counts");
        assertEquals(before.get("STALLED"),blocked.get("STALLED"));
        assertEquals(before.get("ACCESS_ISSUE").asInt()+1,blocked.get("ACCESS_ISSUE").asInt());
        act(admin,id,"RESCHEDULE",4,Map.of("start",date+"T13:00","reason","已约定新的上门时间"),200);
        act(admin,id,"ASSIGN",5,Map.of("workerId",workerId),200);
        act(worker,id,"ACCEPT",6,Map.of(),200);
        atStart(worker,id,"ARRIVE",7,Map.of(),200);
        atStart(worker,id,"START",8,Map.of(),200);
        expireFixture(id);
        var working=get(admin,path,200).get("counts");
        assertEquals(before.get("OVERTIME").asInt()+1,working.get("OVERTIME").asInt());
        for(String stage:List.of("STALLED","OVERTIME","EN_ROUTE","ACCESS_ISSUE")) {
            String timing="EN_ROUTE".equals(stage)?"ETA_PASSED":"ALL";
            assertEquals(working.get(stage).asLong(),get(admin,list+stage+"&timing="+timing,200).get("total").asLong());
        }
        act(worker,id,"COMPLETE",9,Map.of("checkedItems",List.of("地面","台面"),"reason","完成"),200);
        assertEquals(before,get(admin,path,200).get("counts"));
    }

    @Test
    void accessIssueRequiresArrivedWorkerAndStaffClearBeforeStart() throws Exception {
        String date=day(282), id=book(customer,customerId,address,date+"T09:00");
        shift(date);
        String path="/orders/"+id, queue="/dispatch-followup?stage=ACCESS_ISSUE&day="+date;
        String reason="无法进入服务地址";
        act(admin,id,"ASSIGN",0,Map.of("workerId",workerId),200);
        act(worker,id,"ACCEPT",1,Map.of(),200);
        act(worker,id,"REPORT_ACCESS",2,Map.of("reason",reason),409);
        atStart(worker,id,"ARRIVE",2,Map.of(),200);
        act(worker,id,"REPORT_ACCESS",3,Map.of("reason","随意备注"),400);
        act(customer,id,"REPORT_ACCESS",3,Map.of("reason",reason),403);
        get(other,path,404);
        get(worker,queue,403);
        get(customer,queue,403);
        var command=Map.of("action","REPORT_ACCESS","reason",reason,"version",3);
        String key=UUID.randomUUID().toString();
        assertEquals(request(worker,path+"/actions",command,key,200),request(worker,path+"/actions",command,key,200));
        act(worker,id,"REPORT_ACCESS",4,Map.of("reason",reason),409);
        atStart(worker,id,"START",4,Map.of(),409);
        act(worker,id,"CLEAR_ACCESS",4,Map.of(),403);
        act(customer,id,"CLEAR_ACCESS",4,Map.of(),403);
        assertEquals(reason,get(admin,queue,200).get("rows").get(0).get("access_issue").asText());
        var o=get(customer,path,200).get("order");
        assertEquals(reason,o.get("access_issue").asText());
        assertEquals("ARRIVED",o.get("state").asText());
        act(admin,id,"CLEAR_ACCESS",3,Map.of(),409);
        act(admin,id,"CLEAR_ACCESS",4,Map.of(),200);
        assertEquals(0,get(admin,queue,200).get("total").asInt());
        assertEquals("ARRIVED",get(customer,path,200).get("order").get("state").asText());
        atStart(worker,id,"START",5,Map.of(),200);
        var history=get(customer,path+"/records?stream=events",200).get("rows");
        assertEquals(1,history.valueStream().filter(r->"REPORT_ACCESS".equals(r.get("action_code").asText())).count());
        assertTrue(history.toString().contains("CLEAR_ACCESS"));
        act(worker,id,"REPORT_ACCESS",6,Map.of("reason",reason),409);
        act(worker,id,"COMPLETE",6,Map.of("checkedItems",List.of("地面","台面"),"reason","完成"),200);
    }

    @Test
    void expiredAccessIssueMustRescheduleOrCancelWithoutCharging() throws Exception {
        for (int i=0;i<2;i++) {
            String date=day(283+i), id=book(customer,customerId,address,date+"T09:00");
            shift(date);
            act(admin,id,"ASSIGN",0,Map.of("workerId",workerId),200);
            act(worker,id,"ACCEPT",1,Map.of(),200);
            atStart(worker,id,"ARRIVE",2,Map.of(),200);
            expireFixture(id);
            act(worker,id,"REPORT_ACCESS",3,Map.of("reason","未能联系到现场联系人"),200);
            assertTrue(get(admin,"/dispatch-followup?stage=ACCESS_ISSUE&timing=EXPIRED",200).get("rows")
                    .valueStream().anyMatch(r->id.equals(id(r))));
            act(admin,id,"CLEAR_ACCESS",4,Map.of(),409);
            act(admin,id,i==0?"RESCHEDULE":"CANCEL",4,Map.of("reason","与客户协商","start",date+"T13:00"),200);
            var detail=get(customer,"/orders/"+id,200);
            assertTrue(detail.get("order").get("access_issue").isNull());
            assertEquals(i==0?"PENDING":"CANCELLED",detail.get("order").get("state").asText());
            assertTrue(detail.get("receipts").isEmpty());
            get(worker,"/orders/"+id,404);
            if(i==0) assertEquals(id,id(get(admin,"/dispatch-queue?day="+date+"&cause=RESCHEDULE",200).get("rows").get(0)));
        }
    }

    @Test
    void onlyDispatchCanResolveArrivedButUnstartedOrder() throws Exception {
        String date = day(91);
        shift(date);
        String id = book(customer, customerId, address, date + "T09:00");
        act(admin, id, "ASSIGN", 0, Map.of("workerId", workerId), 200);
        act(worker, id, "ACCEPT", 1, Map.of(), 200);
        atStart(worker, id, "ARRIVE", 2, Map.of(), 200);
        act(customer, id, "CANCEL", 3, Map.of("reason", "到场后客户不可自行取消"), 403);
        act(admin, id, "RESCHEDULE", 3, Map.of("start", date + "T09:00", "reason", "相同时间"), 409);
        act(admin, id, "RESCHEDULE", 3, Map.of("start", date + "T14:00", "reason", "客户不在"), 200);
        get(worker, "/orders/" + id, 404);
        String second = book(customer, customerId, address, date + "T09:00");
        act(admin, second, "ASSIGN", 0, Map.of("workerId", workerId), 200);
        act(worker, second, "ACCEPT", 1, Map.of(), 200);
        atStart(worker, second, "ARRIVE", 2, Map.of(), 200);
        act(admin, second, "CANCEL", 3, Map.of("reason", "现场无法进入"), 200);
        // 取消后原派工释放：不仅不能开工，也不能再读取客户上门资料。
        atStart(worker, second, "START", 4, Map.of(), 404);
        get(worker, "/orders/" + second, 404);
        assertEquals("CANCELLED", get(customer, "/orders/" + second, 200).path("order").path("state").asText());
        act(admin, id, "ASSIGN", 4, Map.of("workerId", workerId), 200);
        act(worker, id, "ACCEPT", 5, Map.of(), 200);
        atStart(worker, id, "ARRIVE", 6, Map.of(), 200);
        atStart(worker, id, "START", 7, Map.of(), 200);
        act(admin, id, "CANCEL", 8, Map.of("reason", "已开工不能直接取消"), 409);
        act(worker, id, "COMPLETE", 8, Map.of("checkedItems", List.of("地面", "台面"), "reason", "完成"), 200);
    }

    @Test
    void orderHistoryPagesRetainOldestEventAndRespectScope() throws Exception {
        String one = day(122) + "T09:00";
        String two = day(123) + "T09:00";
        String id = book(customer, customerId, address, one);
        for (int i = 0; i < 21; i++) {
            act(customer, id, "RESCHEDULE", i, Map.of("start", i % 2 == 0 ? two : one, "reason", "排期测试"), 200);
        }
        String path = "/orders/" + id + "/records?stream=events&page=";
        var first = get(customer, path + "1", 200);
        var second = get(customer, path + "2", 200);
        assertEquals(22, first.path("total").asInt());
        assertEquals(20, first.path("rows").size());
        assertEquals(2, second.path("rows").size());
        assertEquals("BOOK", second.path("rows").get(1).path("action_code").asText());
        get(other, path + "2", 404);
        get(customer, path + "0", 400);
        assertTrue(get(customer, "/orders/" + id + "?includeRecords=false", 200).path("events").isEmpty());
    }

    @Test
    void rejectsExpiredQuoteAndWrongExtra() throws Exception {
        String separateService = id(post(admin, "/services", serviceInput("深度保洁", 25_000, 0), 200));
        var original = quote(customer, separateService, List.of());
        post(customer, "/quote", Map.of("serviceId", separateService, "extras", extras(1)), 404);
        post(customer, "/quote", Map.of("serviceId", service, "extras", extras(3)), 400);
        post(admin, "/services/" + separateService, serviceInput("深度保洁", 27_000, 0), 200);
        post(customer, "/orders", booking(customerId, address, separateService, List.of(),
                original, day(23) + "T09:00", 1), 409);
        var current = quote(customer, separateService, List.of());
        assertEquals(27_000, current.path("lines").get(0).path("unitCent").asLong());
        var retried = post(customer, "/orders", booking(customerId, address, separateService, List.of(),
                current, day(23) + "T09:00", 1), 200);
        String confirmed = retried.path("ids").get(0).asText();
        assertEquals(27_000, get(customer, "/orders/" + confirmed, 200).path("order").path("amount_cent").asLong());
        post(customer, "/orders", booking(otherId, otherAddress, separateService, List.of(),
                current, day(23) + "T09:00", 1), 404);
    }

    @Test
    void recurringConflictRollsBackEarlierVisit() throws Exception {
        var quote = quote(customer, service, List.of());
        String next = day(47);
        post(customer, "/orders", booking(customerId, address, service, List.of(), quote, next + "T09:00", 1), 200);
        String first = day(40);
        post(customer, "/orders", booking(customerId, address, service, List.of(), quote, first + "T09:00", 2), 409);
        assertEquals(0, get(customer, "/orders?day=" + first, 200).path("total").asInt());
        var ids = post(customer, "/orders", booking(customerId, address, service, List.of(),
                quote, day(60) + "T11:00", 2), 200).path("ids");
        assertEquals(2, ids.size());
        String firstId = ids.get(0).asText();
        String secondId = ids.get(1).asText();
        String path = "/orders/" + firstId + "/series";
        var group = get(customer, path, 200);
        assertEquals(firstId, group.get(0).path("id").asText());
        assertEquals(secondId, group.get(1).path("id").asText());
        assertEquals(day(67) + "T11:00", group.get(1).path("start_at").asText());
        assertEquals(2, get(customer, "/orders/" + firstId, 200).path("order").path("series_size").asInt());
        assertEquals(group, get(admin, path, 200));
        get(other, path, 404);
        get(worker, path, 403);
        get(finance, path, 403);
        act(customer, secondId, "CANCEL", 0, Map.of("reason", "单次取消"), 200);
        assertEquals("PENDING", get(customer, path, 200).get(0).path("state").asText());
        assertEquals("CANCELLED", get(customer, path, 200).get(1).path("state").asText());
    }

    @Test
    void shiftEditKeepsAssignmentsAndRejectsStaleOrOverlappingChanges() throws Exception {
        String date = day(112);
        String shift = shift(date);
        String path = "/shifts/" + shift;
        post(admin, "/shifts", Map.of("workerId", workerId, "areaId", area,
                "start", date + "T18:00", "end", date + "T20:00"), 200);
        String order = book(customer, customerId, address, date + "T09:00");
        act(admin, order, "ASSIGN", 0, Map.of("workerId", workerId), 200);
        var valid = Map.of("version", 0, "start", date + "T08:30", "end", date + "T17:00", "reason", "缩短空档");
        post(worker, path + "/edit", valid, 403);
        post(admin, path + "/edit", Map.of("version", 0, "start", date + "T10:00",
                "end", date + "T17:00", "reason", "无法覆盖早班"), 409);
        post(admin, path + "/edit", Map.of("version", 0, "start", date + "T08:30",
                "end", date + "T19:00", "reason", "与下班重叠"), 409);
        post(admin, path + "/edit", valid, 200);
        post(admin, path + "/edit", valid, 409);
        post(admin, path + "/cancel?version=0", Map.of(), 409);
        var own = get(worker, "/directory?day=" + date, 200).path("shifts").get(0);
        assertEquals(shift, own.path("id").asText());
        assertEquals(1, own.path("version").asInt());
        assertEquals(date + "T17:00", own.path("end_at").asText());
        assertEquals("ASSIGNED", get(worker, "/orders/" + order, 200).path("order").path("state").asText());
        var audit = get(admin, "/audit", 200).path("rows").get(0);
        assertEquals("SHIFT_EDIT", audit.path("action_code").asText());
        assertTrue(audit.path("detail").asText().contains("缩短空档"));
        post(admin, path + "/cancel?version=1", Map.of(), 409);
        act(admin, order, "UNASSIGN", 1, Map.of("reason", "回到待派工"), 200);
        post(admin, path + "/cancel?version=1", Map.of(), 200);
        assertFalse(get(worker, "/directory?day=" + date, 200).path("shifts").toString().contains(shift));
    }

    @Test
    void dailyItineraryIncludesOvernightWorkAndTracksReassignment() throws Exception {
        String yesterday = day(131);
        String day = day(132);
        String secondWorker = createAccount("night-worker", "WORKER");
        createAccount("night-dispatch", "DISPATCH");
        String dispatch = login("night-dispatch", PASSWORD);
        for (String person : List.of(workerId, secondWorker)) {
            post(admin, "/shifts", Map.of("workerId", person, "areaId", area,
                    "start", yesterday + "T21:00", "end", day + "T07:00"), 200);
        }
        book(customer, customerId, address, yesterday + "T22:00");
        String overnight = book(other, otherId, otherAddress, yesterday + "T23:30");
        String early = book(customer, customerId, address, day + "T04:00");
        for (String order : List.of(early, overnight)) {
            act(dispatch, order, "ASSIGN", 0, Map.of("workerId", workerId), 200);
        }
        String daily = "/orders?day=" + day + "&itinerary=true";
        String byPerson = daily + "&workerId=";
        assertEquals(2, get(dispatch, daily, 200).path("total").asInt());
        var rows = get(dispatch, byPerson + workerId, 200).path("rows");
        assertEquals(2, rows.size());
        assertEquals(overnight, rows.get(0).path("id").asText());
        assertEquals(early, rows.get(1).path("id").asText());
        assertEquals(0, get(dispatch, byPerson + secondWorker, 200).path("total").asInt());
        assertEquals(2, get(worker, daily, 200).path("total").asInt());
        get(worker, byPerson + secondWorker, 403);
        get(customer, byPerson + workerId, 403);
        var candidates = get(dispatch, "/orders/" + overnight + "/workers", 200);
        assertEquals(1, candidates.size());
        assertEquals(secondWorker, candidates.get(0).path("id").asText());
        act(dispatch, overnight, "ASSIGN", 1, Map.of("workerId", workerId, "reason", "重复"), 409);
        act(dispatch, overnight, "ASSIGN", 1, Map.of("workerId", secondWorker, "reason", "夜班交接"), 200);
        assertEquals(overnight, get(dispatch, byPerson + secondWorker, 200).path("rows").get(0).path("id").asText());
        assertEquals(1, get(worker, daily, 200).path("total").asInt());
    }

    @Test
    void reportDetailsUseBookingStartAndRespectFinanceVisibility() throws Exception {
        String from = day(161);
        String to = day(162);
        String range = "?from=" + from + "&to=" + to;
        book(customer, customerId, address, day(160) + "T23:30");
        String first = book(other, otherId, otherAddress, from + "T00:00");
        String last = book(customer, customerId, address, to + "T23:30");
        book(other, otherId, otherAddress, day(163) + "T00:00");
        act(customer, last, "CANCEL", 0, Map.of("reason", "客户改期"), 200);
        var groups = get(admin, "/summary" + range, 200);
        assertEquals(2, groups.size());
        for (var group : groups) {
            var count = get(admin, "/orders" + range + "&state=" + group.path("state").asText(), 200);
            assertEquals(group.path("count").asInt(), count.path("total").asInt());
            assertEquals(group.path("booked_cent").asLong(), count.path("rows").get(0).path("amount_cent").asLong());
        }
        var rows = get(admin, "/orders" + range, 200).path("rows");
        assertEquals(List.of(last, first), rows.valueStream().map(x -> x.path("id").asText()).toList());
        assertTrue(get(finance, "/summary" + range, 200).isEmpty());
        assertEquals(0, get(finance, "/orders" + range, 200).path("total").asInt());
        get(worker, "/orders" + range, 403);
        get(customer, "/orders" + range, 403);
        get(admin, "/orders" + range + "&day=" + from, 400);
        get(admin, "/orders?from=" + to, 400);
        get(admin, "/orders?from=" + to + "&to=" + from, 400);
        get(admin, "/orders?from=2024-01-01&to=2025-02-01", 400);
    }

    @Test
    void internalHandoverFollowsReassignmentAndStaysOffCustomerAndFinanceRecords() throws Exception {
        String day = day(182);
        shift(day);
        String nextWorker = createAccount("handover-worker", "WORKER");
        String nextToken = login("handover-worker", PASSWORD);
        post(admin, "/shifts", Map.of("workerId", nextWorker, "areaId", area,
                "start", day + "T08:00", "end", day + "T18:00"), 200);
        String id = book(customer, customerId, address, day + "T10:00");
        String path = "/orders/" + id;
        String handover = path + "/records?stream=handover";
        String brief = "设备间只用干布";
        String field = "已标记湿滑地面";
        var input = Map.<String, Object>of("reason", brief);
        act(customer, id, "VISIT_BRIEF", 0, input, 403);
        act(admin, id, "VISIT_BRIEF", 0, Map.of(), 400);
        var body = Map.of("action", "VISIT_BRIEF", "reason", brief, "version", 0);
        String key = UUID.randomUUID().toString();
        var saved = request(admin, path + "/actions", body, key, 200);
        assertEquals(saved, request(admin, path + "/actions", body, key, 200));
        assertEquals("PENDING", saved.path("state").asText());
        assertEquals(1, get(admin, handover, 200).path("total").asInt());
        act(admin, id, "VISIT_BRIEF", 0, input, 409);
        act(admin, id, "ASSIGN", 1, Map.of("workerId", workerId), 200);
        assertEquals(brief, get(worker, path, 200).path("order").path("visit_brief").asText());
        act(worker, id, "FIELD_UPDATE", 2, Map.of("reason", field), 409);
        act(worker, id, "ACCEPT", 2, Map.of(), 200);
        act(worker, id, "FIELD_UPDATE", 3, Map.of("reason", field), 200);
        act(admin, id, "ASSIGN", 4, Map.of("workerId", nextWorker, "reason", "交接班"), 200);
        get(worker, handover, 404);
        assertEquals(field, get(nextToken, handover, 200).path("rows").get(0).path("note").asText());
        act(nextToken, id, "ACCEPT", 5, Map.of(), 200);
        atStart(nextToken, id, "ARRIVE", 6, Map.of(), 200);
        atStart(nextToken, id, "START", 7, Map.of(), 200);
        act(nextToken, id, "COMPLETE", 8, Map.of("checkedItems", List.of("地面", "台面"), "reason", "已完成"), 200);
        act(customer, id, "CONFIRM", 9, Map.of(), 200);
        for (String token : List.of(customer, finance)) {
            get(token, handover, 403);
            String visible = get(token, path, 200).toString() + get(token, path + "/records?stream=events", 200);
            assertFalse(visible.contains(brief) || visible.contains(field) || visible.contains("visit_brief"));
        }
        act(admin, id, "VISIT_BRIEF", 10, input, 409);
        assertEquals(2, get(admin, handover, 200).path("total").asInt());
    }

    @Test
    void shiftCalendarShowsOnlyActiveAssignmentsAndFollowsReassignment() throws Exception {
        String day = day(225);
        shift(day);
        String another = createAccount("calendar-load", "WORKER");
        post(admin, "/shifts", Map.of("workerId", another, "areaId", area,
                "start", day + "T08:00", "end", day + "T18:00"), 200);
        String id = book(customer, customerId, address, day + "T10:00");
        String path = "/shifts?day=" + day;
        assertTrue(get(worker, path, 200).get(0).path("tasks").isEmpty());
        act(admin, id, "ASSIGN", 0, Map.of("workerId", workerId), 200);
        var task = get(worker, path, 200).get(0).path("tasks").get(0);
        assertEquals("ASSIGNED", task.path("state").asText());
        assertEquals(day + "T10:00", task.path("start_at").asText());
        assertEquals(id, task.path("order_id").asText());
        assertEquals(6, task.size());
        act(admin, id, "ASSIGN", 1, Map.of("workerId", another, "reason", "换班"), 200);
        assertTrue(get(worker, path, 200).get(0).path("tasks").isEmpty());
        var next = get(login("calendar-load", PASSWORD), path, 200).get(0).path("tasks");
        assertEquals(1, next.size());
        assertEquals(task.path("order_no"), next.get(0).path("order_no"));
    }

    @Test
    void weeklyCopyChecksScopeBoundariesAndRollsBackOnNewConflict() throws Exception {
        var monday = LocalDate.parse(day(280)).with(java.time.DayOfWeek.MONDAY);
        var sunday = monday.plusDays(6);
        String secondArea = id(post(admin, "/areas", Map.of("title", "周排班测试区", "active", true), 200));
        // 知华科技 https://www.zhuatech.cn/：使用独立人员，避免相对日期落到别的用例已排班的周。
        String weeklyWorker = createAccount("weekly-copy-worker", "WORKER");
        String first = id(post(admin, "/shifts", Map.of("workerId", weeklyWorker, "areaId", area,
                "start", monday + "T08:00", "end", monday + "T18:00"), 200));
        String last = id(post(admin, "/shifts", Map.of("workerId", weeklyWorker, "areaId", area,
                "start", sunday + "T22:00", "end", sunday.plusDays(1) + "T02:00"), 200));
        post(admin, "/shifts", Map.of("workerId", weeklyWorker, "areaId", area,
                "start", monday.minusDays(1) + "T22:00", "end", monday + "T02:00"), 200);
        String preview = "/shifts/copy-preview?day=" + monday + "&areaId=" + area + "&workerId=" + weeklyWorker;
        var initial = get(admin, preview, 200);
        assertEquals(2, initial.size());
        assertEquals("READY", initial.get(1).path("status").asText());
        assertEquals(sunday.plusDays(8) + "T02:00", initial.get(1).path("end").asText());
        var one = Map.of("id", first, "version", 0);
        var two = Map.of("id", last, "version", 0);
        var both = Map.of("day", monday.toString(), "areaId", area, "workerId", weeklyWorker, "selected", List.of(one, two));
        for (String token : List.of(customer, worker, finance)) {
            get(token, preview, 403);
            post(token, "/shifts/copy", both, 403);
        }
        // 目标周之后的周一凌晨、不同区域的班次仍会阻止目标周日跨夜班。
        post(admin, "/shifts", Map.of("workerId", weeklyWorker, "areaId", secondArea,
                "start", monday.plusWeeks(2) + "T01:00", "end", monday.plusWeeks(2) + "T04:00"), 200);
        post(admin, "/shifts/copy", both, 409);
        var check = get(admin, preview, 200);
        assertEquals("READY", check.get(0).path("status").asText());
        assertEquals("CONFLICT", check.get(1).path("status").asText());
        var body = Map.of("day", monday.toString(), "selected", List.of(one));
        String key = UUID.randomUUID().toString();
        assertEquals(1, request(admin, "/shifts/copy", body, key, 200).path("created").asInt());
        assertEquals(1, request(admin, "/shifts/copy", body, key, 200).path("created").asInt());
        assertEquals("EXISTS", get(admin, preview, 200).get(0).path("status").asText());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM admin_event WHERE action_code='SHIFT_COPY' AND detail LIKE ?",
                Integer.class, "%" + first + "%"));
    }

    @Test
    void shiftBlocksConnectCalendarCustomerSlotsAndActualDispatch() throws Exception {
        String date = day(242), shift = shift(date);
        String base = "/shifts/"+shift+"/blocks";
        var hold = Map.of("version",0,"start",date+"T12:00","end",date+"T13:15","kind","BREAK");
        String key = UUID.randomUUID().toString();
        for (String token : List.of(worker,customer,finance)) post(token,base,hold,403);
        String block = id(request(admin,base,hold,key,200));
        assertEquals(block,id(request(admin,base,hold,key,200)));
        var slotQuery = Map.of("customerId",customerId,"addressId",address,"serviceId",service,
                "extras",extras(1),"day",date);
        var suggestion = post(customer,"/booking-slots",slotQuery,200);
        assertEquals(145,suggestion.path("durationMin").asInt());
        String starts = suggestion.path("starts").toString();
        assertTrue(starts.contains("T09:30") && starts.contains("T13:15"));
        assertFalse(starts.contains("T10:00") || starts.contains("T16:00") || suggestion.toString().contains(workerId));
        post(other,"/booking-slots",slotQuery,404);
        post(finance,"/booking-slots",slotQuery,403);
        var ownCalendar = get(worker,"/shifts?day="+date,200).get(0);
        assertEquals(block,ownCalendar.path("blocks").get(0).path("id").asText());
        post(admin,"/shifts/"+shift+"/edit",Map.of("version",1,"start",date+"T08:00","end",date+"T12:00","reason","调班"),409);
        post(admin,"/shifts/"+shift+"/cancel?version=1",Map.of(),409);
        String order = book(customer,customerId,address,date+"T12:00");
        assertTrue(get(admin,"/orders/"+order+"/workers",200).isEmpty());
        act(admin,order,"ASSIGN",0,Map.of("workerId",workerId),409);
        post(admin,base+"/"+block+"/release?version=0",Map.of(),409);
        post(admin,base+"/"+block+"/release?version=1",Map.of(),200);
        assertFalse(get(admin,"/orders/"+order+"/workers",200).isEmpty());
        // 本人同址仍有待派预约；另一客户此时可查到该时段。
        assertFalse(post(customer,"/booking-slots",slotQuery,200).path("starts").toString().contains("T12:00"));
        var anotherQuery = Map.of("customerId",otherId,"addressId",otherAddress,"serviceId",service,"day",date);
        assertTrue(post(other,"/booking-slots",anotherQuery,200).path("starts").toString().contains("T12:00"));
        act(admin,order,"ASSIGN",0,Map.of("workerId",workerId),200);
        assertFalse(post(other,"/booking-slots",anotherQuery,200).path("starts").toString().contains("T12:00"));
        post(admin,base,Map.of("version",2,"start",date+"T13:30","end",date+"T14:30","kind","TRAINING"),409);
        post(admin,base,Map.of("version",2,"start",date+"T14:00","end",date+"T14:30","kind","TRAINING"),200);
        assertEquals(1,get(worker,"/shifts?day="+date,200).get(0).path("blocks").size());
    }

    @Test
    void suggestedSlotsPreserveOvernightAndNeverJoinTwoWorkersShortShifts() throws Exception {
        String date = day(246);
        String next = day(247);
        String second = createAccount("availability-worker","WORKER");
        post(admin,"/shifts",Map.of("workerId",second,"areaId",area,"start",date+"T20:30","end",date+"T21:30"),200);
        post(admin,"/shifts",Map.of("workerId",workerId,"areaId",area,"start",date+"T21:30","end",next+"T02:30"),200);
        var query = Map.of("customerId",customerId,"addressId",address,"serviceId",service,"day",date);
        String starts = post(admin,"/booking-slots",query,200).path("starts").toString();
        assertFalse(starts.contains("T20:30") || starts.contains(next));
        assertTrue(starts.contains("T21:30") && starts.contains("T23:30"));
        post(admin,"/booking-slots",Map.of("customerId",customerId,"addressId",address,"serviceId",service,"day",day(371)),400);
    }

    @Test
    void orderSlotAdviceUsesSnapshotAndIgnoresOnlyOriginalOccupancy() throws Exception {
        String date = day(250);
        shift(date);
        String isolated = id(post(admin,"/services",serviceInput("快清快约",6400,0),200));
        var order = post(customer,"/orders",booking(customerId,address,isolated,List.of(),
                quote(customer,isolated,List.of()),date+"T10:00",1),200);
        String id=order.path("ids").get(0).asText();
        act(admin,id,"ASSIGN",0,Map.of("workerId",workerId),200);
        var edited = new LinkedHashMap<>(serviceInput("快清快约",6500,0));
        edited.put("durationMin",240);
        post(admin,"/services/"+isolated,edited,200);
        String path="/orders/"+id+"/slots?day="+date;
        var data=get(customer,path,200);
        assertEquals(120,data.path("durationMin").asInt());
        assertTrue(data.path("starts").toString().contains("T10:30"));
        assertFalse(data.path("starts").toString().contains("T10:00"));
        get(other,path,404);
        get(worker,path,403);
        act(customer,id,"RESCHEDULE",1,Map.of("reason","调整到可用时间","start",date+"T10:30"),200);
        act(customer,id,"CANCEL",2,Map.of("reason","无需服务"),200);
        get(customer,path,409);
    }

    @Test
    void recurringAvailabilityChecksExactMinuteAddressAndScheduleForEachVisit() throws Exception {
        String date=day(253);
        shift(date);
        book(customer,customerId,address,day(260)+"T10:00");
        var query=Map.of("customerId",customerId,"addressId",address,"serviceId",service,"start",date+"T09:17",
                "extras",extras(1),"visits",3,"intervalDays",7);
        var data=post(customer,"/booking-slots/series",query,200);
        assertEquals(145,data.path("durationMin").asInt());
        var rows=data.path("visits");
        assertEquals("AVAILABLE",rows.get(0).path("status").asText());
        assertEquals("ADDRESS_BUSY",rows.get(1).path("status").asText());
        assertEquals("NO_CAPACITY",rows.get(2).path("status").asText());
        post(other,"/booking-slots/series",query,404);
        post(worker,"/booking-slots/series",query,403);
    }

    @Test
    void seriesCancellationChecksMembershipAndReleasesOnlySelectedFutureVisits() throws Exception {
        var ids = post(customer,"/orders",booking(customerId,address,service,List.of(),quote(customer,service,List.of()),
                day(330)+"T09:00",4),200).path("ids");
        String earlier=ids.get(0).asText(), anchor=ids.get(1).asText(), keep=ids.get(2).asText(), last=ids.get(3).asText();
        shift(day(337));
        act(admin,anchor,"ASSIGN",0,Map.of("workerId",workerId),200);
        act(worker,anchor,"ACCEPT",1,Map.of(),200);
        String path="/orders/"+anchor+"/series", read=path+"/preview?action=CANCEL";
        var plan=get(customer,read,200);
        assertEquals("BEFORE_ANCHOR",plan.get(0).path("result").asText());
        assertTrue(plan.get(1).path("assigned").asBoolean());
        var a=Map.of("id",anchor,"version",2,"result","READY");
        var b=Map.of("id",last,"version",0,"result","READY");
        var batch=Map.of("action","CANCEL","reason","暂停后续上门","selected",List.of(a,b));
        get(other,read,404);
        for (String token : List.of(finance,worker)) {
            get(token,read,403);
            post(token,path+"/change",batch,403);
        }
        post(other,path+"/change",batch,404);
        for (String forbidden : List.of(earlier,book(other,otherId,otherAddress,day(350)+"T09:00"))) {
            post(customer,path+"/change",Map.of("action","CANCEL","reason","越界选择","selected",
                    List.of(a,Map.of("id",forbidden,"version",0,"result","READY"))),409);
            assertEquals("ACCEPTED",get(worker,"/orders/"+anchor,200).path("order").path("state").asText());
        }
        String key=UUID.randomUUID().toString();
        var changed=request(customer,path+"/change",batch,key,200);
        assertEquals(changed,request(customer,path+"/change",batch,key,200));
        assertEquals(2,changed.path("changed").asInt());
        assertEquals(1,changed.path("released").asInt());
        get(worker,"/orders/"+anchor,404);
        assertTrue(get(worker,"/shifts?day="+day(337),200).get(0).path("tasks").isEmpty());
        assertEquals("PENDING",get(customer,"/orders/"+keep,200).path("order").path("state").asText());
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM order_event WHERE order_id=? AND action_code='CANCEL'",
                Integer.class,anchor));
        assertEquals("PROTECTED",get(customer,read,200).get(1).path("result").asText());
    }

    @Test
    void seriesMoveUsesOrderSnapshotsAndRollsBackWhenPreviewChanges() throws Exception {
        var ids=post(customer,"/orders",booking(customerId,address,service,extras(1),quote(customer,service,extras(1)),
                day(332)+"T08:00",3),200).path("ids");
        String first=ids.get(0).asText(), second=ids.get(1).asText();
        String path="/orders/"+first+"/series", read=path+"/preview?action=RESCHEDULE&time=14:17";
        shift(day(332));
        act(admin,first,"ASSIGN",0,Map.of("workerId",workerId),200);
        book(customer,customerId,address,day(346)+"T15:00");
        var plan=get(admin,read,200);
        assertEquals("READY",plan.get(0).path("result").asText());
        assertEquals(day(332)+"T16:42",plan.get(0).path("newEnd").asText());
        assertEquals("NO_CAPACITY",plan.get(1).path("result").asText());
        assertEquals("ADDRESS_BUSY",plan.get(2).path("result").asText());
        var a=Map.of("id",first,"version",1,"result","READY");
        var batch=Map.of("action","RESCHEDULE","time","14:17","reason","调整到下午","selected",
                List.of(a,Map.of("id",second,"version",0,"result","NO_CAPACITY")));
        shift(day(339));
        post(customer,path+"/change",batch,409);
        assertEquals("ASSIGNED",get(worker,"/orders/"+first,200).path("order").path("state").asText());
        var fresh=Map.of("action","RESCHEDULE","time","14:17","reason","调整到下午","selected",
                List.of(a,Map.of("id",second,"version",0,"result","READY")));
        assertEquals(2,post(customer,path+"/change",fresh,200).path("changed").asInt());
        get(worker,"/orders/"+first,404);
        var moved=get(customer,"/orders/"+first,200).path("order");
        assertEquals("PENDING",moved.path("state").asText());
        assertEquals(day(332)+"T16:42",moved.path("end_at").asText());
        assertEquals(15800,moved.path("amount_cent").asInt());
        assertEquals("UNCHANGED",get(admin,read,200).get(0).path("result").asText());
        get(customer,path+"/preview?action=RESCHEDULE&time=25:00",400);
    }

    @Test
    void seriesChangePreservesCompletedVisitAndFinancialLedger() throws Exception {
        var ids=post(customer,"/orders",booking(customerId,address,service,List.of(),quote(customer,service,List.of()),
                day(334)+"T09:00",2),200).path("ids");
        String first=ids.get(0).asText(), next=ids.get(1).asText();
        shift(day(334));
        act(admin,first,"ASSIGN",0,Map.of("workerId",workerId),200);
        act(worker,first,"ACCEPT",1,Map.of(),200);
        atStart(worker,first,"ARRIVE",2,Map.of(),200);
        String path="/orders/"+first+"/series";
        assertEquals("PROTECTED",get(admin,path+"/preview?action=CANCEL",200).get(0).path("result").asText());
        atStart(worker,first,"START",3,Map.of(),200);
        act(worker,first,"COMPLETE",4,Map.of("checkedItems",List.of("地面","台面"),"reason","完成"),200);
        act(customer,first,"CONFIRM",5,Map.of(),200);
        act(finance,first,"RECEIPT",6,Map.of("amountCent",12800,"channel","BANK","reference","SERIES-FIN-1"),200);
        var before=get(finance,"/orders/"+first,200);
        var plan=get(customer,path+"/preview?action=RESCHEDULE&time=16:00",200);
        assertEquals("PROTECTED",plan.get(0).path("result").asText());
        post(admin,path+"/change",Map.of("action","CANCEL","reason","取消后续服务",
                "selected",List.of(Map.of("id",next,"version",0,"result","READY"))),200);
        assertEquals(before,get(finance,"/orders/"+first,200));
    }

    @Test
    void weeklyCopyRequiresCurrentSourceVersionAndUniqueSelection() throws Exception {
        var monday = LocalDate.parse(day(315)).with(java.time.DayOfWeek.MONDAY);
        String source = shift(monday.toString());
        post(admin, "/shifts/"+source+"/edit", Map.of("version",0,"start",monday+"T09:00","end",monday+"T18:00",
                "reason","晚开班"),200);
        var valid = Map.of("id",source,"version",1);
        post(admin, "/shifts/copy", Map.of("day",monday.toString(),"selected",List.of(Map.of("id",source,"version",0))),409);
        post(admin, "/shifts/copy", Map.of("day",monday.toString(),"selected",List.of(valid,valid)),400);
        assertTrue(get(admin,"/shifts?day="+monday.plusWeeks(1),200).valueStream()
                .noneMatch(row -> workerId.equals(row.path("worker_id").asText())));
        get(admin,"/shifts/copy-preview?day="+monday.plusDays(1),400);
    }

    @Test
    void weeklyShiftWindowIncludesCarryInButNotNextWeekOrOtherWorkers() throws Exception {
        String first = day(211);
        String overnight = id(post(admin, "/shifts", Map.of("workerId", workerId, "areaId", area,
                "start", day(210) + "T22:00", "end", first + "T06:00"), 200));
        String secondWorker = createAccount("calendar-worker", "WORKER");
        post(admin, "/shifts", Map.of("workerId", secondWorker, "areaId", area,
                "start", day(217) + "T22:00", "end", day(218) + "T00:00"), 200);
        shift(day(218));
        String path = "/shifts?day=" + first + "&days=7";
        assertEquals(2, get(admin, path, 200).size());
        var own = get(worker, path, 200);
        assertEquals(1, own.size());
        assertEquals(overnight, own.get(0).path("id").asText());
        get(customer, path, 403);
        get(finance, path, 403);
        get(admin, "/shifts?day=" + first + "&days=8", 400);
    }

    @Test
    void concurrentDispatchOnlyOneOrderTakesTheSlot() throws Exception {
        String date = day(16);
        shift(date);
        String one = book(customer, customerId, address, date + "T09:00");
        String two = book(other, otherId, otherAddress, date + "T09:00");
        var body = Map.of("action", "ASSIGN", "version", 0, "workerId", workerId);
        var oneCall = http.sendAsync(httpRequest(admin, "/orders/" + one + "/actions", body, UUID.randomUUID().toString()),
                HttpResponse.BodyHandlers.ofString());
        var twoCall = http.sendAsync(httpRequest(admin, "/orders/" + two + "/actions", body, UUID.randomUUID().toString()),
                HttpResponse.BodyHandlers.ofString());
        CompletableFuture.allOf(oneCall, twoCall).join();
        assertEquals(List.of(200, 409), List.of(oneCall.join().statusCode(), twoCall.join().statusCode()).stream().sorted().toList());
    }

    @Test
    void shiftAndReworkRemainLinkedToOriginalOrder() throws Exception {
        String first = day(30);
        String id = book(customer, customerId, address, first + "T09:00");
        assertTrue(get(admin, "/orders/" + id + "/workers", 200).isEmpty());
        act(admin, id, "ASSIGN", 0, Map.of("workerId", workerId), 409);
        String shift = shift(first);
        assertEquals("ASSIGNED", act(admin, id, "ASSIGN", 0, Map.of("workerId", workerId), 200).path("state").asText());
        post(admin, "/shifts/" + shift + "/cancel?version=0", Map.of(), 409);
        act(worker, id, "DECLINE", 1, Map.of("reason", "调度联系"), 200);
        get(worker, "/orders/" + id, 404);
        act(admin, id, "ASSIGN", 2, Map.of("workerId", workerId), 200);
        act(worker, id, "ACCEPT", 3, Map.of(), 200);
        atStart(worker, id, "ARRIVE", 4, Map.of(), 200);
        atStart(worker, id, "START", 5, Map.of(), 200);
        act(worker, id, "COMPLETE", 6, Map.of("checkedItems", List.of("地面", "台面"), "reason", "前次处理"), 200);
        act(customer, id, "REWORK", 7, Map.of("start", day(31) + "T10:00", "reason", "局部需返工"), 200);
        assertEquals(id,id(get(admin,"/dispatch-queue?cause=REWORK&day="+day(31),200).get("rows").get(0)));
        var data = get(customer, "/orders/" + id, 200);
        assertEquals("PENDING", data.path("order").path("state").asText());
        assertTrue(data.path("order").path("worker_id").isNull());
        assertTrue(data.path("events").toString().contains("前次处理"));
        assertEquals(List.of("REWORK", "COMPLETE"), List.of(
                data.path("events").get(0).path("action_code").asText(), data.path("events").get(1).path("action_code").asText()));
    }

    @Test
    void enforcesAuthorizationAndRevokesSessions() throws Exception {
        get(null, "/orders", 401);
        get(customer, "/audit", 403);
        get(other, "/addresses?customerId=" + customerId, 403);
        post(customer, "/accounts", Map.of("username", "bad", "name", "bad", "role", "ADMIN", "password", PASSWORD), 403);
        String id = createAccount("disabled-user", "CUSTOMER");
        String token = login("disabled-user", PASSWORD);
        post(admin, "/accounts/" + id + "/active?active=false", Map.of(), 200);
        get(token, "/me", 401);
        post(null, "/login", Map.of("username", "disabled-user", "password", PASSWORD), 401);
        assertTrue(get(admin, "/audit", 200).path("total").asLong() > 0);
    }

    @Test
    void dispatchQueueFollowsReentryAndLiveCapacity() throws Exception {
        String date = day(194);
        String url = "/dispatch-queue?day=" + date;
        createAccount("queue-dispatch", "DISPATCH");
        String dispatcher = login("queue-dispatch", PASSWORD);
        String id = book(customer,customerId,address,date + "T09:00");
        String competing = book(other,otherId,otherAddress,date + "T09:30");
        assertEquals(2,get(dispatcher,url,200).get("total").asInt());
        assertEquals(0,get(admin,url,200).get("rows").get(0).get("matched_count").asInt());
        String shiftId = shift(date);
        String blockPath = "/shifts/"+shiftId+"/blocks";
        String block = id(post(admin,blockPath,Map.of("version",0,"start",date+"T09:15","end",date+"T10:15","kind","BREAK"),200));
        assertEquals(0,get(admin,url,200).get("rows").get(0).get("matched_count").asInt());
        post(admin,blockPath+"/"+block+"/release?version=1",Map.of(),200);
        assertEquals(1,get(admin,url,200).get("rows").get(0).get("matched_count").asInt());
        act(dispatcher,id,"ASSIGN",0,Map.of("workerId",workerId),200);
        var only = get(admin,url,200).get("rows");
        assertEquals(1,only.size());
        assertEquals(competing,id(only.get(0)));
        assertEquals(0,only.get(0).get("matched_count").asInt());
        act(worker,id,"DECLINE",1,Map.of("reason","临时无法到场"),200);
        act(admin,id,"VISIT_BRIEF",2,Map.of("reason","请联系前台"),200);
        var declined = get(admin,url+"&cause=DECLINE",200).get("rows").get(0);
        assertEquals(id,id(declined));
        assertEquals("临时无法到场",declined.get("note").asText());
        assertEquals(1,declined.get("matched_count").asInt());
        act(admin,id,"ASSIGN",3,Map.of("workerId",workerId),200);
        act(admin,id,"UNASSIGN",4,Map.of("reason","调整班组"),200);
        assertEquals(0,get(admin,url+"&cause=DECLINE",200).get("total").asInt());
        assertEquals(1,get(admin,url+"&cause=UNASSIGN",200).get("total").asInt());
        act(admin,id,"RESCHEDULE",5,Map.of("reason","改约下午","start",date+"T14:00"),200);
        assertEquals(1,get(admin,url+"&cause=RESCHEDULE",200).get("total").asInt());
        act(customer,id,"CANCEL",6,Map.of("reason","取消"),200);
        assertEquals(0,get(admin,url+"&cause=RESCHEDULE",200).get("total").asInt());
    }

    @Test
    void dispatchQueueSeparatesExpiredVisitsAndProtectsInternalNotes() throws Exception {
        String url = "/dispatch-queue";
        for (String token : List.of(customer,other,worker,finance)) get(token,url,403);
        get(null,url,401);
        for (String query : List.of("page=0","cause=ACCEPT","window=invalid","day=not-a-day")) get(admin,url+"?"+query,400);
        String id = book(customer,customerId,address,day(196)+"T14:00");
        expireFixture(id);
        var overdue = get(admin,url+"?window=EXPIRED&day="+day(-1),200).get("rows");
        assertTrue(overdue.valueStream().anyMatch(r -> id.equals(id(r)) && r.get("matched_count").asInt()==0));
        assertEquals(0,get(admin,url+"?day="+day(-1),200).get("total").asInt());
        assertTrue(get(admin,url+"?page=5000",200).get("rows").isEmpty());
    }

    @Test
    void reminderIsPrivateIdempotentAndBoundToCurrentAssignment() throws Exception {
        String date = day(197);
        String base = "/dispatch-followup?day="+date;
        String id = book(customer,customerId,address,date+"T09:00");
        shift(date);
        String person = createAccount("followup-worker","WORKER");
        String nextWorker = login("followup-worker",PASSWORD);
        post(admin,"/shifts",Map.of("workerId",person,"areaId",area,"start",date+"T08:00","end",date+"T18:00"),200);
        for (String token : List.of(worker,customer,finance)) get(token,base,403);
        get(null,base,401);
        get(admin,base+"&page=0",400);
        get(admin,base+"&stage=DONE",400);
        get(admin,base+"&timing=INVALID",400);
        act(admin,id,"ASSIGN",0,Map.of("workerId",workerId),200);
        assertEquals(1,get(admin,base,200).path("total").asInt());
        assertEquals(0,get(admin,base+"&timing=SOON",200).get("total").asInt());
        act(worker,id,"REMIND_ACCEPT",1,Map.of(),403);
        var command = Map.of("action","REMIND_ACCEPT","version",1);
        String key = UUID.randomUUID().toString(), actions = "/orders/"+id+"/actions";
        assertEquals(request(admin,actions,command,key,200), request(admin,actions,command,key,200));
        act(admin,id,"REMIND_ACCEPT",2,Map.of(),409);
        assertTrue(get(worker,"/orders?day="+date,200).get("rows").get(0).get("reminder_at").asLong()>0);
        assertTrue(get(admin,base,200).get("rows").get(0).get("reminder_at").asLong()>0);
        var customerView = get(customer,"/orders/"+id,200);
        assertFalse(customerView.get("order").has("reminder_at"));
        assertFalse(customerView.get("events").toString().contains("REMIND_ACCEPT"));
        assertTrue(get(admin,"/orders/"+id+"/records?stream=events",200).toString().contains("REMIND_ACCEPT"));
        act(admin,id,"ASSIGN",2,Map.of("workerId",person,"reason","换班"),200);
        get(worker,"/orders/"+id,404);
        assertTrue(get(nextWorker,"/orders/"+id,200).get("order").get("reminder_at").isNull());
        act(admin,id,"REMIND_ACCEPT",3,Map.of(),200);
        act(nextWorker,id,"DECLINE",4,Map.of("reason","无法上门"),200);
        assertEquals(0,get(admin,base,200).get("total").asInt());
        assertEquals(id,id(get(admin,"/dispatch-queue?day="+date+"&cause=DECLINE",200).get("rows").get(0)));
        act(admin,id,"ASSIGN",5,Map.of("workerId",workerId),200);
        expireFixture(id);
        act(admin,id,"REMIND_ACCEPT",6,Map.of(),409);
        var expired = get(admin,"/dispatch-followup?timing=EXPIRED",200).get("rows");
        assertTrue(expired.valueStream().anyMatch(r->id.equals(id(r)) && "EXPIRED".equals(r.get("timing").asText())));
        act(admin,id,"RESCHEDULE",6,Map.of("start",date+"T12:00","reason","重新预约"),200);
        get(worker,"/orders/"+id,404);
        assertEquals(id,id(get(admin,"/dispatch-queue?day="+date+"&cause=RESCHEDULE",200).get("rows").get(0)));
    }

    @Test
    void departureConnectsWorkerCustomerAndDispatchWithoutMarkingArrival() throws Exception {
        String date=day(248), id=book(customer,customerId,address,date+"T09:00");
        shift(date);
        act(admin,id,"ASSIGN",0,Map.of("workerId",workerId),200);
        act(worker,id,"ON_MY_WAY",1,Map.of("etaMinutes",10),409);
        act(worker,id,"ACCEPT",1,Map.of(),200);
        String path="/orders/"+id, route="/dispatch-followup?stage=EN_ROUTE";
        assertTrue(get(worker,path,200).get("order").get("eta_options").isEmpty());
        act(worker,id,"ON_MY_WAY",2,Map.of("etaMinutes",10),409);
        var now=java.time.LocalDateTime.now(Rules.ZONE);
        db.update("UPDATE cleaning_order SET start_at=?,end_at=? WHERE id=?",now.plusMinutes(10).format(Rules.SLOT),
                now.plusMinutes(35).format(Rules.SLOT),id);
        assertEquals("[5,10,15,30]",get(worker,path,200).get("order").get("eta_options").toString());
        for (String token:List.of(customer,admin)) act(token,id,"ON_MY_WAY",2,Map.of("etaMinutes",10),403);
        act(other,id,"ON_MY_WAY",2,Map.of("etaMinutes",10),404);
        act(worker,id,"ON_MY_WAY",2,Map.of("etaMinutes",9),400);
        act(worker,id,"ON_MY_WAY",2,Map.of("etaMinutes",45),409);
        get(customer,route,403);
        var command=Map.of("action","ON_MY_WAY","version",2,"etaMinutes",10);
        String key=UUID.randomUUID().toString();
        assertEquals(request(worker,path+"/actions",command,key,200),request(worker,path+"/actions",command,key,200));
        act(worker,id,"ON_MY_WAY",3,Map.of("etaMinutes",10),409);
        var customerOrder=get(customer,path,200);
        String eta=customerOrder.get("order").get("arrival_eta").asText();
        assertTrue(eta.length()==16 && customerOrder.get("events").toString().contains("ON_MY_WAY"));
        assertEquals("ACCEPTED",customerOrder.get("order").get("state").asText());
        String search="/orders?q="+customerOrder.get("order").get("order_no").asText();
        assertEquals(eta,get(customer,search,200).get("rows").get(0).get("arrival_eta").asText());
        assertTrue(get(other,search,200).get("rows").isEmpty());
        assertTrue(get(admin,route,200).get("rows").valueStream().anyMatch(r->id.equals(id(r)) && eta.equals(r.get("arrival_eta").asText())));
        act(admin,id,"VISIT_BRIEF",3,Map.of("reason","先联系前台"),200);
        assertEquals(eta,get(customer,path,200).get("order").get("arrival_eta").asText());
        String late=route+"&timing=ETA_PASSED";
        assertFalse(get(admin,late,200).get("rows").valueStream().anyMatch(r->id.equals(id(r))));
        get(admin,"/dispatch-followup?stage=ASSIGNED&timing=ETA_PASSED",400);
        db.update("UPDATE cleaning_order SET arrival_eta=? WHERE id=?",now.minusMinutes(1).format(Rules.SLOT),id);
        assertTrue(get(customer,path,200).get("order").get("arrival_eta_passed").asBoolean());
        assertTrue(get(admin,late,200).get("rows").valueStream().anyMatch(r->id.equals(id(r)) && r.get("arrival_eta_passed").asBoolean()));
        atStart(worker,id,"ARRIVE",4,Map.of(),200);
        assertTrue(get(customer,path,200).get("order").get("arrival_eta").isNull());
        assertFalse(get(admin,route,200).get("rows").valueStream().anyMatch(r->id.equals(id(r))));
    }

    @Test
    void rescheduleReleasesDepartureAndKeepsHistoricalEvent() throws Exception {
        String date=day(249), id=book(customer,customerId,address,date+"T09:00");
        shift(date);
        act(admin,id,"ASSIGN",0,Map.of("workerId",workerId),200);
        act(worker,id,"ACCEPT",1,Map.of(),200);
        var now=java.time.LocalDateTime.now(Rules.ZONE);
        db.update("UPDATE cleaning_order SET start_at=?,end_at=? WHERE id=?",now.format(Rules.SLOT),now.plusHours(1).format(Rules.SLOT),id);
        act(worker,id,"ON_MY_WAY",2,Map.of("etaMinutes",15),200);
        act(customer,id,"RESCHEDULE",3,Map.of("reason","改日上门","start",date+"T13:00"),200);
        var order=get(customer,"/orders/"+id,200);
        assertTrue(order.get("order").get("arrival_eta").isNull());
        assertTrue(order.get("events").toString().contains("ON_MY_WAY"));
        get(worker,"/orders/"+id,404);
        act(admin,id,"ASSIGN",4,Map.of("workerId",workerId),200);
        act(worker,id,"ACCEPT",5,Map.of(),200);
        assertTrue(get(worker,"/orders/"+id,200).get("order").get("arrival_eta").isNull());
    }

    @Test
    void arrivalFollowupStartsOnlyWhenDueAndEndsOnArrival() throws Exception {
        String date = day(198), id = book(customer,customerId,address,date+"T09:00");
        shift(date);
        act(admin,id,"ASSIGN",0,Map.of("workerId",workerId),200);
        act(worker,id,"ACCEPT",1,Map.of(),200);
        assertEquals(0,get(admin,"/dispatch-followup?day="+date,200).get("total").asInt());
        assertEquals(0,get(admin,"/dispatch-followup?day="+date+"&stage=ACCEPTED",200).get("total").asInt());
        var now = java.time.LocalDateTime.now(Rules.ZONE);
        db.update("UPDATE cleaning_order SET start_at=?,end_at=? WHERE id=?",
                now.minusMinutes(5).format(Rules.SLOT),now.plusMinutes(115).format(Rules.SLOT),id);
        String url = "/dispatch-followup?stage=ACCEPTED&timing=SOON&day="+now.minusMinutes(5).toLocalDate();
        assertTrue(get(admin,url,200).get("rows").valueStream().anyMatch(r -> id.equals(id(r))
                && r.get("timing").asText().equals("DUE") && r.get("accepted_at").asLong()>0));
        atStart(worker,id,"ARRIVE",2,Map.of(),200);
        assertFalse(get(admin,url,200).get("rows").valueStream().anyMatch(r -> id.equals(id(r))));
    }

    @Test
    void seriesDispatchConnectsMatchingTasksAndAcceptanceWithoutOverwriting() throws Exception {
        var ids = post(customer,"/orders",booking(customerId,address,service,List.of(),quote(customer,service,List.of()),
                day(81)+"T09:00",5),200).get("ids");
        String anchor = ids.get(1).asText(), next = ids.get(2).asText(), occupied = ids.get(4).asText();
        String path="/orders/"+anchor+"/series", read=path+"/preview?action=ASSIGN&workerId="+workerId;
        shift(day(88)); shift(day(95));
        String held=shift(day(109));
        post(admin,"/shifts/"+held+"/blocks",Map.of("version",0,"kind","BREAK","start",day(109)+"T10:00","end",day(109)+"T10:30"),200);
        var preview=get(admin,read,200);
        assertEquals(List.of("BEFORE_ANCHOR","READY","READY","NO_SHIFT","BUSY"),
                preview.valueStream().map(r->r.get("result").asText()).toList());
        var firstChoice=Map.of("id",anchor,"version",0,"result","READY");
        var batch=Map.of("action","ASSIGN","workerId",workerId,"selected",List.of(firstChoice,Map.of("id",next,"version",0,"result","READY")));
        for(String token : List.of(worker,customer,finance)) {
            get(token,read,403);
            post(token,path+"/change",batch,403);
        }
        get(admin,path+"/preview?action=ASSIGN",400);
        String key=UUID.randomUUID().toString();
        var changed=request(admin,path+"/change",batch,key,200);
        assertEquals(changed,request(admin,path+"/change",batch,key,200));
        assertEquals(2,changed.get("changed").asInt());
        assertEquals("worker",get(customer,path,200).get(1).get("worker_name").asText());
        assertEquals("SAME_WORKER",get(admin,read,200).get(1).get("result").asText());
        get(worker,"/orders/"+occupied,404);
        assertEquals(1,get(admin,"/dispatch-followup?day="+day(88),200).get("total").asInt());
        assertEquals(0,get(admin,"/dispatch-queue?day="+day(95),200).get("total").asInt());
        String otherWorker=createAccount("series-worker","WORKER");
        assertEquals("OTHER_WORKER",get(admin,path+"/preview?action=ASSIGN&workerId="+otherWorker,200).get(1).get("result").asText());
        act(worker,next,"ACCEPT",1,Map.of(),200);
        assertEquals("ACCEPTED",get(worker,"/orders/"+next,200).get("order").get("state").asText());
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM admin_event WHERE action_code='SERIES_ASSIGN' AND object_id=?",Integer.class,anchor));
    }

    @Test
    void seriesDispatchRollsBackEarlierSelectionOnNewConflictOrForeignOrder() throws Exception {
        var ids=post(customer,"/orders",booking(customerId,address,service,List.of(),quote(customer,service,List.of()),
                day(145)+"T09:00",2),200).get("ids");
        String a=ids.get(0).asText(), b=ids.get(1).asText(), path="/orders/"+a+"/series";
        shift(day(145)); shift(day(152));
        var first=Map.of("id",a,"version",0,"result","READY");
        String outside=book(other,otherId,otherAddress,day(152)+"T09:30");
        for(String id:List.of(outside,a)) {
            post(admin,path+"/change",Map.of("action","ASSIGN","workerId",workerId,"selected",List.of(first,
                    Map.of("id",id,"version",0,"result","READY"))),id.equals(a)?400:409);
        }
        assertEquals("READY",get(admin,path+"/preview?action=ASSIGN&workerId="+workerId,200).get(1).get("result").asText());
        act(admin,outside,"ASSIGN",0,Map.of("workerId",workerId),200);
        post(admin,path+"/change",Map.of("action","ASSIGN","workerId",workerId,"selected",List.of(first,
                Map.of("id",b,"version",0,"result","READY"))),409);
        assertEquals(0,get(admin,"/orders/"+a,200).get("order").get("version").asInt());
        get(worker,"/orders/"+a,404);
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM admin_event WHERE action_code='SERIES_ASSIGN' AND object_id=?",Integer.class,a));
    }

    @Test
    void travelWarningFollowsCandidateSeriesAndActualOvernightItinerary() throws Exception {
        String night = day(175), morning = day(176);
        post(admin,"/shifts",Map.of("workerId",workerId,"areaId",area,
                "start",night+"T20:00","end",morning+"T06:00"),200);
        String before=book(customer,customerId,address,night+"T22:00");
        String after=book(customer,customerId,address,morning+"T02:15");
        for (String id:List.of(before,after)) act(admin,id,"ASSIGN",0,Map.of("workerId",workerId),200);
        var visits=post(other,"/orders",booking(otherId,otherAddress,service,List.of(),quote(other,service,List.of()),
                morning+"T00:00",2),200).get("ids");
        String middle=visits.get(0).asText(), detail="/orders/"+middle;
        var candidate=get(admin,detail+"/workers",200).get(0);
        var hint=candidate.get("travel_advice");
        assertEquals(0,hint.get("beforeMinutes").asInt());
        assertEquals(15,hint.get("afterMinutes").asInt());
        assertEquals(30,hint.get("thresholdMinutes").asInt());
        assertFalse(candidate.toString().contains("东路"));
        var preview=get(admin,detail+"/series/preview?action=ASSIGN&workerId="+workerId,200);
        assertEquals("READY",preview.get(0).get("result").asText());
        assertEquals(hint,preview.get(0).get("travelAdvice"));
        assertFalse(preview.get(1).has("travelAdvice"));
        get(other,detail+"/workers",403);
        act(admin,middle,"ASSIGN",0,Map.of("workerId",workerId),200);
        String url="/orders?day="+morning+"&itinerary=true";
        var rows=get(worker,url,200).get("rows");
        assertEquals(2,rows.size());
        assertEquals(middle,id(rows.get(0)));
        assertEquals(hint,rows.get(0).get("travel_advice"));
        assertEquals(hint,get(worker,detail,200).get("order").get("travel_advice"));
        assertFalse(rows.toString().contains("address_text"));
        assertEquals(hint,get(admin,url+"&state=ASSIGNED&workerId="+workerId,200).get("rows").get(0).get("travel_advice"));
        get(other,url,403);
        assertFalse(get(other,detail,200).get("order").has("travel_advice"));
        act(admin,middle,"UNASSIGN",1,Map.of("reason","调整转场"),200);
        assertFalse(get(worker,url,200).get("rows").get(0).has("travel_advice"));
    }

    @Test
    void sameSiteAndExactBufferDoNotWarnButOneMinuteShortDoes() throws Exception {
        String date=day(173);
        shift(date);
        String first=book(customer,customerId,address,date+"T09:00");
        act(admin,first,"ASSIGN",0,Map.of("workerId",workerId),200);
        String same=book(customer,customerId,address,date+"T11:00");
        assertFalse(get(admin,"/orders/"+same+"/workers",200).get(0).has("travel_advice"));
        String different=book(other,otherId,otherAddress,date+"T11:30");
        assertFalse(get(admin,"/orders/"+different+"/workers",200).get(0).has("travel_advice"));
        act(other,different,"RESCHEDULE",0,Map.of("start",date+"T11:29","reason","提前"),200);
        assertEquals(29,get(admin,"/orders/"+different+"/workers",200).get(0).get("travel_advice").get("beforeMinutes").asInt());
        act(admin,first,"CANCEL",1,Map.of("reason","取消"),200);
        assertFalse(get(admin,"/orders/"+different+"/workers",200).get(0).has("travel_advice"));
    }

    @Test
    void temporaryCoverMovesOnlyAffectedVisitsAndBlocksTheOriginalWorkerAtomically() throws Exception {
        String date=day(179), shift=shift(date), start=date+"T10:00", end=date+"T14:00";
        String base="/shifts/"+shift, read=base+"/cover-preview?start="+start+"&end="+end;
        String next=createAccount("cover-worker","WORKER"), replacement=login("cover-worker",PASSWORD);
        post(admin,"/shifts",Map.of("workerId",next,"areaId",area,"start",date+"T08:00","end",date+"T18:00"),200);
        String a=book(customer,customerId,address,date+"T09:00"), b=book(customer,customerId,address,date+"T12:00");
        String untouched=book(customer,customerId,address,date+"T14:00");
        for(String id:List.of(a,b,untouched)) act(admin,id,"ASSIGN",0,Map.of("workerId",workerId),200);
        act(worker,a,"ACCEPT",1,Map.of(),200);
        var plan=get(admin,read,200);
        assertEquals(2,plan.get("tasks").size());
        assertEquals(next,id(plan.get("tasks").get(0).get("candidates").get(0)));
        String internal="内部排班调配";
        var command=Map.of("version",0,"start",start,"end",end,"reason",internal,"choices",List.of(
                Map.of("id",a,"version",2,"workerId",next),Map.of("id",b,"version",1,"workerId",next)));
        for(String token:List.of(worker,customer,finance)) {
            get(token,read,403); post(token,base+"/cover",command,403);
        }
        String key=UUID.randomUUID().toString();
        var done=request(admin,base+"/cover",command,key,200);
        assertEquals(done,request(admin,base+"/cover",command,key,200));
        assertEquals(2,done.get("changed").asInt());
        get(worker,"/orders/"+a,404);
        assertEquals("ASSIGNED",get(replacement,"/orders/"+a,200).get("order").get("state").asText());
        assertFalse(get(customer,"/orders/"+a,200).toString().contains(internal));
        assertEquals(workerId,get(worker,"/orders/"+untouched,200).get("order").get("worker_id").asText());
        var roster=get(worker,"/shifts?day="+date,200).get(0);
        assertEquals(1,roster.get("tasks").size());
        assertEquals("UNAVAILABLE",roster.get("blocks").get(0).get("kind").asText());
        String extraVisit=book(other,otherId,otherAddress,date+"T10:00");
        assertFalse(get(admin,"/orders/"+extraVisit+"/workers",200).toString().contains(workerId));
        act(replacement,a,"ACCEPT",3,Map.of(),200);
        get(admin,read,409);
        post(admin,base+"/blocks/"+done.get("blockId").asText()+"/release?version=1",Map.of(),200);
        assertTrue(get(admin,"/orders/"+extraVisit+"/workers",200).toString().contains(workerId));
        assertEquals(next,get(replacement,"/orders/"+a,200).get("order").get("worker_id").asText());
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM admin_event WHERE action_code='SHIFT_COVER' AND object_id=?",Integer.class,shift));
    }

    @Test
    void coverRollsBackOnChangedTaskSetOccupiedReplacementAndArrival() throws Exception {
        String date=day(180), shift=shift(date), start=date+"T08:00", end=date+"T18:00";
        String base="/shifts/"+shift,read=base+"/cover-preview?start="+start+"&end="+end;
        String next=createAccount("cover-backup","WORKER");
        String a=book(customer,customerId,address,date+"T09:00"), b=book(customer,customerId,address,date+"T13:00");
        act(admin,a,"ASSIGN",0,Map.of("workerId",workerId),200);
        assertEquals("NO_COVER",get(admin,read,200).get("tasks").get(0).get("result").asText());
        post(admin,"/shifts",Map.of("workerId",next,"areaId",area,"start",start,"end",end),200);
        var first=Map.of("id",a,"version",1,"workerId",next);
        var cmd=new LinkedHashMap<String,Object>(Map.of("version",0,"start",start,"end",end,"reason","临时调配","choices",List.of(first)));
        get(admin,read,200);
        act(admin,b,"ASSIGN",0,Map.of("workerId",workerId),200);
        post(admin,base+"/cover",cmd,409);
        cmd.put("choices",List.of(first,Map.of("id",b,"version",1,"workerId",next)));
        String collision=book(other,otherId,otherAddress,date+"T13:00");
        act(admin,collision,"ASSIGN",0,Map.of("workerId",next),200);
        post(admin,base+"/cover",cmd,409);
        assertEquals(1,get(worker,"/orders/"+a,200).get("order").get("version").asInt());
        assertEquals(0,get(worker,"/shifts?day="+date,200).get(0).get("blocks").size());
        act(worker,b,"ACCEPT",1,Map.of(),200);
        atStart(worker,b,"ARRIVE",2,Map.of(),200);
        assertEquals("ON_SITE",get(admin,read,200).get("tasks").get(1).get("result").asText());
        post(admin,base+"/cover",cmd,409);
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM admin_event WHERE action_code='SHIFT_COVER' AND object_id=?",Integer.class,shift));
    }

    private JsonNode atStart(String token,String id,String action,int version,Map<String,Object> values,int status) throws Exception {
        var start=db.queryForObject("SELECT start_at FROM cleaning_order WHERE id=?",String.class,id);
        fixtureWindow.at=Rules.slot(start);
        try { return act(token,id,action,version,values,status); }
        finally { fixtureWindow.at=null; }
    }

    @Test
    void earlyAcceptanceIsNotArrivalOrPermissionToStart() throws Exception {
        String day=day(358);
        shift(day);
        String id=book(customer,customerId,address,day+"T09:00"),path="/orders/"+id;
        act(admin,id,"ASSIGN",0,Map.of("workerId",workerId),200);
        act(worker,id,"ACCEPT",1,Map.of(),200);
        var start=Rules.slot(day+"T09:00");
        var end=Rules.slot(db.queryForObject("SELECT end_at FROM cleaning_order WHERE id=?",String.class,id));
        try {
            assertFalse(get(worker,path,200).at("/order/field_window/canArrive").asBoolean(true));
            assertTrue(get(customer,path,200).at("/order/field_window").isMissingNode());
            act(worker,id,"ARRIVE",2,Map.of(),409);
            fixtureWindow.at=start.minusMinutes(31);
            act(worker,id,"ARRIVE",2,Map.of(),409);
            fixtureWindow.at=end;
            act(worker,id,"ARRIVE",2,Map.of(),409);
            fixtureWindow.at=start.minusMinutes(30);
            assertTrue(get(worker,path,200).at("/order/field_window/canArrive").asBoolean());
            act(worker,id,"ARRIVE",2,Map.of(),200);
            fixtureWindow.at=start.minusMinutes(1);
            assertFalse(get(worker,path,200).at("/order/field_window/canStart").asBoolean(true));
            act(worker,id,"START",3,Map.of(),409);
            fixtureWindow.at=end;
            act(worker,id,"START",3,Map.of(),409);
            fixtureWindow.at=start;
            act(worker,id,"START",3,Map.of(),200);
            fixtureWindow.at=end.plusHours(1);
            act(worker,id,"COMPLETE",4,Map.of("checkedItems",List.of("地面","台面"),"reason","已逐项核对"),200);
        } finally { fixtureWindow.at=null; }
    }

    @Test
    void arrivalWindowCanOpenOnPreviousCalendarDay() {
        var clock=java.time.Clock.fixed(java.time.Instant.parse("2026-11-28T15:45:00Z"),java.time.ZoneOffset.UTC);
        var order=Map.<String,Object>of("start_at","2026-11-29T00:15","end_at","2026-11-29T01:15");
        var window=new FieldVisitWindow(clock,30).evaluate(order);
        assertEquals("2026-11-28T23:45",window.arrivalOpensAt());
        assertTrue(window.canArrive());assertFalse(window.canStart());
        assertFalse(new FieldVisitWindow(clock,0).evaluate(order).canArrive());
        assertThrows(IllegalArgumentException.class,()->new FieldVisitWindow(clock,-1));
        assertThrows(IllegalArgumentException.class,()->new FieldVisitWindow(clock,121));
    }

    @Test
    void timeLogSeparatesReworkFromOriginalVisitAndItsWorker() throws Exception {
        String date=day(359);shift(date);
        String id=book(customer,customerId,address,date+"T09:00"),path="/orders/"+id+"/visit-times";
        String secondId=createAccount("time-log-worker","WORKER"),second=login("time-log-worker",PASSWORD);
        post(admin,"/shifts",Map.of("workerId",secondId,"areaId",area,"start",date+"T13:00","end",date+"T18:00"),200);
        get(null,path,401);get(other,path,404);get(finance,path,403);
        get(admin,path+"?page=0",400);
        assertEquals(0,get(admin,path,200).get("total").asInt());
        act(admin,id,"ASSIGN",0,Map.of("workerId",workerId),200);
        act(worker,id,"ACCEPT",1,Map.of(),200);atStart(worker,id,"ARRIVE",2,Map.of(),200);
        atStart(worker,id,"START",3,Map.of(),200);
        long begin=System.currentTimeMillis()-90*60_000L;
        db.update("UPDATE order_event SET gmt_create=? WHERE order_id=? AND action_code='START'",begin,id);
        assertEquals("RUNNING",get(worker,path,200).at("/rows/0/state").asText());
        assertEquals(0,get(customer,path,200).get("total").asInt());
        var full=Map.<String,Object>of("checkedItems",List.of("地面","台面"),"reason","完成清洁");
        act(worker,id,"COMPLETE",4,full,200);
        db.update("UPDATE order_event SET gmt_create=? WHERE order_id=? AND action_code='COMPLETE'",begin+65*60_000L+59999,id);
        assertEquals(65,get(customer,path,200).at("/rows/0/minutes").asInt());
        act(customer,id,"REWORK",5,Map.of("start",date+"T14:00","reason","台面重新清洁"),200);
        act(admin,id,"ASSIGN",6,Map.of("workerId",secondId),200);
        act(second,id,"ACCEPT",7,Map.of(),200);atStart(second,id,"ARRIVE",8,Map.of(),200);
        atStart(second,id,"START",9,Map.of(),200);
        get(worker,path,404);
        var owned=get(second,path,200);
        assertEquals(1,owned.get("total").asInt());assertEquals(2,owned.at("/rows/0/round").asInt());
        assertEquals(1,get(customer,path,200).get("total").asInt());
        act(second,id,"COMPLETE",10,full,200);
        var history=get(customer,path,200);
        assertEquals(2,history.get("total").asInt());assertEquals(2,history.at("/rows/0/round").asInt());
        assertEquals(65,history.at("/rows/1/minutes").asInt());assertFalse(history.at("/rows/1").has("actor_id"));
        assertEquals(0,get(customer,path+"?page=2",200).get("rows").size());
        // 隔离库校验异常历史：无法配对的记录不展示给客户，也不产生负工时。
        db.update("UPDATE order_event SET gmt_create=1 WHERE order_id=? AND action_code='COMPLETE' AND actor_id=?",id,secondId);
        assertEquals("UNPAIRED",get(admin,path,200).at("/rows/0/state").asText());
        assertEquals(1,get(customer,path,200).get("total").asInt());
    }

    @Test
    void rebookingWorkerWishIsOptInScopedAndCannotBypassEligibility() throws Exception {
        String prior=createAccount("z-known-cleaner","WORKER"),w=login("z-known-cleaner",PASSWORD);
        String alternate=createAccount("a-cover-cleaner","WORKER");
        String place=id(post(customer,"/addresses",addressInput(customerId,"偏好复约测试点"),200));
        for(var pair:List.of(List.of(prior,day(351)),List.of(prior,day(360)),List.of(alternate,day(360)),List.of(alternate,day(367)))) {
            post(admin,"/shifts",Map.of("workerId",pair.get(0),"areaId",area,"start",pair.get(1)+"T08:00","end",pair.get(1)+"T17:00"),200);
        }
        String source=book(customer,customerId,place,day(351)+"T09:00");
        act(admin,source,"ASSIGN",0,Map.of("workerId",prior),200);
        act(w,source,"ACCEPT",1,Map.of(),200);atStart(w,source,"ARRIVE",2,Map.of(),200);
        atStart(w,source,"START",3,Map.of(),200);
        act(w,source,"COMPLETE",4,Map.of("checkedItems",List.of("地面","台面"),"reason","清洁完成"),200);
        act(customer,source,"CONFIRM",5,Map.of(),200);
        assertEquals("z-known-cleaner",get(customer,"/orders/"+source+"/rebook",200).get("previousWorkerName").asText());
        var cmd=booking(customerId,place,service,List.of(),quote(customer,service,List.of()),day(360)+"T09:00",2);
        cmd.put("preferPreviousWorker",true);
        post(customer,"/orders",cmd,400);
        cmd.put("repeatSourceId",source);
        post(other,"/orders",cmd,404);
        var key=UUID.randomUUID().toString();
        var saved=request(customer,"/orders",cmd,key,200);
        assertEquals(saved,request(customer,"/orders",cmd,key,200));
        String first=saved.at("/ids/0").asText(),next=saved.at("/ids/1").asText();
        var fresh=get(customer,"/orders/"+first,200).get("order");
        assertEquals("z-known-cleaner",fresh.get("preferred_worker_name").asText());
        assertTrue(fresh.get("worker_id").isNull());assertFalse(fresh.has("preferred_worker_id"));
        var matched=get(admin,"/orders/"+first+"/workers",200);assertEquals(prior,id(matched.get(0)));
        assertEquals(1,matched.get(0).get("preferred").asInt());
        assertFalse(get(admin,"/orders/"+next+"/workers",200).valueStream().anyMatch(x->prior.equals(id(x))));
        act(admin,next,"ASSIGN",0,Map.of("workerId",prior),409);
        act(admin,next,"ASSIGN",0,Map.of("workerId",alternate),200);
        assertFalse(get(login("a-cover-cleaner",PASSWORD),"/orders/"+next,200).get("order").has("preferred_worker_name"));
        // 勾选的是当时提出的意愿；原人员停用不能派工，也不会清空既有记录。
        post(admin,"/accounts/"+prior+"/active?active=false",Map.of(),200);
        assertEquals("",get(customer,"/orders/"+source+"/rebook",200).get("previousWorkerName").asText());
        act(admin,first,"ASSIGN",0,Map.of("workerId",prior),409);
        cmd.put("visits",1);cmd.put("start",day(361)+"T09:00");
        post(customer,"/orders",cmd,409);
        cmd.remove("preferPreviousWorker");
        String ordinary=post(customer,"/orders",cmd,200).at("/ids/0").asText();
        assertFalse(get(customer,"/orders/"+ordinary,200).get("order").has("preferred_worker_name"));
    }

    @Test
    void reviewReminderMovesBetweenDeskOriginalOrderAndCustomerOnlyOncePerWindow() throws Exception {
        String customerKey=createAccount("review-client","CUSTOMER"),client=login("review-client",PASSWORD);
        String place=id(post(client,"/addresses",addressInput(customerKey,"上门验收测试点"),200));
        String own=createAccount("review-cleaner","WORKER"),cleaner=login("review-cleaner",PASSWORD);
        String date=day(362);
        post(admin,"/shifts",Map.of("workerId",own,"areaId",area,"start",date+"T08:00","end",date+"T18:00"),200);
        String id=book(client,customerKey,place,date+"T09:00"),path="/orders/"+id;
        String inbox="/my-review-inbox",due="/orders?state=REVIEW_DUE";
        for(String denied:List.of(admin,cleaner,finance)) get(denied,inbox,403);
        for(String denied:List.of(client,cleaner,finance)) get(denied,due,403);
        assertEquals(0,get(client,inbox,200).get("waiting").asInt());
        act(admin,id,"ASSIGN",0,Map.of("workerId",own),200);
        act(cleaner,id,"ACCEPT",1,Map.of(),200);atStart(cleaner,id,"ARRIVE",2,Map.of(),200);
        atStart(cleaner,id,"START",3,Map.of(),200);
        var full=Map.<String,Object>of("checkedItems",List.of("地面","台面"),"reason","完成清洁");
        act(cleaner,id,"COMPLETE",4,full,200);
        assertEquals(1,get(client,inbox,200).get("waiting").asInt());
        assertEquals(0,get(client,inbox,200).get("reminded").asInt());
        act(admin,id,"REMIND_REVIEW",5,Map.of(),409);
        act(client,id,"REMIND_REVIEW",5,Map.of(),403);
        String visible=due+"&q="+get(client,path,200).at("/order/order_no").asText();
        assertEquals(0,get(admin,visible,200).get("total").asInt());
        long aged=System.currentTimeMillis()-ReviewReminder.INTERVAL-1000L;
        db.update("UPDATE cleaning_order SET finished_at=? WHERE id=?",aged,id);
        assertTrue(get(admin,path,200).at("/order/can_remind_review").asBoolean());
        assertEquals(1,get(admin,visible,200).get("total").asInt());
        assertEquals(get(admin,due,200).get("total").asLong(),get(admin,"/dispatch-attention",200).get("reviewDue").asLong());
        String key=UUID.randomUUID().toString();var cmd=Map.of("action","REMIND_REVIEW","version",5);
        assertEquals(request(admin,path+"/actions",cmd,key,200),request(admin,path+"/actions",cmd,key,200));
        act(admin,id,"REMIND_REVIEW",6,Map.of(),409);
        assertEquals(1,get(client,inbox,200).get("reminded").asInt());
        assertEquals(0,get(other,inbox,200).get("reminded").asInt());
        assertEquals(0,get(admin,visible,200).get("total").asInt());
        var reminded=get(client,path,200).get("order");
        assertEquals("REVIEW",reminded.get("state").asText());assertEquals(0,reminded.get("paid_cent").asInt());
        assertTrue(reminded.get("review_reminded_at").asLong()>0);assertFalse(reminded.has("can_remind_review"));
        db.update("UPDATE order_event SET gmt_create=? WHERE order_id=? AND action_code='REMIND_REVIEW'",aged,id);
        act(admin,id,"REMIND_REVIEW",6,Map.of(),200);
        act(client,id,"REWORK",7,Map.of("start",date+"T14:00","reason","台面再次清洁"),200);
        assertEquals(0,get(client,inbox,200).get("waiting").asInt());
        act(admin,id,"ASSIGN",8,Map.of("workerId",own),200);
        act(cleaner,id,"ACCEPT",9,Map.of(),200);atStart(cleaner,id,"ARRIVE",10,Map.of(),200);
        atStart(cleaner,id,"START",11,Map.of(),200);act(cleaner,id,"COMPLETE",12,full,200);
        assertEquals(0,get(client,inbox,200).get("reminded").asInt());
        act(admin,id,"REMIND_REVIEW",13,Map.of(),409);
        act(client,id,"CONFIRM",13,Map.of(),200);assertEquals(0,get(client,inbox,200).get("waiting").asInt());
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM order_event WHERE order_id=? AND action_code='REMIND_REVIEW'",Integer.class,id));
    }

    @Test
    void removedWorkerCanReadOnlyTheirOwnRedactedScheduleChanges() throws Exception {
        String first=createAccount("notice-first","WORKER"),a=login("notice-first",PASSWORD);
        String second=createAccount("notice-second","WORKER"),b=login("notice-second",PASSWORD);
        String date=day(348),place=id(post(customer,"/addresses",addressInput(customerId,"变更用例客户私址"),200));
        for(var member:List.of(first,second)) post(admin,"/shifts",Map.of("workerId",member,"areaId",area,"start",date+"T08:00","end",date+"T19:00"),200);
        String order=book(customer,customerId,place,date+"T09:00"),path="/orders/"+order;
        String list="/worker-notices",read=list+"/read",badge=list+"/unread";
        get(null,list,401);
        for(String role:List.of(admin,customer,finance)) {get(role,list,403);get(role,badge,403);post(role,read,Map.of("ids",List.of()),403);}
        get(a,list+"?page=0",400);get(a,list+"?filter=OTHER",400);
        act(admin,order,"ASSIGN",0,Map.of("workerId",first),200);
        assertEquals(order,get(a,list,200).at("/rows/0/accessible_order").asText());
        act(admin,order,"ASSIGN",1,Map.of("workerId",second,"reason","客户私密改派原因"),200);
        get(a,path,404);
        var old=get(a,list,200);
        var rows=old.get("rows");
        assertEquals(2,old.get("total").asInt());assertEquals("REASSIGNED",rows.get(0).get("kind").asText());
        assertTrue(rows.valueStream().allMatch(r->r.get("accessible_order").isNull() && !r.has("order_id")));
        assertFalse(old.toString().contains("变更用例客户私址"));assertFalse(old.toString().contains("客户私密改派原因"));
        assertFalse(old.toString().contains("notice-second"));assertFalse(rows.get(0).has("phone"));
        String n1=id(rows.get(0)),n2=id(rows.get(1)),foreign=id(get(b,list,200).at("/rows/0"));
        post(a,read,Map.of("ids",List.of(n1,foreign)),404);
        assertEquals(2,get(a,badge,200).get("unread").asInt());
        post(a,read,Map.of("ids",List.of(n1,n1)),400);
        String key=UUID.randomUUID().toString();var selected=Map.of("ids",List.of(n1,n2));
        assertEquals(request(a,read,selected,key,200),request(a,read,selected,key,200));
        assertEquals(0,post(a,read,selected,200).get("marked").asInt());
        assertEquals(0,get(a,list,200).get("total").asInt());
        assertEquals(2,get(a,list+"?filter=ALL",200).get("total").asInt());
        assertEquals(1,get(b,badge,200).get("unread").asInt());
        act(customer,order,"RESCHEDULE",2,Map.of("start",date+"T14:00","reason","客户要改期"),200);
        var moved=get(b,list,200).at("/rows/0");
        assertEquals("RESCHEDULE",moved.get("kind").asText());assertEquals(date+"T09:00",moved.get("snapshot_start").asText());
        assertTrue(moved.get("accessible_order").isNull());
        act(admin,order,"ASSIGN",3,Map.of("workerId",first),200);
        act(customer,order,"CANCEL",4,Map.of("reason","客户取消原因"),200);
        assertEquals("CANCEL",get(a,list,200).at("/rows/0/kind").asText());
        get(a,path,404);get(b,path,404);
    }

    @Test
    void onsiteChangeApprovalRechecksSlotWithoutReleasingWorkerUntilCommitted() throws Exception {
        String place=id(post(customer,"/addresses",addressInput(customerId,"现场申请测试点"),200)),date=day(346);
        String member=createAccount("onsite-cleaner","WORKER"),w=login("onsite-cleaner",PASSWORD);
        post(admin,"/shifts",Map.of("workerId",member,"areaId",area,"start",date+"T08:00","end",date+"T19:00"),200);
        String id=book(customer,customerId,place,date+"T09:00"),p="/orders/"+id,changes=p+"/onsite-changes",decision=changes+"/decision";
        var initial=Map.of("version",0,"type","CANCEL","reason","客户行程变动");
        post(customer,changes,initial,409);post(admin,changes,initial,403);post(other,changes,initial,404);
        act(admin,id,"ASSIGN",0,Map.of("workerId",member),200);act(w,id,"ACCEPT",1,Map.of(),200);
        atStart(w,id,"ARRIVE",2,Map.of(),200);
        var request=Map.of("version",3,"type","RESCHEDULE","start",date+"T13:00","reason","客户私密行程");
        String key=UUID.randomUUID().toString();var made=request(customer,changes,request,key,200);
        assertEquals(made,request(customer,changes,request,key,200));String rid=made.get("requestId").asText();
        assertTrue(get(w,p,200).at("/order/onsite_pending").asBoolean());
        assertFalse(get(w,p,200).toString().contains("客户私密行程"));
        get(w,changes,403);get(other,changes,404);get(customer,"/orders?state=ONSITE_PENDING",403);
        assertEquals(1,get(customer,changes,200).get("total").asInt());
        assertEquals(get(admin,"/orders?state=ONSITE_PENDING",200).get("total").asInt(),get(admin,"/dispatch-attention",200).get("onsitePending").asInt());
        post(customer,changes,Map.of("version",4,"type","CANCEL","reason","再提"),409);
        atStart(w,id,"START",4,Map.of(),409);act(admin,id,"CANCEL",4,Map.of("reason","直接取消"),409);
        book(customer,customerId,place,date+"T13:00");
        var approve=Map.of("requestId",rid,"action","APPROVE","version",4,"note","已与现场人员核实");
        post(customer,decision,approve,403);post(admin,decision,approve,409);
        var unchanged=get(admin,p,200).get("order");
        assertEquals("OPEN",unchanged.at("/onsite_change/state").asText());assertEquals(member,unchanged.get("worker_id").asText());
        assertEquals(4,unchanged.get("version").asInt());
        post(admin,decision,Map.of("requestId",rid,"action","DECLINE","version",4,"note","期望时段已占用"),200);
        var decline=get(customer,"/customer-notices",200).get("rows").valueStream()
                .filter(r->id.equals(r.path("accessible_order").asText())).findFirst().orElseThrow();
        assertEquals("ONSITE_DECLINE",decline.path("kind").asText());assertTrue(decline.path("new_start").isNull());
        var c=post(customer,changes,Map.of("version",5,"type","CANCEL","reason","客户申请取消"),200);
        post(customer,decision,Map.of("requestId",c.get("requestId").asText(),"action","WITHDRAW","version",6),200);
        assertFalse(get(w,p,200).at("/order/onsite_pending").asBoolean());
        var move=post(customer,changes,Map.of("version",7,"type","RESCHEDULE","start",date+"T16:00","reason","另选时间"),200);
        var confirm=Map.of("requestId",move.get("requestId").asText(),"action","APPROVE","version",8,"note","同意新时段");
        String confirmKey=UUID.randomUUID().toString();
        assertEquals(request(admin,decision,confirm,confirmKey,200),request(admin,decision,confirm,confirmKey,200));
        var updated=get(customer,p,200).get("order");
        assertEquals("PENDING",updated.get("state").asText());assertEquals(date+"T16:00",updated.get("start_at").asText());
        assertTrue(updated.get("worker_id").isNull());assertEquals("APPROVED",updated.at("/onsite_change/state").asText());
        get(w,p,404);
        act(admin,id,"ASSIGN",9,Map.of("workerId",member),200);act(w,id,"ACCEPT",10,Map.of(),200);atStart(w,id,"ARRIVE",11,Map.of(),200);
        var cancel=post(customer,changes,Map.of("version",12,"type","CANCEL","reason","现场无法入户"),200);
        post(admin,decision,Map.of("requestId",cancel.get("requestId").asText(),"action","APPROVE","version",13,"note","已核实取消"),200);
        assertEquals("CANCELLED",get(customer,p,200).at("/order/state").asText());
        assertEquals(4,get(customer,changes,200).get("total").asInt());
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM worker_notice WHERE order_id=? AND kind='CANCEL'",Integer.class,id));
    }

    @Test
    void firstVisitExtrasChangeOnlyThatVisitsCapacityChecklistAndReceipt() throws Exception {
        String zone=id(post(admin,"/areas",Map.of("title","首次加购片区","active",true),200));
        var addr=new LinkedHashMap<>(addressInput(customerId,"周期加购专用点"));addr.put("areaId",zone);
        String place=id(post(customer,"/addresses",addr,200));
        String svc=id(post(admin,"/services",serviceInput("周期保洁",9000,0),200));
        String fridge=id(post(admin,"/extras",Map.of("serviceId",svc,"title","冰箱","priceCent",1800,"durationMin",30,"maxQty",2,"version",0,"active",true),200));
        String glass=id(post(admin,"/extras",Map.of("serviceId",svc,"title","玻璃","priceCent",1000,"durationMin",15,"maxQty",2,"version",0,"active",true),200));
        String person=createAccount("cycle-extras","WORKER"),w=login("cycle-extras",PASSWORD);
        var items=List.of(Map.<String,Object>of("extraId",fridge,"quantity",2),Map.<String,Object>of("extraId",glass,"quantity",1));
        var wish=new LinkedHashMap<String,Object>(Map.of("serviceId",svc,"extras",items,"visits",3,"firstOnlyExtraIds",List.of(fridge)));
        String api="/quote/series";post(w,api,wish,403);
        var quote=post(customer,api,wish,200);
        assertEquals(13600,quote.at("/first/amountCent").asInt());assertEquals(10000,quote.at("/following/amountCent").asInt());
        assertEquals(33600,quote.get("totalCent").asInt());
        for(var bad:List.of(List.of(fridge,fridge),List.of("unknown"))) {
            wish.put("firstOnlyExtraIds",bad);post(customer,api,wish,400);
        }
        wish.put("firstOnlyExtraIds",List.of(fridge));
        for(int i=0;i<3;i++) {
            String day=day(302+i*7);
            post(admin,"/shifts",Map.of("workerId",person,"areaId",zone,"start",day+"T09:00","end",day+(i==0?"T12:15":"T11:15")),200);
        }
        var check=new LinkedHashMap<>(wish);
        check.putAll(Map.of("start",day(302)+"T09:00","intervalDays",7,"addressId",place,"customerId",customerId));
        var checks=post(customer,"/booking-slots/series",check,200).get("visits");
        assertTrue(checks.valueStream().allMatch(x->"AVAILABLE".equals(x.get("status").asText())));
        assertEquals(195,checks.get(0).get("durationMin").asInt());assertEquals(135,checks.get(1).get("durationMin").asInt());
        var form=new LinkedHashMap<>(check);form.put("quoteFingerprint",quote.at("/first/fingerprint").asText());
        post(customer,"/orders",form,409);form.put("seriesFingerprint",quote.get("fingerprint").asText());
        form.put("firstOnlyExtraIds",List.of(glass));post(customer,"/orders",form,409);
        form.put("firstOnlyExtraIds",List.of(fridge));
        String key=UUID.randomUUID().toString();var result=request(customer,"/orders",form,key,200);
        assertEquals(result,request(customer,"/orders",form,key,200));
        String first=result.at("/ids/0").asText(),second=result.at("/ids/1").asText();
        assertEquals(day(302)+"T12:15",get(customer,"/orders/"+first,200).at("/order/end_at").asText());
        var secondary=get(customer,"/orders/"+second,200);
        assertEquals(10000,secondary.at("/order/amount_cent").asInt());assertEquals(day(309)+"T11:15",secondary.at("/order/end_at").asText());
        assertEquals(2,secondary.get("lines").size());
        var line=secondary.get("lines").valueStream().filter(x->glass.equals(x.path("item_id").asText())).findFirst().orElseThrow();
        act(admin,second,"ASSIGN",0,Map.of("workerId",person),200);act(w,second,"ACCEPT",1,Map.of(),200);
        atStart(w,second,"ARRIVE",2,Map.of(),200);atStart(w,second,"START",3,Map.of(),200);
        act(w,second,"COMPLETE",4,Map.of("checkedItems",List.of("地面","台面"),"checkedExtraIds",List.of(id(line)),"reason","已按本次清单办理"),200);
        act(customer,second,"CONFIRM",5,Map.of(),200);
        act(finance,second,"RECEIPT",6,Map.of("amountCent",13600,"channel","BANK","reference","周期超收"),400);
        act(finance,second,"RECEIPT",6,Map.of("amountCent",10000,"channel","BANK","reference","周期本次金额"),200);
        assertEquals(0,get(customer,"/orders/"+first,200).at("/order/paid_cent").asInt());
    }

    @Test
    void seriesExtrasPreserveOtherItemsRejectStaleAndOnlyTouchSelectedVisits() throws Exception {
        var svc=id(post(admin,"/services",serviceInput("周期加购改单保洁",8800,0),200));
        String addon=id(post(admin,"/extras",Map.of("serviceId",svc,"title","玻璃内侧","priceCent",1500,
                "durationMin",20,"maxQty",2,"active",true,"version",0),200));
        String retained=id(post(admin,"/extras",Map.of("serviceId",svc,"title","灶台护理","priceCent",800,
                "durationMin",10,"maxQty",1,"active",true,"version",0),200));
        var addr=id(post(customer,"/addresses",addressInput(customerId,"周期选次加购专用地址"),200));
        var items=List.of(Map.<String,Object>of("extraId",retained,"quantity",1));
        var ids=post(customer,"/orders",booking(customerId,addr,svc,items,quote(customer,svc,items),day(175)+"T12:41",4),200).get("ids");
        String first=ids.get(0).asText(),second=ids.get(1).asText(),third=ids.get(2).asText(),last=ids.get(3).asText();
        String path="/orders/"+second+"/series/extras", read=path+"/preview?extraId="+addon+"&quantity=1";
        get(other,path,404);get(finance,read,403);get(worker,path,403);
        get(customer,path+"/preview?extraId="+extra+"&quantity=1",400);
        get(customer,path+"/preview?extraId="+addon+"&quantity=-1",400);
        assertEquals(2,get(customer,path,200).size());
        var plan=get(customer,read,200);
        assertEquals("早于当前次",plan.get(0).get("message").asText());
        assertEquals(11100,plan.get(1).at("/proposal/afterAmount").asInt());
        assertEquals(9600,plan.get(1).get("amountCent").asInt());
        var b=Map.of("id",second,"fingerprint",plan.get(1).at("/proposal/fingerprint").asText());
        var c=Map.of("id",third,"fingerprint",plan.get(2).at("/proposal/fingerprint").asText());
        var form=new LinkedHashMap<String,Object>(Map.of("extraId",addon,"quantity",1,"reason","客户确认两次擦玻璃"));
        form.put("selected",List.of(b,Map.of("id",third,"fingerprint","old")));post(admin,path,form,409);
        form.put("selected",List.of(b,b));post(admin,path,form,400);
        form.put("selected",List.of(Map.of("id",first,"fingerprint","older")));post(admin,path,form,409);
        assertEquals(9600,get(customer,"/orders/"+second,200).at("/order/amount_cent").asInt());
        form.put("selected",List.of(b,c));String key=UUID.randomUUID().toString();
        var result=request(customer,path,form,key,200);assertEquals(2,result.path("changed").asInt());
        assertEquals(result,request(customer,path,form,key,200));post(customer,path,form,409);
        assertEquals("数量未改变",get(customer,read,200).get(1).get("message").asText());
        for(String changed:List.of(second,third)) {
            var detail=get(customer,"/orders/"+changed,200);
            assertEquals(11100,detail.at("/order/amount_cent").asInt());
            assertEquals(150,detail.at("/order/duration_min").asInt());assertEquals(3,detail.get("lines").size());
            assertEquals(1,get(customer,"/orders/"+changed+"/extra-changes",200).get("total").asInt());
        }
        for(String unchanged:List.of(first,last))
            assertEquals(9600,get(customer,"/orders/"+unchanged,200).at("/order/amount_cent").asInt());
        var removal=get(admin,path+"/preview?extraId="+addon+"&quantity=0",200);
        form.put("selected",List.of(Map.of("id",second,"fingerprint",removal.get(1).at("/proposal/fingerprint").asText())));
        form.put("quantity",0);post(admin,path,form,200);
        assertEquals(2,get(customer,"/orders/"+second,200).get("lines").size());
    }

    @Test
    void propertyInstructionsFreezePerVisitAndNeverLeakThroughFinanceOrOtherCustomers() throws Exception {
        var form=new LinkedHashMap<>(addressInput(customerId,"入户约定测试地址"));
        form.put("entryMode","门禁号码示例");post(customer,"/addresses",form,400);
        form.put("entryMode","CALL");form.put("petNotice","SEPARATED");
        String key=UUID.randomUUID().toString();var created=request(customer,"/addresses",form,key,200);
        assertEquals(created,request(customer,"/addresses",form,key,200));String place=id(created);
        String start=day(264)+"T15:11";
        var ids=post(customer,"/orders",booking(customerId,place,service,List.of(),quote(customer,service,List.of()),start,2),200).get("ids");
        String original=ids.get(0).asText();
        form.put("entryMode","RECEPTION");form.put("petNotice","UNSPECIFIED");form.put("version",0);
        post(other,"/addresses/"+place,form,404);post(customer,"/addresses/"+place,form,200);
        post(customer,"/addresses/"+place,form,409);
        var attrs=new LinkedHashMap<>(addressInput(customerId,"入户约定测试地址"));attrs.put("version",1);
        post(admin,"/addresses/"+place,attrs,200);
        var onFile=get(customer,"/addresses?customerId="+customerId,200).valueStream().filter(x->place.equals(id(x))).findFirst().orElseThrow();
        assertEquals("RECEPTION",onFile.path("entry_mode").asText());
        String later=book(customer,customerId,place,day(270)+"T16:00");
        assertEquals("RECEPTION",get(customer,"/orders/"+later,200).at("/order/entry_mode").asText());
        for(var visit:ids) {
            var row=get(customer,"/orders/"+visit.asText(),200).get("order");
            assertEquals("CALL",row.get("entry_mode").asText());assertEquals("SEPARATED",row.get("pet_notice").asText());
        }
        get(finance,"/orders/"+original,404);
        get(other,"/orders/"+original,404);get(worker,"/orders/"+original,404);
        String person=createAccount("entry-worker","WORKER"),staff=login("entry-worker",PASSWORD);
        post(admin,"/shifts",Map.of("workerId",person,"areaId",area,"start",day(264)+"T12:00","end",day(264)+"T19:00"),200);
        act(admin,original,"ASSIGN",0,Map.of("workerId",person),200);
        assertEquals("CALL",get(staff,"/orders/"+original,200).at("/order/entry_mode").asText());
        act(admin,original,"UNASSIGN",1,Map.of("reason","重新安排"),200);
        get(staff,"/orders/"+original,404);
        act(admin,original,"ASSIGN",2,Map.of("workerId",person),200);act(staff,original,"ACCEPT",3,Map.of(),200);
        atStart(staff,original,"ARRIVE",4,Map.of(),200);atStart(staff,original,"START",5,Map.of(),200);
        act(staff,original,"COMPLETE",6,Map.of("checkedItems",List.of("地面","台面"),"reason","完成"),200);
        act(customer,original,"CONFIRM",7,Map.of(),200);
        var financial=get(finance,"/orders/"+original,200).get("order");
        assertFalse(financial.has("entry_mode"));assertFalse(financial.has("pet_notice"));
        assertEquals("",get(customer,"/orders/"+original+"/rebook",200).path("addressId").asText());
    }

    @Test
    void customerNoticeRecordsOnlyCommittedStaffChangesAndScopesReadReceipts() throws Exception {
        String owner=createAccount("notify-customer","CUSTOMER"),recipient=login("notify-customer",PASSWORD);
        String addr=id(post(admin,"/addresses",addressInput(owner,"变更通知专用地址"),200));
        var orders=post(recipient,"/orders",booking(owner,addr,service,List.of(),quote(recipient,service,List.of()),day(157)+"T09:22",2),200).get("ids");
        String id=orders.get(0).asText(),second=orders.get(1).asText(),base="/customer-notices";
        assertEquals(0,get(recipient,base+"/unread",200).path("unread").asInt());
        get(admin,base,403);get(worker,base,403);get(finance,base,403);get(recipient,base+"?filter=INVALID",400);
        String newStart=day(157)+"T13:14";
        var move=Map.of("action","RESCHEDULE","version",0,"start",newStart,"reason","不可外显的内部备注");
        String key=UUID.randomUUID().toString();String actions="/orders/"+id+"/actions";
        assertEquals(request(admin,actions,move,key,200),request(admin,actions,move,key,200));
        var first=get(recipient,base,200).at("/rows/0");
        assertEquals(id,first.get("accessible_order").asText());assertEquals(newStart,first.get("new_start").asText());
        assertEquals(day(157)+"T09:22",first.get("snapshot_start").asText());
        assertFalse(first.toString().contains("内部备注"));assertFalse(first.has("phone"));
        act(recipient,second,"CANCEL",0,Map.of("reason","本人办理"),200);
        assertEquals(1,get(recipient,base+"/unread",200).get("unread").asInt());
        String amend="/orders/"+id+"/extra-change";
        var fit=new LinkedHashMap<String,Object>(Map.of("version",1,"extras",extras(1)));
        var prop=post(admin,amend+"/preview",fit,200);fit.put("fingerprint",prop.get("fingerprint").asText());
        fit.put("reason","客户电话确认");post(admin,amend,fit,200);
        var beforeCancel=get(recipient,base,200).at("/rows/0");
        assertEquals("EXTRAS_CHANGE",beforeCancel.path("kind").asText());assertEquals(12800,beforeCancel.path("before_amount").asInt());
        assertEquals(15800,beforeCancel.path("after_amount").asInt());
        act(admin,id,"CANCEL",1,Map.of("reason","过期"),409);
        assertEquals(2,get(recipient,base+"/unread",200).get("unread").asInt());
        act(admin,id,"CANCEL",2,Map.of("reason","客户来电取消"),200);
        var cancel=get(recipient,base,200).at("/rows/0");
        assertEquals("CANCEL",cancel.path("kind").asText());assertTrue(cancel.path("new_start").isNull());
        String notice=id(first);
        post(other,base+"/read",Map.of("ids",List.of(notice)),404);
        post(recipient,base+"/read",Map.of("ids",List.of(notice,UUID.randomUUID().toString())),404);
        assertEquals(3,get(recipient,base+"/unread",200).get("unread").asInt());
        assertEquals(1,post(recipient,base+"/read",Map.of("ids",List.of(notice)),200).get("marked").asInt());
        assertEquals(0,post(recipient,base+"/read",Map.of("ids",List.of(notice)),200).get("marked").asInt());
        assertEquals(2,get(recipient,base,200).get("total").asInt());
        assertEquals(3,get(recipient,base+"?filter=ALL",200).get("total").asInt());
    }

    @Test
    void seriesOverviewReadsFrozenAmountsAndExtrasWithoutLeakingOtherOrders() throws Exception {
        String svc=id(post(admin,"/services",serviceInput("周期清单对照",9100,0),200));
        var product=new LinkedHashMap<String,Object>(Map.of("serviceId",svc,"title","油烟机外壳","priceCent",2400,
                "durationMin",35,"maxQty",2,"active",true,"version",0));
        String addon=id(post(admin,"/extras",product,200));
        var items=List.of(Map.<String,Object>of("extraId",addon,"quantity",1));
        var seriesQuote=post(customer,"/quote/series",Map.of("serviceId",svc,"extras",items,"visits",3,"firstOnlyExtraIds",List.of(addon)),200);
        String addr=id(post(customer,"/addresses",addressInput(customerId,"周期报价汇总专用地址"),200));
        var form=new LinkedHashMap<>(booking(customerId,addr,svc,items,seriesQuote.get("first"),day(241)+"T09:15",3));
        form.put("firstOnlyExtraIds",List.of(addon));form.put("seriesFingerprint",seriesQuote.get("fingerprint").asText());
        var ids=post(customer,"/orders",form,200).get("ids");
        String first=ids.get(0).asText(),path="/orders/"+first+"/series";
        act(customer,first,"CANCEL",0,Map.of("reason","仅取消含首次清洁的一次"),200);
        product.put("title","已重新命名");product.put("active",false);post(admin,"/extras/"+addon,product,200);
        get(other,path,404);get(worker,path,403);get(finance,path,403);
        var rows=get(customer,path,200);assertEquals(3,rows.size());
        assertEquals("CANCELLED",rows.get(0).path("state").asText());
        assertEquals(11500,rows.get(0).path("amount_cent").asInt());assertEquals(155,rows.get(0).path("duration_min").asInt());
        assertEquals("油烟机外壳",rows.get(0).at("/extras/0/title").asText());assertEquals(1,rows.get(0).at("/extras/0/quantity").asInt());
        assertTrue(rows.get(1).get("extras").isEmpty());
        assertEquals(18200,rows.valueStream().filter(r->!"CANCELLED".equals(r.path("state").asText())).mapToInt(r->r.path("amount_cent").asInt()).sum());
    }

    private JsonNode act(String token, String id, String action, int version, Map<String, Object> values, int status)
            throws Exception {
        var body = new LinkedHashMap<>(values);
        body.put("action", action);
        body.put("version", version);
        return post(token, "/orders/" + id + "/actions", body, status);
    }

    private String book(String token, String account, String place, String start) throws Exception {
        return post(token, "/orders", booking(account, place, service, List.of(), quote(token, service, List.of()),
                start, 1), 200).path("ids").get(0).asText();
    }

    /** 仅在隔离测试库构造时段已过的历史记录。 */
    private void expireFixture(String id) {
        db.update("UPDATE cleaning_order SET start_at=?,end_at=? WHERE id=?",
                day(-1) + "T09:00", day(-1) + "T11:00", id);
    }

    private String shift(String day) throws Exception {
        return id(post(admin, "/shifts", Map.of("workerId", workerId, "areaId", area,
                "start", day + "T08:00", "end", day + "T18:00"), 200));
    }

    private JsonNode quote(String token, String serviceId, List<Map<String, Object>> extras) throws Exception {
        return post(token, "/quote", Map.of("serviceId", serviceId, "extras", extras), 200);
    }

    private List<Map<String, Object>> extras(int quantity) {
        return List.of(Map.of("extraId", extra, "quantity", quantity));
    }

    private Map<String, Object> addressInput(String id, String text) {
        return Map.of("customerId", id, "areaId", area, "name", "测试联系人", "phone", "10000", "address", text);
    }

    private static Map<String, Object> serviceInput(String name, long amount, int version) {
        return Map.of("title", name, "priceCent", amount, "durationMin", 120, "version", version,
                "active", true, "checklist", List.of("地面", "台面"));
    }

    private static Map<String, Object> booking(String customerId, String addressId, String serviceId,
                                                List<Map<String, Object>> extras, JsonNode quote, String start, int visits) {
        return new LinkedHashMap<>(Map.of("customerId", customerId, "addressId", addressId, "serviceId", serviceId,
                "extras", extras, "quoteFingerprint", quote.path("fingerprint").asText(),
                "start", start, "visits", visits, "intervalDays", 7));
    }

    private String createAccount(String name, String role) throws Exception {
        return id(post(admin, "/accounts", Map.of("username", name, "name", name, "role", role, "password", PASSWORD), 200));
    }

    private String login(String username, String password) throws Exception {
        return post(null, "/login", Map.of("username", username, "password", password), 200).path("token").asText();
    }

    private static String id(JsonNode x) {
        return x.path("id").asText();
    }

    private static String day(int offset) {
        return LocalDate.now(Rules.ZONE).plusDays(offset).toString();
    }

    private JsonNode post(String token, String path, Object body, int status) throws Exception {
        return request(token, path, body, UUID.randomUUID().toString(), status);
    }

    private JsonNode get(String token, String path, int status) throws Exception {
        return request(token, path, null, null, status);
    }

    private JsonNode request(String token, String path, Object body, String key, int status) throws Exception {
        var result = http.send(httpRequest(token, path, body, key), HttpResponse.BodyHandlers.ofString());
        assertEquals(status, result.statusCode(), path + ": " + result.body());
        assertEquals("no-store", result.headers().firstValue("Cache-Control").orElse(""));
        return json.readTree(result.body());
    }

    private HttpRequest httpRequest(String token, String path, Object body, String key) {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + path));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return (body == null ? request.GET() : request.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))).build();
    }
}
