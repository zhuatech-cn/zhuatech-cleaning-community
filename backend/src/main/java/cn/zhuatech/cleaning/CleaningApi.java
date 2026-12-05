package cn.zhuatech.cleaning;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 同源业务接口。除登录和健康检查外，每次调用均复查会话。
 *
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 * @since 2026-11-29
 */
@RestController
@RequestMapping("/api")
class CleaningApi {
    private final Identity identity;
    private final DirectoryService directory;
    private final ShiftCopyService shiftCopies;
    private final ShiftCoverService shiftCover;
    private final SeriesChangeService seriesChanges;
    private final SeriesExtras seriesExtras;
    private final QuoteService pricing;
    private final BookingService bookings;
    private final FulfillmentService fulfillment;
    private final DispatchFollowup followup;
    private final RepeatBooking repeatBooking;
    private final ServiceWorkerScope workerScope;
    private final ExtraAmendment amendments;
    private final VisitFeedback feedback;
    private final VisitTimeLog timeLog;
    private final WorkerNotices notices;
    private final CustomerNotices customerNotices;
    private final OnsiteChange onsite;
    private final CleaningStore store;
    private final Map<String, LoginWindow> loginWindows = new LinkedHashMap<>();

    record PasswordInput(String current, String replacement) {
    }

    record LoginInput(String username, String password) {
    }

    record LoginWindow(long start, int attempts) {
    }

    CleaningApi(Identity identity, DirectoryService directory, QuoteService pricing, BookingService bookings,
                FulfillmentService fulfillment, CleaningStore store, ShiftCopyService shiftCopies, SeriesChangeService seriesChanges,SeriesExtras seriesExtras,CustomerNotices customerNotices,
                DispatchFollowup followup,ShiftCoverService shiftCover,RepeatBooking repeatBooking,ServiceWorkerScope workerScope,ExtraAmendment amendments,VisitFeedback feedback,VisitTimeLog timeLog,WorkerNotices notices,OnsiteChange onsite) {
        this.identity = identity;
        this.directory = directory;
        this.shiftCopies = shiftCopies;
        this.shiftCover = shiftCover;
        this.seriesChanges = seriesChanges;
        this.seriesExtras = seriesExtras;
        this.pricing = pricing;
        this.bookings = bookings;
        this.fulfillment = fulfillment;
        this.followup = followup;
        this.repeatBooking = repeatBooking;
        this.workerScope = workerScope;
        this.amendments = amendments;
        this.feedback = feedback;
        this.timeLog = timeLog;
        this.notices = notices;
        this.customerNotices=customerNotices;
        this.onsite=onsite;
        this.store = store;
    }

    /** 仅检查当前进程与数据库连通性。 */
    @GetMapping("/health")
    Map<String, String> health() {
        store.one("SELECT id FROM write_guard WHERE id=1");
        return Map.of("status", "UP");
    }

    @PostMapping("/login")
    Identity.Login login(HttpServletRequest request, @RequestBody LoginInput input) {
        throttle(request.getRemoteAddr());
        return identity.login(input.username(), input.password());
    }

    @GetMapping("/me")
    Identity.Actor me(@RequestHeader(value = "Authorization", required = false) String token) {
        return identity.requireActor(token);
    }

    @PostMapping("/logout")
    Map<String, Boolean> logout(HttpServletRequest request) {
        identity.requireActor(request.getHeader("Authorization"));
        identity.logout(request.getHeader("Authorization"));
        return Map.of("ok", true);
    }

    @PostMapping("/password")
    Map<String, Boolean> password(HttpServletRequest request, @RequestBody PasswordInput input) {
        identity.changePassword(actor(request), input.current(), input.replacement());
        return Map.of("ok", true);
    }

    @GetMapping("/directory")
    Map<String, Object> directory(HttpServletRequest request, @RequestParam(required = false) String day) {
        return directory.read(actor(request), day);
    }

    @GetMapping("/addresses")
    Object addresses(HttpServletRequest request, @RequestParam String customerId,
                     @RequestParam(defaultValue = "false") boolean includeInactive) {
        return directory.addresses(actor(request), customerId, includeInactive);
    }

    @PostMapping("/accounts")
    Map<String, String> account(HttpServletRequest request, @RequestBody Identity.AccountInput input) {
        return id(directory.createAccount(actor(request), input));
    }

    @PostMapping("/accounts/{id}/active")
    Map<String, String> accountActive(HttpServletRequest request, @PathVariable String id,
                                      @RequestParam boolean active) {
        return id(directory.accountActive(actor(request), id, active));
    }

    @PostMapping({"/areas", "/areas/{id}"})
    Map<String, String> area(HttpServletRequest request, @PathVariable(required = false) String id,
                             @RequestBody DirectoryService.AreaInput input) {
        return id(directory.area(actor(request), id, input));
    }

    @PostMapping({"/services", "/services/{id}"})
    Map<String, String> service(HttpServletRequest request, @PathVariable(required = false) String id,
                                @RequestBody DirectoryService.ServiceInput input) {
        return id(directory.service(actor(request), id, input));
    }

    @PostMapping({"/extras", "/extras/{id}"})
    Map<String, String> extra(HttpServletRequest request, @PathVariable(required = false) String id,
                              @RequestBody DirectoryService.ExtraInput input) {
        return id(directory.extra(actor(request), id, input));
    }

    @PostMapping({"/addresses", "/addresses/{id}"})
    Map<String, Object> address(HttpServletRequest request, @PathVariable(required = false) String id,
                                @RequestBody DirectoryService.AddressInput input) {
        return directory.address(actor(request),id,input,request.getHeader("Idempotency-Key"));
    }

    @PostMapping("/addresses/{id}/active")
    Map<String, String> addressActive(HttpServletRequest request, @PathVariable String id,
                                     @RequestParam boolean active) {
        return id(directory.addressActive(actor(request), id, active));
    }

    @PostMapping("/shifts")
    // 新增与查询分开授权；日历筛选不能扩大保洁员的数据范围。
    Map<String, String> shift(HttpServletRequest request, @RequestBody DirectoryService.ShiftInput input) {
        return id(directory.shift(actor(request), input));
    }

    @GetMapping("/shifts")
    Object shifts(HttpServletRequest request, @RequestParam String day, @RequestParam(defaultValue = "1") int days) {
        return directory.shiftCalendar(actor(request), day, days);
    }

    @GetMapping("/shifts/{id}/cover-preview")
    Object coverPreview(HttpServletRequest request,@PathVariable String id,@RequestParam String start,@RequestParam String end) {
        return shiftCover.preview(actor(request),id,start,end);
    }

    @PostMapping("/shifts/{id}/cover")
    Object cover(HttpServletRequest request,@PathVariable String id,@RequestBody ShiftCoverService.Command input) {
        return shiftCover.confirm(actor(request),request.getHeader("Idempotency-Key"),id,input);
    }

    @GetMapping("/shifts/copy-preview")
    Object previewCopy(HttpServletRequest request, @RequestParam String day,
                       @RequestParam(defaultValue = "") String workerId, @RequestParam(defaultValue = "") String areaId) {
        return shiftCopies.preview(actor(request), day, workerId, areaId);
    }

    @PostMapping("/shifts/copy")
    Object copyShifts(HttpServletRequest request, @RequestBody ShiftCopyService.Copy input) {
        return shiftCopies.copy(actor(request), request.getHeader("Idempotency-Key"), input);
    }

    @PostMapping("/shifts/{id}/cancel")
    Map<String, String> cancelShift(HttpServletRequest request, @PathVariable String id,
                                   @RequestParam Integer version) {
        return id(directory.cancelShift(actor(request), id, version));
    }

    @PostMapping("/shifts/{id}/edit")
    Map<String, String> editShift(HttpServletRequest request, @PathVariable String id,
                                 @RequestBody DirectoryService.ShiftChange change) {
        return id(directory.editShift(actor(request), id, change));
    }

    @PostMapping("/shifts/{id}/blocks")
    Object block(HttpServletRequest request, @PathVariable String id, @RequestBody DirectoryService.BlockInput input) {
        return directory.block(actor(request),request.getHeader("Idempotency-Key"),id,input);
    }

    @PostMapping("/shifts/{id}/blocks/{blockId}/release")
    Object release(HttpServletRequest request, @PathVariable String id, @PathVariable String blockId,
                   @RequestParam Integer version) {
        return directory.release(actor(request),request.getHeader("Idempotency-Key"),id,blockId,version);
    }

    @PostMapping("/booking-slots")
    Object bookingSlots(HttpServletRequest request, @RequestBody BookingService.SlotQuery input) {
        return bookings.slots(actor(request),input);
    }

    @GetMapping("/orders/{id}/slots")
    Object orderSlots(HttpServletRequest request,@PathVariable String id,@RequestParam String day) {
        return bookings.orderSlots(actor(request),id,day);
    }

    @PostMapping("/booking-slots/series")
    Object seriesCheck(HttpServletRequest request,@RequestBody BookingService.SeriesCheck input) {
        return bookings.seriesCheck(actor(request),input);
    }

    @PostMapping("/quote")
    QuoteService.Quote quote(HttpServletRequest request, @RequestBody QuoteService.Input input) {
        Rules.role(actor(request), "ADMIN", "DISPATCH", "CUSTOMER");
        return pricing.quote(input);
    }

    @PostMapping("/quote/series")
    QuoteService.SeriesQuote seriesQuote(HttpServletRequest request,@RequestBody QuoteService.SeriesInput input) {
        Rules.role(actor(request),"ADMIN","DISPATCH","CUSTOMER");
        Rules.require(input.visits()>=2,"周期试算至少两次");
        return pricing.series(input);
    }

    @PostMapping("/orders")
    Map<String, Object> create(HttpServletRequest request, @RequestBody BookingService.Create input) {
        return bookings.create(actor(request), request.getHeader("Idempotency-Key"), input);
    }

    @GetMapping("/services/{id}/worker-scope")
    Object workerScope(HttpServletRequest request,@PathVariable String id) {
        return workerScope.read(actor(request),id);
    }

    @PostMapping("/services/{id}/worker-scope")
    Object saveWorkerScope(HttpServletRequest request,@PathVariable String id,@RequestBody ServiceWorkerScope.Edit input) {
        return workerScope.save(actor(request),id,request.getHeader("Idempotency-Key"),input);
    }

    @PostMapping("/orders/{id}/feedback")
    Object rateVisit(HttpServletRequest request,@PathVariable String id,@RequestBody VisitFeedback.Rating input) {
        return feedback.rate(actor(request),id,request.getHeader("Idempotency-Key"),input);
    }
    @PostMapping("/orders/{id}/feedback/contact")
    Object contactCustomer(HttpServletRequest request,@PathVariable String id,@RequestBody VisitFeedback.Contact input) {
        return feedback.contact(actor(request),id,request.getHeader("Idempotency-Key"),input);
    }
    @GetMapping("/orders/{id}/feedback/contacts")
    Object contactHistory(HttpServletRequest request,@PathVariable String id,@RequestParam(defaultValue="1") int page) {
        return feedback.history(actor(request),id,page);
    }
    @GetMapping("/service-feedback")
    Object feedbackQueue(HttpServletRequest request,@RequestParam(defaultValue="DUE") String filter,@RequestParam(defaultValue="1") int page) {
        return feedback.queue(actor(request),filter,page);
    }
    @GetMapping("/dispatch-attention")
    Object dispatchAttention(HttpServletRequest request) {
        return followup.attention(actor(request));
    }

    @GetMapping("/my-review-inbox")
    Object myReviewInbox(HttpServletRequest request) {
        return bookings.reviewInbox(actor(request));
    }

    @GetMapping("/orders/{id}/onsite-changes")
    Object onsiteHistory(HttpServletRequest request,@PathVariable String id,@RequestParam(defaultValue="1") int page) {
        return onsite.history(actor(request),id,page);
    }

    @PostMapping("/orders/{id}/onsite-changes")
    Object requestOnsite(HttpServletRequest request,@PathVariable String id,@RequestBody OnsiteChange.Request input) {
        return onsite.create(actor(request),id,request.getHeader("Idempotency-Key"),input);
    }

    @PostMapping("/orders/{id}/onsite-changes/decision")
    Object decideOnsite(HttpServletRequest request,@PathVariable String id,@RequestBody OnsiteChange.Decision input) {
        return onsite.decide(actor(request),id,request.getHeader("Idempotency-Key"),input);
    }

    @GetMapping("/worker-notices/unread")
    Object unreadNotices(HttpServletRequest request) { return Map.of("unread",notices.unread(actor(request))); }

    @GetMapping("/customer-notices/unread")
    Object customerUnread(HttpServletRequest request) { return Map.of("unread",customerNotices.unread(actor(request))); }

    @GetMapping("/customer-notices")
    Object customerNoticeList(HttpServletRequest request,@RequestParam(defaultValue="UNREAD") String filter,@RequestParam(defaultValue="1") int page) {
        return customerNotices.list(actor(request),filter,page);
    }
    @PostMapping("/customer-notices/read")
    Object customerRead(HttpServletRequest request,@RequestBody WorkerNotices.Mark input) {
        return customerNotices.mark(actor(request),request.getHeader("Idempotency-Key"),input);
    }

    @GetMapping("/worker-notices")
    Object workerNotices(HttpServletRequest request,@RequestParam(defaultValue="UNREAD") String filter,@RequestParam(defaultValue="1") int page) {
        return notices.list(actor(request),filter,page);
    }

    @PostMapping("/worker-notices/read")
    Object readNotices(HttpServletRequest request,@RequestBody WorkerNotices.Mark input) {
        return notices.mark(actor(request),request.getHeader("Idempotency-Key"),input);
    }

    @GetMapping("/dispatch-followup")
    Object dispatchFollowup(HttpServletRequest request, @RequestParam(defaultValue = "1") int page,
                            @RequestParam(defaultValue = "ASSIGNED") String stage, @RequestParam(defaultValue = "ALL") String timing,
                            @RequestParam(defaultValue = "") String day) {
        return followup.list(actor(request),page,stage,timing,day);
    }

    @GetMapping("/dispatch-queue")
    Object dispatchQueue(HttpServletRequest request, @RequestParam(defaultValue = "1") int page,
                         @RequestParam(defaultValue = "") String cause, @RequestParam(defaultValue = "OPEN") String window,
                         @RequestParam(defaultValue = "") String day) {
        return fulfillment.queue(actor(request), page, cause, window, day);
    }

    @GetMapping("/orders")
    Map<String, Object> orders(HttpServletRequest request, @RequestParam(defaultValue = "1") int page,
                               @RequestParam(required = false) String day, @RequestParam(required = false) String state,
                               @RequestParam(required = false) String q, @RequestParam(required = false) String payment,
                               @RequestParam(required = false) String workerId,
                               @RequestParam(defaultValue = "false") boolean itinerary,
                               @RequestParam(required = false) String from, @RequestParam(required = false) String to) {
        var user = actor(request);
        var period = from == null && to == null ? null : BookingService.ReportPeriod.of(from, to);
        return bookings.list(user, page, state, day, q, payment, workerId, itinerary, period);
    }

    @GetMapping("/orders/{id}/extra-change")
    Object extraChoices(HttpServletRequest request,@PathVariable String id) {
        return amendments.options(actor(request),id);
    }
    @PostMapping("/orders/{id}/extra-change/preview")
    Object extraPreview(HttpServletRequest request,@PathVariable String id,@RequestBody ExtraAmendment.Input input) {
        return amendments.preview(actor(request),id,input);
    }
    @PostMapping("/orders/{id}/extra-change")
    Object confirmExtras(HttpServletRequest request,@PathVariable String id,@RequestBody ExtraAmendment.Input input) {
        return amendments.confirm(actor(request),id,request.getHeader("Idempotency-Key"),input);
    }
    @GetMapping("/orders/{id}/extra-changes")
    Object extraHistory(HttpServletRequest request,@PathVariable String id,@RequestParam(defaultValue="1") int page) {
        return amendments.history(actor(request),id,page);
    }

    @GetMapping("/orders/{id}/rebook")
    Object rebook(HttpServletRequest request,@PathVariable String id) {
        return repeatBooking.prepare(actor(request),id);
    }

    @GetMapping("/orders/{id}")
    Map<String, Object> order(HttpServletRequest request, @PathVariable String id,
                              @RequestParam(defaultValue = "true") boolean includeRecords) {
        return bookings.detail(actor(request), id, includeRecords);
    }

    @GetMapping("/orders/{id}/records")
    Map<String, Object> orderRecords(HttpServletRequest request, @PathVariable String id,
                                     @RequestParam String stream, @RequestParam(defaultValue = "1") int page) {
        return bookings.records(actor(request), id, stream, page);
    }

    @GetMapping("/orders/{id}/visit-times")
    Object visitTimes(HttpServletRequest request,@PathVariable String id,@RequestParam(defaultValue="1") int page) {
        return timeLog.read(actor(request),id,page);
    }

    @GetMapping("/orders/{id}/series")
    Object orderSeries(HttpServletRequest request, @PathVariable String id) {
        return bookings.series(actor(request), id);
    }

    @GetMapping("/orders/{id}/workers")
    Object workers(HttpServletRequest request, @PathVariable String id) {
        return fulfillment.suggestedWorkers(actor(request), id);
    }

    @GetMapping("/orders/{id}/series/preview")
    Object seriesPreview(HttpServletRequest request, @PathVariable String id,@RequestParam String action,
                         @RequestParam(defaultValue="") String time,@RequestParam(required=false) String workerId) {
        return seriesChanges.preview(actor(request),id,action,time,workerId);
    }

    @GetMapping("/orders/{id}/series/extras")
    Object seriesExtraOptions(HttpServletRequest request,@PathVariable String id) {
        return seriesExtras.options(actor(request),id);
    }
    @GetMapping("/orders/{id}/series/extras/preview")
    Object seriesExtraPreview(HttpServletRequest request,@PathVariable String id,@RequestParam String extraId,@RequestParam int quantity) {
        return seriesExtras.preview(actor(request),id,extraId,quantity);
    }
    @PostMapping("/orders/{id}/series/extras")
    Object seriesExtraChange(HttpServletRequest request,@PathVariable String id,@RequestBody SeriesExtras.Change input) {
        return seriesExtras.change(actor(request),id,request.getHeader("Idempotency-Key"),input);
    }

    @PostMapping("/orders/{id}/series/change")
    Object changeSeries(HttpServletRequest request, @PathVariable String id,@RequestBody SeriesChangeService.Request input) {
        return seriesChanges.change(actor(request),id,request.getHeader("Idempotency-Key"),input);
    }

    @PostMapping("/orders/{id}/actions")
    Map<String, Object> action(HttpServletRequest request, @PathVariable String id,
                               @RequestBody FulfillmentService.Change input) {
        return fulfillment.change(actor(request), request.getHeader("Idempotency-Key"), id, input);
    }

    /** 口径为预约日期与当前状态，非期间现金流水。 */
    @GetMapping("/summary")
    Object summary(HttpServletRequest request, @RequestParam String from, @RequestParam String to) {
        var user = actor(request);
        Rules.role(user, "ADMIN", "DISPATCH", "FINANCE");
        var period = BookingService.ReportPeriod.of(from, to);
        return store.rows("""
                SELECT state,COUNT(*) AS count,SUM(amount_cent) AS booked_cent,SUM(paid_cent) AS paid_cent,
                       SUM(CASE WHEN state='DONE' THEN amount_cent-paid_cent ELSE 0 END) AS balance_cent
                FROM cleaning_order WHERE start_at>=? AND start_at<? AND (?<>'FINANCE' OR state='DONE')
                GROUP BY state ORDER BY state
                """, period.start(), period.endExclusive(), user.role());
    }

    @GetMapping("/audit")
    Object audit(HttpServletRequest request, @RequestParam(defaultValue = "1") int page) {
        Rules.role(actor(request), "ADMIN");
        Rules.require(page >= 1 && page <= 5000, "页码无效");
        return Map.of("total", store.count("SELECT COUNT(*) FROM admin_event"),
                "rows", store.rows("SELECT * FROM admin_event ORDER BY id DESC LIMIT 20 OFFSET ?", (page - 1) * 20));
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> businessError(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("error", error.getReason()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, String>> invalidBody() {
        return ResponseEntity.badRequest().body(Map.of("error", "请求格式无效，请检查输入"));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Map<String, String>> duplicate() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "记录重复或不满足数据约束"));
    }

    private Identity.Actor actor(HttpServletRequest request) {
        return identity.requireActor(request.getHeader("Authorization"));
    }

    private static Map<String, String> id(String id) {
        return Map.of("id", id);
    }

    /** 入口限流作为纵深防护；公网部署还需网关按实际客户端限速。 */
    private synchronized void throttle(String source) {
        long now = Instant.now().getEpochSecond();
        loginWindows.entrySet().removeIf(entry -> entry.getValue().start() + 60 <= now);
        var entry = loginWindows.getOrDefault(source, new LoginWindow(now, 0));
        if (entry.attempts() >= 30 || (!loginWindows.containsKey(source) && loginWindows.size() >= 4096)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "登录请求过多，请稍后再试");
        }
        loginWindows.put(source, new LoginWindow(entry.start(), entry.attempts() + 1));
    }
}
