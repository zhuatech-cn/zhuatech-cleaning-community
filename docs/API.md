# HTTP 接口

`GET /api/orders/{id}/series` 保持返回有序数组，并提供逐次 amount_cent、duration_min 及 extras:[{title,quantity}]。含取消历史，客户端统计有效预约金额/工时时应排除 CANCELLED。只按登录人可访问的原单推导组及客户；返回原约定，不按当前目录重算。

仅客户本人可读 `GET /api/customer-notices/unread` 和 `GET /api/customer-notices?filter=UNREAD|ALL&page=1`（每页20条）。`POST /api/customer-notices/read` 传 {ids:[…]} 与 Idempotency-Key，最多20个不同编号，混入非本人记录整批回滚。各次确认的变更显示办理时的快照，不含内部理由。看最新结果通过 accessible_order 打开本人原单。

服务地址新增可选 entryMode（UNSPECIFIED / DOORBELL / CALL / RECEPTION）和 petNotice（UNSPECIFIED / PRESENT / SEPARATED）。修改上述字段必须传当前 version；编辑时省略字段不会抹掉原值。新增或编辑可传 Idempotency-Key，重放相同正文返回原结果，冲突正文返回 409。订单详情的 entry_mode、pet_notice 是下单时快照，只对已授权客户、调度、管理员及当前获派人员可见，财务不返回。

周期加购变更：`GET /orders/{id}/series/extras`（路径统一加 /api）列出可选项目；`GET .../series/extras/preview?extraId=…&quantity=…` 逐次返回原数量、金额、原因及可办理 proposal。数量 0 表示移除。POST 到 `.../series/extras`，参数为 extraId、quantity、reason、selected:[{id,fingerprint}] 及 Idempotency-Key；所选的 1–12 次全部重算，任一失败整批回滚。仅本人、调度、管理员可办；不支持跨组或改写过去预约。

周期加购：客户、调度或管理员用 `POST /api/quote/series`，提交 serviceId、extras、visits（2–12）与 firstOnlyExtraIds（选中加购的无重复子集）。返回 first、following 两套报价、totalCent 与 fingerprint。创建时传 first.fingerprint 为 quoteFingerprint，周期 fingerprint 为 seriesFingerprint；有仅首次项目时必须同时核对两者，失配 409 后重新报价。相同频次字段也用于 `POST /api/booking-slots/series`，其 visits 每行给出实际 durationMin 和 end。未选择仅首次时，原建单调用保持兼容。

**到场后变更**：仅本人客户在 ARRIVED 提交 `POST /api/orders/{id}/onsite-changes`：version、type（CANCEL / RESCHEDULE）、reason，改约时提供 start。一次仅一份待处理申请。向同路径 `/decision` 提交当前订单 version、requestId、action（客户 WITHDRAW；调度或管理员 APPROVE / DECLINE）；调度必须填写客户可见的 note。均需 Idempotency-Key。申请、撤回及不同意不改变时段；同意与实际改约/取消在同一事务。STALE、时段冲突或待核实期间直接开工均不产生部分修改。客户/调度可分页 GET 同一申请路径；保洁员只读订单上的 onsite_pending，不可读原因。工作台 onsitePending 与 `GET /api/orders?state=ONSITE_PENDING` 同口径。

**本人任务变更**：仅保洁员可用 `GET /api/worker-notices/unread` 与 `GET /api/worker-notices?filter=UNREAD|ALL&page=1`。每页 20 条；未读条数跨页统计。只有仍对该单有权限时有 accessible_order，标记已读不会恢复原单权限。`POST /api/worker-notices/read` 传 `{"ids":[…]}` 与 Idempotency-Key，批量限本页最多 20 个不同编号。混入他人记录整批 404 回滚，已读记录重试不会改写原阅读时间。调度变更与通知同一事务写入，历史订单不补发旧消息。

**验收待办与站内提醒**：客户 `GET /api/my-review-inbox` 仅统计登录人待验收的 waiting 和本轮已提醒的 reminded。调度和管理员用 `GET /api/orders?state=REVIEW_DUE` 查询本轮完工满 24 小时、且最近 24 小时未提醒的原单，和工作台 reviewDue 同口径。原单详情 can_remind_review 为服务端判定；`POST /api/orders/{id}/actions` 使用 REMIND_REVIEW、version 和 Idempotency-Key。冷却或状态冲突返回 409，成功只登记审计及增加版本，不更改订单状态。当前轮提醒时间 review_reminded_at 只向本单客户、调度、管理员公开。

**复约人员意愿**：复约草稿返回 `previousWorkerName`（无可选原人员时为空串）。创建预约可传 `preferPreviousWorker:true`，必须同时有本人或有权代办的 `repeatSourceId`；服务器从已验收原单解析人员，不接受前端自选 ID。旧请求兼容、未选择不存意愿。原人员停用时拒绝新提交。客户与调度在订单明细可读 `preferred_worker_name`；工人及财务看不到。可派人员列表以整数 `preferred` 标记本次偏好，不改变可派判定。

**原单上门工时**：`GET /api/orders/{id}/visit-times?page=1` 返回 `rows,total,pageSize,asOf`。每次开工独立一行，含上门轮次、保洁员姓名、开始时间；同人提交验收才返回结束时间与完整分钟数。RUNNING 截至响应时刻，SUBMITTED 已提交，UNPAIRED 表示历史记录待核对。客户仅看本单已配对的轮次；在办保洁员只看本人轮次；调度及管理员可看全部，财务无权。时间戳为 Unix 毫秒。数据只读，不影响排班和账款。

**上门登记窗口**：本人保洁员查询已接或已到场订单，详情返回 `order.field_window`，包括北京时间 `arrivalOpensAt`、`startOpensAt` 与时间条件 `canArrive`、`canStart`。ARRIVE、START 写入时重新检查服务器时间、经办人、状态和版本；过早或过期均返回 409，不写办理记录。可开工仍须无入户受阻、无另一笔正在服务的单。接单、出发和登记到场为三个独立动作。

**服务评价与回访**：客户在本人已验收订单提交 `POST /api/orders/{id}/feedback`，正文 `{score,comment}`。1–5 分，每单仅一份；1–3 分必须说明问题并生成 OPEN 待办，4–5 分为 RECORDED。管理员/调度读取 `GET /api/service-feedback?filter=DUE|LATER|CLOSED&page=1`，DUE 包括未联系与已到回访时刻的单；工作台 feedbackDue 共用同一条件。

管理员/调度向 `POST /api/orders/{id}/feedback/contact` 提交当前评价 version、note（内部），RETRY 需要 nextAt（北京时间精确到分钟）；RESOLVE 需要 reply（客户可见）。每次写入须携带 Idempotency-Key。原单详情的 order.feedback 仅向本单客户、管理员和调度开放，不含内部记录。`GET /api/orders/{id}/feedback/contacts?page=1` 是单独授权的内部记录接口。回访不改订单版本、验收结果或实收金额。

**单次加购变更**：客户（限本人订单）、调度和管理员可调用 `GET /api/orders/{id}/extra-change` 取得可选项与订单版本。仅接受未到上门时刻、尚未出发且从未开工的待派／待接／待上门预约。向 `POST /api/orders/{id}/extra-change/preview` 传 `{version,extras:[{extraId,quantity}]}`（完整选择，空数组表示取消全部），返回前后金额、结束时间、项目快照和 fingerprint。持有效预览向 `POST /api/orders/{id}/extra-change` 提交相同选择、fingerprint、reason 及 Idempotency-Key。事务内重新检查价格、版本、同址占用、已派人员的班次和冲突；失败不改单。成功后记录实际差额，不登记收款。已接单变为原人员待接单。`GET /api/orders/{id}/extra-changes?page=1` 可分组查看每次变更前后的价格、数量和经办依据；保洁员不能读取金额历史。

**专项服务接单名单**：`GET /api/services/{id}/worker-scope` 仅管理员和调度可读，返回 version、restricted、workerIds 和人员姓名/启停状态。仅管理员可向同地址 POST `{version,restricted,workerIds,reason}`，须带 Idempotency-Key。不限人员传空数组；指定模式可为空（明确暂无可派人员）。成员必须是启用的保洁员，不能把已派、已接、到场或服务中的经办人排除。并发更新或遗留任务冲突返回 409，无效人员或重复 ID 返回 400。独立范围版本与管理员审计记录保留各版本名单，不改变报价或派工状态。

客户可约时间、周期核班与改约，调度候选、派工队列人数、替岗和周期派工均使用这条规则。周期派工预览的 NOT_QUALIFIED 表示人员不在服务接单范围，不等同于缺班。客户仍可按原规则提交待派申请；建议时段并非人员预留。

**地址变更防护**：地址簿返回整数 version，修改地址或切换启停时递增。网页编辑地址传 version，建预约传 addressVersion；服务器在写事务内验证，冲突返回 409，不覆盖新资料、不创建任何一期预约。旧集成不传可保持兼容，建议接入方同步升级。已下单的联系人和地址继续使用订单快照。

**再约一次**：客户、调度或管理员可读 `GET /api/orders/{id}/rebook`。来源必须是有权查看、客户仍有效的已验收单。接口不写数据，返回 sourceId、orderNo、customerId、addressId、serviceId、quantities（加购目录 ID → 数量）、notes。旧单未关联地址簿、地址或联系人变更、地址或区域停用时返回空 addressId；不按文本猜测。停用服务不带入任何加购，超出现行限购的项目不自动缩量。

用户重新选时间并确认当前报价后，走原 `POST /api/orders`，可附 repeatSourceId。服务端重新检查来源、客户与报价指纹；其他客户不能读源单或伪造关联。支持原有请求幂等、周期、地址冲突和派工约束。新单为待派工，独立计费，详情的 repeat_source_id 可回溯原单，仅向客户及运营开放。

**现场异常**：调度或管理员调用 `GET /api/dispatch-attention`，返回北京时间分钟 `asOf` 和 `counts`。计数覆盖全部预约日期，与派工跟进使用相同条件。点击某项调用 `GET /api/dispatch-followup?stage=…&timing=…`：EN_ROUTE/ETA_PASSED（在途且已过预计到达时间）、ACCESS_ISSUE/ALL（入户受阻）、STALLED/ALL（到场、无受阻标记且预约时段已结束）、OVERTIME/ALL（服务中且预约时段已结束）。后两类不接受其他 timing；均可按上门日过滤并分页。列表和计数为实时读，办理过的订单可能在两次查询之间移出。

**履约清单暂存**：当前被派保洁员对 WORKING 的单调用 `POST /api/orders/{id}/actions`，传 `action: "SAVE_CHECKS"`、当前 version、checkedItems（订单基础项目名称数组）和 checkedExtraIds（本单加购**行 ID**数组），以及 Idempotency-Key。提交的是整份选中集合，可撤销误勾；不改变服务状态、金额或履约说明。重复、未知或跨单项目返回 400，版本过期或无变化返回 409。客户不能看工作中的暂存项；提交 COMPLETE 后，本单可见角色才能查看最终快照。详情 `order.checkpoint` 含 checks.basic、checks.extras、savedAt，未保存或旧版历史单不返回此字段。每轮 START 重新计数，不删除前一轮记录。

**入户受阻**：在原 `POST /api/orders/{id}/actions` 上使用 `REPORT_ACCESS`（仅本人保洁员，已到场未开工）或 `CLEAR_ACCESS`（管理员/调度，受阻且原时段未结束）。两者均要求 version 与 Idempotency-Key。报告时 reason 只接受「未能联系到现场联系人」「无法进入服务地址」「现场尚未具备开工条件」，该分类对本单客户可见。详情与订单列表返回可空的 `access_issue`。解除并不开工；存在受阻标记的 START 返回 409。原单改约、取消自动清除当前标记，不删除 order_event 历史或创建第二张订单。

调度专用 `GET /api/dispatch-followup?stage=ACCESS_ISSUE` 按当前未解除的已到场预约筛选，支持原有日期、ALL/SOON/EXPIRED 时段及分页。ETA_PASSED 仅限在途页。

**出发与到场预估**：本人保洁员读取订单详情的 `order.eta_options`（分钟数组）。上门前两小时内至结束前，已接单且尚未出发时，可向 `POST /api/orders/{id}/actions` 发 `{action:"ON_MY_WAY",version,etaMinutes:15}`，需要 Idempotency-Key。服务端再次核对人员、订单版本、时窗和本轮记录，按服务器北京时间计算预计到达时间。未改变订单状态、时段或金额。同键同正文重放不重复登记。详情、授权订单列表、调度跟进行返回 `arrival_eta`（北京时间分钟，未登记为 null）和 `arrival_eta_passed`（服务器当前分钟已超过预估）。本次处理完毕后 ETA 清空，事件保留。

**临时替班**（ADMIN、DISPATCH）：`GET /api/shifts/{id}/cover-preview?start=...&end=...`，输入北京时间分钟精度，返回班次 version 和按预约时间排序的 tasks。READY 行包含当前可派人员及可选的转场提示；NO_COVER、ON_SITE、EXPIRED 不可办理。预览不锁位。

`POST /api/shifts/{id}/cover` 带 Idempotency-Key，正文为 `{version,start,end,reason,choices:[{id,version,workerId}]}`；choices 必须覆盖此时段全部受影响的在办订单。提交在写事务内复核原班次、任务集合、订单版本、替班人和停派状态，返回 `{changed,blockId}`。同键同正文重试返回原结果。每张单写 ASSIGN，停派及批次写 SHIFT_BLOCK、SHIFT_COVER 审计。原有解除停派接口可解除该 blockId，不会修改订单归属。

**转场提示**：`GET /orders/{id}/workers` 的候选人、带 `itinerary=true` 的授权日程行、调度/本人保洁员可见的在办订单详情，存在短转场时额外返回 `travel_advice:{thresholdMinutes,beforeMinutes,afterMinutes}`。周期 ASSIGN 预览在可派行以 `travelAdvice` 返回同一结构。前后项独立，可为空，0 表示首尾相接。对客户/财务不返回该提示，不返回相邻住址、联系人、单号或坐标。接口前缀为 `/api`。该字段不改变派工成功条件。

**周期派工**：仅 ADMIN/DISPATCH。先取 `GET /api/orders/{id}/series/preview?action=ASSIGN&workerId=...`。从锚点开始逐次显示结果；只有 READY 可选。NO_SHIFT 为无同区完整班次，BUSY 为业务占用/停派，SAME_WORKER、OTHER_WORKER 表示保留原派工，BEFORE_ANCHOR、PAST、PROTECTED 不办理。预览不锁人。提交 `POST /api/orders/{id}/series/change`，带 Idempotency-Key 和 `{action:"ASSIGN",workerId,selected:[{id,version,result:"READY"}]}`。提交时按最新排班和订单重新验证，任一失败整批回滚。每张订单记录 ASSIGN，批次在操作审计中记 SERIES_ASSIGN。订单跟进、班次占用和人员任务使用原数据。

**派工跟进**：仅管理员/调度可用 `GET /api/dispatch-followup?stage=ASSIGNED&timing=ALL&page=1`。stage 可取 ASSIGNED（已派未接单）、ACCEPTED（已接单且到了预约开始时刻、未登记到场）或 EN_ROUTE（本轮已登记出发，尚未到场，不要求预约开始时间已到）。timing 为 ALL、SOON（开始时间不晚于两小时后且尚未结束）或 EXPIRED（结束时间已到）；在途页还可选 ETA_PASSED，按全量符合条件的记录筛选后分页。day 按北京时间预约开始日筛选。每页 20 条；数据来自原预约，不创建工单副本。

原订单动作 `REMIND_ACCEPT` 需角色 ADMIN/DISPATCH、最新版本和 Idempotency-Key，仅对时段未结束的 ASSIGNED 订单开放；同一轮已提醒返回 409，同键同正文重试返回原结果。当前保洁员可在有权查看的任务及详情读取 reminder_at。历史提醒仅内部调度/管理员能在办理记录查询；客户不接收人员催办记录。

**待派队列**：管理员、调度可用 `GET /api/dispatch-queue?page=1&window=OPEN`。可选 `cause=BOOK|DECLINE|UNASSIGN|RESCHEDULE|REWORK`、`day=YYYY-MM-DD`（按北京时间预约开始日）。OPEN 按上门时间升序，EXPIRED 按已过结束时间降序；每页 20 条。返回 total、rows，行内包含订单编号、区域、服务时段、最近待派来源/说明/时间与 matched_count。人数来自与派工提交相同的班次及占用规则，不是锁位。实际派工/改期/取消仍调用原订单动作接口。

**已建周期预约**（客户限本人，管理员/调度可代办；不对财务和保洁员开放）：

- `GET /api/orders/{id}/series/preview?action=CANCEL` 或 `action=RESCHEDULE&time=14:30`。以选中订单的预约开始时间为起点；返回同组各次的 id、version、原时段、目标时段、是否已有派工及检查结果。READY、NO_CAPACITY 可办理；其余为保留/冲突原因。每次仍使用原单工时快照。
- `POST /api/orders/{id}/series/change`：请求头 Idempotency-Key，正文 `{action,time,reason,selected:[{id,version,result}]}`，所选 1–12 项，原因必填。返回 `{changed,released}`。提交时在写事务内复查权限、归属、版本、时间、地址和人力提示；409 后重新预览，无局部提交。改约回到待派工，取消不删除单据。订单和班次沿用既有状态/占用查询。

**预约空档**：`POST /api/booking-slots` 是只读查询。客户、管理员或调度传 `{customerId,addressId,serviceId,extras,day}`。客户身份取自会话，地址必须属于该客户且可用。返回 `{durationMin,starts:[]}`，时间为北京时间。每个连续空档提供最早可用分钟和其后的整点/半点；跨午夜可选，但整单必须由一个有效班次覆盖。扣除在办单、停派和本人同址已有预约。不返回人员或其他客户的信息，不锁单，不替代报价试算。

**班内停派**：`GET /api/shifts` 的每个班次增加 `blocks:[{id,start_at,end_at,kind}]`。管理员、调度调用 `POST /api/shifts/{id}/blocks`，传 `{version,start,end,kind}`，类型为 BREAK、TRAINING 或 UNAVAILABLE；`POST /api/shifts/{id}/blocks/{blockId}/release?version=N` 解除。两个写接口均需 Idempotency-Key，成功后班次版本加一。区间左闭右开；与既有在办订单、停派重叠返回 409，不自动撤回订单。保洁员只能读取自己的班次，客户不能查班内记录。临时停派不随班次复制到下周。

**改约/返工建议**：`GET /api/orders/{id}/slots?day=YYYY-MM-DD`。身份、区域、地址和工时取自可办理的原单；只排除本单原来的占用，不列出未改变的原开始时间。返回格式同单次空档查询，不开放给保洁员、财务或其他客户。

**周期逐次核对**：`POST /api/booking-slots/series`，传 customerId、addressId、serviceId、extras、start、visits（2–12）、intervalDays（7/14/28）。返回 durationMin、visits[]（start、end、status）。AVAILABLE 为可安排但未预占；NO_CAPACITY 为人力不足，仍允许人工提交待派；ADDRESS_BUSY、OUT_OF_RANGE 为需要改期的硬约束。表单提交时按真实数据重新校验。

`GET /api/shifts?day=YYYY-MM-DD&days=7` 查询从指定日期起七个北京时间自然日内有交集的有效班次（days 也可取 1）。跨日记录只返回一次。管理员、调度可看全部，保洁员只能看本人，客户与财务不可访问。

每个班次含 `tasks[]`，按时间排序，仅含同区域本人在办订单的 `order_id,order_no,service_title,state,start_at,end_at`。订单详情仍独立鉴权。未派工、待验收、已验收及已取消订单不算占用；跨日时返回完整班次及其完整任务。基础目录接口不返回任务。排班视图只读，不预留派工资源；实际派工仍由服务端事务校验。

仅管理员、调度：`GET /api/shifts/copy-preview?day=YYYY-MM-DD&workerId=&areaId=`，day 为来源周周一，人员与区域筛选可选。每条包含来源 id、version、目标起止和 status（READY、EXISTS、CONFLICT、PAST、INACTIVE）。只预览本周开始的班次，最多 200 条；超过时先缩小筛选。

`POST /api/shifts/copy` 传同样的 day、workerId、areaId 和 `selected:[{"id":"来源班次ID","version":0}]`，需 Idempotency-Key。成功返回 `{"created":1}`；选择过期或目标被占用返回 409 并整体回滚。只新增班次，不调整已有班次，不复制订单。

内部交接复用订单动作及其版本、幂等键：`VISIT_BRIEF`（调度/管理员）和 `FIELD_UPDATE`（当前获派保洁员）均传 `reason`（1–500 字符）。追加记录并递增订单版本，不改变业务状态、排班或金额。详情的 `order.visit_brief` 仅向内部获授权角色返回最近一条交底；`GET /api/orders/{id}/records?stream=handover&page=1` 分页返回交接记录。客户和财务不能读取，通用办理记录不包含交接正文。

所有路径以 `/api` 为前缀。除 `GET /health` 和 `POST /login` 外，使用 `Authorization: Bearer <token>`。金额为分；预约是北京时间 `yyyy-MM-ddTHH:mm`，审计时间戳为毫秒。错误返回 HTTP 状态和业务原因；409 要求重新加载或核对重复提交。

| 方法 / 路径 | 说明 |
| --- | --- |
| POST /login | JSON `username,password`，返回 token 与 actor |
| GET /me；POST /logout；POST /password | 当前身份、撤销会话、原密码校验改密 |
| GET /directory?day=日期；GET /addresses?customerId=ID | 基础资料、日期班次和授权地址 |
| POST /accounts；POST /accounts/{id}/active?active=true | 管理员新增账号及启停 |
| POST /areas[/{id}]、/services[/{id}]、/extras[/{id}] | 管理员维护区域、服务和加购；价格项的编辑需要版本 |
| POST /addresses[/{id}] | 地址创建/更新；客户只能维护本人地址 |
| GET /addresses?customerId=...&includeInactive=true；POST /addresses/{id}/active?active=false | 地址簿可读取停用项；客户只能启停本人地址，停用不改写历史订单 |
| POST /shifts；POST /shifts/{id}/edit；POST /shifts/{id}/cancel?version=0 | 管理员和调度新增、调整或取消班次。调整传 `version,start,end,reason`，取消需传当前版本；两者均不能让已派未结束订单失去班次覆盖。版本从指定日期的目录响应 `shifts[].version` 取得 |
| POST /quote | `serviceId,extras:[{extraId,quantity}]`，返回报价指纹、价格、工时和明细 |
| POST /orders | `customerId,addressId,serviceId,extras,quoteFingerprint,start,visits,intervalDays,note`；返回本批 `ids,seriesId` |
| GET /orders?page=1&state=&day=&q= | 订单分页、状态和时段筛选；角色限制在服务端生效 |
| GET /orders?from=YYYY-MM-DD&to=YYYY-MM-DD&state=PENDING | 工作台统计明细，起止日必须成对给出，最多 367 个自然日。按北京时间的预约开始日归属，不能叠加 day。管理员及调度可查各状态；财务仍只可查已验收订单 |
| GET /orders?day=YYYY-MM-DD&workerId=ID&itinerary=true | 管理员和调度可按保洁员查询，按当天有交集的预约时段匹配。itinerary=true 以开始时间和 ID 升序分页，不传则保留原倒序。保洁员可查本人日程但不能指定 workerId |
| GET /orders?payment=PARTIAL | 管理员和财务可按收款进度过滤已验收订单。UNPAID 未收、PARTIAL 部分实收、PAID 已收清；支持和日期、搜索词、分页组合。省略时维持原查询权限与结果 |
| GET /orders/{id}；GET /orders/{id}/workers | 详情、凭证与办理记录；调度查可派人。已派工时，候选名单只返回可改派的其他保洁员 |
| GET /orders/{id}/series | 管理员、调度和该订单所属客户查看同客户同组预约，按开始时间排序。仅返回订单 ID、编号、预约时段和状态；其他客户不能访问，保洁员和财务不开放该接口 |
| GET /orders/{id}/records?stream=events&page=1 | 详情记录分页，每页20条；stream 为 events 或 receipts，保洁员不允许访问 receipts；详情可加 includeRecords=false，仅加载主单和明细 |
| POST /orders/{id}/actions | `action,version` 和动作相应参数（见下） |
| GET /summary?from=日期&to=日期；GET /audit?page=1 | 按角色查询汇总与管理员资料审计 |

创建预约和办理动作必须提供 `Idempotency-Key`（8–64 个字母/数字/`_-`）。同一账号同一键同一请求重放返回原结果；不同内容冲突。订单决定下一合法动作，前端展示不代替后端权限。

- ASSIGN：workerId，改派需 reason；UNASSIGN、CANCEL、DECLINE：reason。
- RESCHEDULE、REWORK：start、reason；ACCEPT、ARRIVE、START：无需额外字段。
- COMPLETE：checkedItems（完整基础服务清单）、checkedExtraIds（选购明细的订单行 ID，必须逐项确认；无加项可不传）、reason（履约说明）；CONFIRM：代验收时需要 reason。先前已完成的订单不会被回写。
- RECEIPT：amountCent、channel（CASH/BANK/POS/OTHER）、reference；VOID_RECEIPT：receiptId、reason。同渠道与凭证号只能有一条有效记录，作废后允许凭原号重录。
