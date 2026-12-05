// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React, { useState } from "react";
import {
  Button,
  Checkbox,
  Drawer,
  Input,
  List,
  Message,
  Progress,
  Tab,
} from "@alifd/next";
import { useQuery } from "./api.js";
import { SlotFinder } from "./Availability.jsx";
import SeriesChange from "./SeriesChange.jsx";
import SeriesExtras from "./SeriesExtras.jsx";
import {propertyVisit} from "./propertyVisit.js";
import {seriesOverview} from "./seriesOverview.js";
import { travelLabel } from "./travelAdvice.js";
import Booking, {RepeatForm} from "./Booking.jsx";
import ExtraChange, {ExtraHistory} from "./ExtraChange.jsx";
import {ContactForm,FeedbackInfo,RatingForm} from "./FeedbackPanel.jsx";
import OrderBriefs from "./OrderBriefs.jsx";
import VisitTimeLog from "./VisitTimeLog.jsx";
import WorkerNotices from "./WorkerNotices.jsx";
import {OnsiteForm,OnsiteHistory,changeSummary} from "./OnsiteChange.jsx";
import { OrderProgress, VisitAgenda, WeekNavigator } from "./VisitAgenda.jsx";
import {
  actions,
  cents,
  channels,
  dateTime,
  Day,
  Editor,
  Field,
  Grid,
  Heading,
  money,
  options,
  Pager,
  Result,
  SelectField,
  Slot,
  states,
  Status,
  Text,
  time,
  today,
} from "./common.jsx";

const beforeArrival = ["PENDING", "ASSIGNED", "ACCEPTED"];
const paymentLabels = { UNPAID: "未收款", PARTIAL: "部分收款", PAID: "已收清" };
const balance = (order) => money(order.amount_cent - order.paid_cent);
const paymentLabel = (order) =>
  paymentLabels[order.paid_cent === 0 ? "UNPAID" : order.paid_cent < order.amount_cent ? "PARTIAL" : "PAID"];
const canSchedule = (role) => ["ADMIN", "DISPATCH", "CUSTOMER"].includes(role);
const missedSlot = (order) =>
  order.slot_expired && [...beforeArrival, "ARRIVED"].includes(order.state);
function available(actor, o) {
  const staff = ["ADMIN", "DISPATCH"].includes(actor.role);
  if (o.state==="ARRIVED" && o.onsite_pending) {
    if (staff) return ["ONSITE_APPROVE","ONSITE_DECLINE",...(o.access_issue&&!missedSlot(o)?["CLEAR_ACCESS"]:[])];
    if (actor.role==="CUSTOMER") return ["ONSITE_WITHDRAW"];
    if (actor.role==="WORKER") return o.access_issue?[]:["REPORT_ACCESS"];
  }
  if (o.state==="ARRIVED" && actor.role==="CUSTOMER") return ["ONSITE_NEW"];
  if (missedSlot(o)) {
    if (
      staff ||
      (actor.role === "CUSTOMER" && beforeArrival.includes(o.state))
    ) {
      return ["RESCHEDULE", "CANCEL"];
    }
    if (actor.role === "WORKER" && o.state === "ASSIGNED") return ["DECLINE"];
    if (actor.role === "WORKER" && o.state === "ARRIVED" && !o.access_issue) return ["REPORT_ACCESS"];
    return [];
  }
  if (actor.role === "WORKER")
    return (
      {
        ASSIGNED: ["ACCEPT", "DECLINE"],
        ACCEPTED: [...(o.eta_options?.length ? ["ON_MY_WAY"] : []), ...(o.field_window?.canArrive ? ["ARRIVE"] : [])],
        ARRIVED: o.access_issue ? [] : [...(o.field_window?.canStart ? ["START"] : []),"REPORT_ACCESS"],
        WORKING: ["SAVE_CHECKS","COMPLETE"],
      }[o.state] || []
    );
  if (beforeArrival.includes(o.state) && canSchedule(actor.role)) {
    return [
      ...(staff ? ["ASSIGN", ...(o.worker_id ? ["UNASSIGN"] : [])] : []),
      ...(staff && o.state === "ASSIGNED" && !o.reminder_at ? ["REMIND_ACCEPT"] : []),
      "RESCHEDULE",
      "CANCEL",
    ];
  }
  if (o.state === "ARRIVED" && staff) return [...(o.access_issue?["CLEAR_ACCESS"]:[]),"RESCHEDULE", "CANCEL"];
  if (o.state === "REVIEW" && canSchedule(actor.role))
    return [...(staff && o.can_remind_review ? ["REMIND_REVIEW"] : []),"CONFIRM", "REWORK"];
  if (
    o.state === "DONE" &&
    o.paid_cent < o.amount_cent &&
    ["ADMIN", "FINANCE"].includes(actor.role)
  )
    return ["RECEIPT"];
  return [];
}

export default function Orders({
  actor,
  directory,
  schedule = false,
  initialState = "",
  initialDay = "",
  initialWorker = "",
  report = null,
}) {
  const [draft, setDraft] = useState({
    q: "",
    payment: "",
    workerId: initialWorker,
    state: initialState,
    day: initialDay || (schedule ? today() : ""),
  });
  const [filters, apply] = useState(draft),
    [page, setPage] = useState(1),
    [rev, refresh] = useState(0);
  const [create, setCreate] = useState(false),
    [id, setId] = useState(""),
    [initialTab, setInitialTab] = useState("overview");
  const result = useQuery(
    "/orders?" + new URLSearchParams({
      ...filters, ...report, page,
      itinerary: Boolean(filters.day && (schedule || actor.role === "WORKER")),
    }),
    rev,
    ["WORKER","CUSTOMER"].includes(actor.role) ? 30000 : 0, Boolean(id || create),
  );
  const worker = actor.role === "WORKER";
  const [view, setView] = useState("agenda");
  const hasAgenda = schedule || (worker && !!filters.day);
  const showAgenda = hasAgenda && !!filters.day && view === "agenda";
  const finance = actor.role === "FINANCE";
  const hasBriefs = !schedule && !report && canSchedule(actor.role);
  const inbox=useQuery(actor.role==="CUSTOMER"?"/my-review-inbox":null,rev,30000,Boolean(id || create));
  const [briefs, setBriefs] = useState(true);
  const change = (name, value) => setDraft((x) => ({ ...x, [name]: value }));
  function search(next) {
    setPage(1);
    apply(next);
    refresh((x) => x + 1);
  }
  return (
    <>
      <Heading
        title={
          schedule
            ? "派工日程"
            : worker
              ? "我的任务"
              : actor.role === "CUSTOMER"
                ? "我的预约"
                : actor.role === "FINANCE"
                  ? "收款台账"
                  : "预约订单"
        }
      >
        {hasBriefs && <Button.Group aria-label="预约视图">
          <Button aria-pressed={briefs} type={briefs?"primary":"normal"} onClick={()=>setBriefs(true)}>订单速览</Button>
          <Button aria-pressed={!briefs} type={!briefs?"primary":"normal"} onClick={()=>setBriefs(false)}>明细列表</Button>
        </Button.Group>}
        {hasAgenda && <Button.Group aria-label="日程视图">
          <Button aria-pressed={showAgenda} type={showAgenda?"primary":"normal"} onClick={()=>{
            setView("agenda");
            if (!filters.day) {const next={...draft,day:draft.day||today()};setDraft(next);search(next);}
          }}>时间线</Button>
          <Button aria-pressed={!showAgenda} type={!showAgenda?"primary":"normal"} onClick={()=>setView("table")}>列表</Button>
        </Button.Group>}
        {report && <Button onClick={() => { location.hash = "dashboard?" + new URLSearchParams(report); }}>
          返回工作台
        </Button>}
        {!schedule && !report && canSchedule(actor.role) && (
          <Button type="primary" onClick={() => setCreate(true)}>
            新建预约
          </Button>
        )}
      </Heading>
      {(worker || actor.role==="CUSTOMER") && <WorkerNotices customer={actor.role==="CUSTOMER"} revision={rev}
        detailOpen={Boolean(id || create)} openOrder={v=>{setInitialTab("overview");setId(v);}}/>}
      {actor.role==="CUSTOMER" && (inbox.error
        ? <Message type="warning" title="验收待办暂不可用"><Button text type="primary" onClick={()=>refresh(x=>x+1)}>重试</Button></Message>
        : inbox.data?.waiting>0 && <div className="work-band"><strong>待我验收 {inbox.data.waiting} 单</strong>
          <span>{inbox.data.reminded>0?"其中 "+inbox.data.reminded+" 单收到验收提醒":"请核对已提交的服务清单"}</span>
          <Button text type="primary" onClick={()=>{
            const f={state:"REVIEW",q:"",day:"",payment:"",workerId:""}; setDraft(f);search(f);
          }}>查看待验收预约</Button></div>)}
      {report && <p className="hint">统计区间：{report.from} 至 {report.to}（按预约开始日期）</p>}
      <section className="toolbar" aria-label="订单筛选">
        <Text
          name="单号或服务名称"
          placeholder="单号 / 服务名称"
          value={draft.q}
          onChange={(v) => change("q", v)}
          onPressEnter={() => search(draft)}
        />
        <SelectField
          name={finance ? "收款进度" : "状态"}
          value={finance ? draft.payment : draft.state}
          onChange={(v) => change(finance ? "payment" : "state", v)}
          items={options(finance ? paymentLabels : !schedule && !report && ["ADMIN","DISPATCH"].includes(actor.role)
            ? {...states,REVIEW_DUE:"待提醒验收（满24小时）",ONSITE_PENDING:"到场变更待核实"} : states)}
          clear
        />
        {!report && <Day
          label="预约日期"
          value={draft.day}
          onChange={(v) => change("day", v)}
        />}
        {schedule && (
          <SelectField
            name="保洁员" value={draft.workerId} clear
            onChange={(v) => change("workerId", v)}
            items={directory.users.filter((u) => u.role_code === "WORKER").map((u) => ({
              value: u.id,
              label: u.display_name + " · " + u.username + (u.active ? "" : "（已停用）"),
            }))}
          />
        )}
        <Button type="primary" onClick={() => search(draft)}>
          查询
        </Button>
        <Button
          onClick={() => {
            const d = { state: "", payment: "", workerId: "", day: schedule ? today() : "", q: "" };
            setDraft(d);
            search(d);
          }}
        >
          重置
        </Button>
        <Button onClick={() => refresh((x) => x + 1)}>刷新</Button>
      </section>
      {hasAgenda && <WeekNavigator day={filters.day} onDay={day=>{
        const next={...draft,day};setDraft(next);search(next);
      }}/>}
      <Result value={result} retry={() => refresh((x) => x + 1)}>
        {(data) => (
          <>
            {hasBriefs && briefs ? <OrderBriefs data={data} expired={missedSlot}
              open={(orderId,section)=>{setInitialTab(section);setId(orderId);}}/> :
              showAgenda ? <VisitAgenda data={data} day={filters.day} worker={worker} open={setId} expired={missedSlot}/> : <>
            <div className="desktop-only">
              <Grid
                rows={data.rows}
                columns={[
                  {
                    key: "order_no",
                    title: "预约单号 / 服务",
                    cell: (v, i, x) => (
                      <>
                        <Button text type="primary" onClick={() => setId(x.id)}>
                          {v}
                        </Button>
                        <span className="subline">{x.service_title}</span>
                      </>
                    ),
                  },
                  {
                    key: "start_at",
                    title: "预约时段",
                    cell: (v, i, x) => (
                      <>
                        {dateTime(v)}
                        <span className="subline">至 {dateTime(x.end_at)}</span>
                      </>
                    ),
                  },
                  { key: "area_title", title: "区域" },
                  {
                    key: "worker_name",
                    title: "保洁员",
                    cell: (v) => v || "—",
                  },
                  {
                    key: "state",
                    title: finance ? "收款进度" : "状态",
                    cell: (v, i, x) => (
                      <>
                        <Status value={finance ? paymentLabel(x) : v} />
                        {x.travel_advice && <span className="subline">{travelLabel(x.travel_advice)}</span>}
                        {worker && x.reminder_at && !missedSlot(x) && <span className="subline">调度已提醒接单</span>}
                        {missedSlot(x) && (
                          <span className="subline">时段已过</span>
                        )}
                      </>
                    ),
                  },
                  ...(!worker
                    ? [
                        { key: "amount_cent", title: "订单金额", cell: money },
                        { key: "paid_cent", title: "已收", cell: money },
                        ...(finance ? [{ key: "balance", title: "待收余额", cell: (_, i, x) => balance(x) }] : []),
                      ]
                    : []),
                  {
                    key: "id",
                    title: "操作",
                    cell: (v) => (
                      <Button text type="primary" onClick={() => setId(v)}>
                        详情
                      </Button>
                    ),
                  },
                ]}
              />
            </div>
            <div className="mobile-only">
              {data.rows.length ? (
                data.rows.map((x) => (
                  <article className="mobile-row" key={x.id}>
                    <div className="split">
                      <Button text type="primary" onClick={() => setId(x.id)}>
                        {x.service_title}
                      </Button>
                      <Status value={finance ? paymentLabel(x) : x.state} />
                    </div>
                    <p>
                      {dateTime(x.start_at)}{(schedule || worker) && " 至 " + dateTime(x.end_at)} · {x.area_title}
                      {missedSlot(x) && " · 时段已过"}
                      {worker && x.reminder_at && !missedSlot(x) && " · 调度已提醒接单"}
                    </p>
                    {x.travel_advice && <p>{travelLabel(x.travel_advice)}</p>}
                    <div className="split">
                      <span className="muted">
                        {worker ? x.order_no : finance ? "待收 " + balance(x) + " · 已收 " + money(x.paid_cent) : money(x.amount_cent)}
                      </span>
                      <Button onClick={() => setId(x.id)}>详情</Button>
                    </div>
                  </article>
                ))
              ) : (
                <Message type="notice" title="暂无记录" />
              )}
            </div>
            </>}
            <Pager
              page={page}
              total={data.total}
              size={data.pageSize}
              onChange={setPage}
            />
          </>
        )}
      </Result>
      {create && (
        <Booking
          actor={actor}
          directory={directory}
          close={() => setCreate(false)}
          onSaved={(r) => {
            setDraft({ q: "", state: "", day: "" });
            search({ q: "", state: "", day: "" });
            setInitialTab(r.ids.length > 1 ? "series" : "overview");
            setId(r.ids[0]);
          }}
        />
      )}
      {id && (
        <OrderDetail
          key={id}
          actor={actor}
          id={id}
          initialTab={initialTab}
          close={() => {
            setId("");
            setInitialTab("overview");
          }}
          openRelated={(relatedId) => {
            setInitialTab("overview");
            setId(relatedId);
          }}
          changed={() => refresh((x) => x + 1)}
        />
      )}
    </>
  );
}

export function OrderDetail({ actor, id, close, changed, initialTab, openRelated }) {
  const [seriesNotice,setSeriesNotice] = useState("");
  const [rev, refresh] = useState(0),
    [action, setAction] = useState(""),
    [receiptId, setReceipt] = useState(""),
    [receiptSource, setReceiptSource] = useState(null),
    [tab, setTab] = useState(initialTab);
  const result = useQuery("/orders/" + id + "?includeRecords=false", rev, ["WORKER","CUSTOMER"].includes(actor.role) ? 30000 : 0, Boolean(action));
  const canVoid = ["ADMIN", "FINANCE"].includes(actor.role);
  function openVoid(id) {
    setReceipt(id);
    setAction("VOID_RECEIPT");
  }
  function openReentry(row) {
    setReceiptSource(row);
    setAction("RECEIPT");
  }
  return (
    <Drawer
      visible
      className="cleaning-order-drawer"
      title={result.data?.order.service_title || "预约详情"}
      width="min(810px, 100vw)"
      shouldLockScroll
      onClose={action ? undefined : close}
      closeMode={action ? [] : ["close", "esc"]}
    >
      <Result value={result} retry={() => refresh((x) => x + 1)}>
        {({ order: o, lines }) => {
          const ops = available(actor, o),
            worker = actor.role === "WORKER";
          const extras = lines.filter((line) => line.item_type === "EXTRA");
          return (
            <>
              <div className="split detail-title">
                <span>{o.order_no}</span>
                <Status value={o.state} />
              </div>
              {o.travel_advice && <Message type="warning" title={travelLabel(o.travel_advice)}>
                <Button text type="primary" onClick={()=>{
                  close();
                  location.hash=(worker?"tasks":"schedule")+"?"+new URLSearchParams({day:o.start_at.slice(0,10),...(worker?{}:{workerId:o.worker_id})});
                }}>查看当日日程</Button>
              </Message>}
              {o.arrival_eta && <Message type={o.arrival_eta_passed?"warning":"notice"} title={"保洁员已登记出发 · 预计 "+dateTime(o.arrival_eta)+" 到达"}>
                {o.arrival_eta_passed?"已过预计时间，尚未登记到场。":"人工预估，尚未登记到场。"}</Message>}
              {worker && !missedSlot(o) && o.field_window && (
                (o.state==="ACCEPTED" && !o.field_window.canArrive) ||
                (o.state==="ARRIVED" && !o.field_window.canStart && !o.access_issue)
              ) && <Message type="notice" title={o.state==="ACCEPTED"?"尚未到登记到场时间":"已到场，等待预约开始"}>
                {dateTime(o.state==="ACCEPTED"?o.field_window.arrivalOpensAt:o.field_window.startOpensAt)} 起可{o.state==="ACCEPTED"?"登记到场":"开始服务"}。
                <Button text type="primary" onClick={()=>refresh(x=>x+1)}>刷新状态</Button>
              </Message>}
              {o.reminder_at && !missedSlot(o) && <Message type="notice" title={worker
                ? "调度提醒：请确认能否上门，接单或退单。" : "已向当前保洁员提醒接单"}>{time(o.reminder_at)}</Message>}
              {o.state==="REVIEW" && o.review_reminded_at && <Message type="notice" title={actor.role==="CUSTOMER"
                ? "请核对本次服务并验收；如有未达标项，可申请返工。" : "已在客户预约中提醒验收"}>{time(o.review_reminded_at)}</Message>}
              {o.onsite_pending && <Message type="warning" title="客户变更申请待核实，暂缓开工。">
                {o.onsite_change && <>{changeSummary(o.onsite_change)} · {o.onsite_change.reason}</>}</Message>}
              <div className="actions detail-actions">
                {o.state==="DONE" && canSchedule(actor.role) && <Button type="primary" onClick={()=>setAction("REBOOK")}>再约一次</Button>}
                {o.state==="DONE" && actor.role==="CUSTOMER" && !o.feedback && <Button onClick={()=>setAction("RATE_VISIT")}>评价本次保洁</Button>}
                {o.can_amend_extras && <Button onClick={()=>setAction("ADJUST_EXTRAS")}>调整本次加购</Button>}
                {o.access_issue && <Message type="warning" title={"入户受阻 · "+o.access_issue}>尚未开始服务，等待调度核实。</Message>}
                {ops.map((x, i) => (
                  <Button
                    key={x}
                    type={i === 0 ? "primary" : "normal"}
                    warning={[
                      "CANCEL",
                      "REWORK",
                      "UNASSIGN",
                      "DECLINE",
                    ].includes(x)}
                    onClick={() => {
                      setReceiptSource(null);
                      setAction(x);
                    }}
                  >
                    {x === "ASSIGN" && o.worker_id ? "改派" : actions[x]}
                  </Button>
                ))}
              </div>
              {missedSlot(o) && (
                <Message
                  type="warning"
                  shape="inline"
                  title="原预约时段已结束，须改约后才能派工或开工。"
                />
              )}
              {o.state === "ARRIVED" && !worker && !o.onsite_pending && ops.length > 0 && (
                <Message
                  type="notice"
                  shape="inline"
                  title={actor.role==="CUSTOMER"?"已到场未开工。变更申请须调度核实，同意后才修改预约。":"已到场未开工。改约会释放当前派工，取消会关闭预约。"}
                />
              )}
              <Tab shape="pure" activeKey={tab} onChange={setTab}>
                <Tab.Item title="预约与服务" key="overview">
                  <OrderProgress state={o.state} onHistory={()=>setTab("history")}/>
                  <dl className="details">
                    <dt>预约时段</dt>
                    <dd>
                      {dateTime(o.start_at)} 至 {dateTime(o.end_at)}（
                      {o.duration_min} 分钟）
                    </dd>
                    <dt>服务区域</dt>
                    <dd>{o.area_title}</dd>
                    <dt>服务地址</dt>
                    <dd>{o.address_text}</dd>
                    <dt>联系人</dt>
                    <dd>
                      {o.contact_name} · {o.phone}
                    </dd>
                    {propertyVisit(o) && <><dt>本次上门约定</dt><dd>{propertyVisit(o)}</dd></>}
                    <dt>保洁员</dt>
                    <dd>{o.worker_name || "未分配"}</dd>
                    {o.preferred_worker_name && <><dt>客户人员偏好</dt><dd>优先安排 {o.preferred_worker_name}</dd></>}
                    <dt>预约备注</dt>
                    <dd>{o.customer_note || "—"}</dd>
                    {o.repeat_source_id && <><dt>再次预约来源</dt><dd><Button text type="primary" onClick={()=>openRelated(o.repeat_source_id)}>查看原预约</Button></dd></>}
                    {o.visit_brief && <><dt>最新上门交底</dt><dd>{o.visit_brief}</dd></>}
                    <dt>履约说明</dt>
                    <dd>{o.work_note || "—"}</dd>
                    {o.checkpoint && <><dt>本次清单进度</dt><dd>
                      <VisitChecks order={o} extras={extras}/>
                    </dd></>}
                    <dt>验收标准</dt>
                    <dd>{o.checklist}</dd>
                    {extras.length > 0 && (
                      <>
                        <dt>加购验收</dt>
                        <dd>
                          {extras.map((line) => extraLabel(line)).join("\n")}
                        </dd>
                      </>
                    )}
                    {!worker && (
                      <>
                        <dt>订单金额</dt>
                        <dd>
                          {money(o.amount_cent)}，已收 {money(o.paid_cent)}
                        </dd>
                      </>
                    )}
                  </dl>
                  <Grid
                    rows={lines.map((x, i) => ({
                      ...x,
                      id: x.id || String(i),
                    }))}
                    min={360}
                    columns={[
                      { key: "title", title: "基础服务 / 加购" },
                      { key: "quantity", title: "数量" },
                      { key: "unit_min", title: "单项分钟" },
                      ...(!worker
                        ? [{ key: "unit_cent", title: "单价", cell: money }]
                        : []),
                    ]}
                  />
                </Tab.Item>
                {o.series_size > 1 && (
                  <Tab.Item
                    title={"同组预约（" + o.series_size + "）"}
                    key="series"
                  >
                    {tab === "series" && (
                      <>
                        <div className="toolbar">
                          {["ADMIN","DISPATCH"].includes(actor.role) && <Button type="primary" onClick={()=>setAction("SERIES_ASSIGN")}>安排后续保洁员</Button>}
                          <Button onClick={()=>setAction("SERIES_MOVE")}>调整后续上门时间</Button>
                          <Button onClick={()=>setAction("SERIES_EXTRAS")}>调整后续加购</Button>
                          <Button warning onClick={()=>setAction("SERIES_CANCEL")}>取消后续预约</Button>
                        </div>
                        {seriesNotice && <Message type="success" shape="inline" title={seriesNotice}/>}
                        <SeriesOrders id={id} openRelated={openRelated} />
                      </>
                    )}
                  </Tab.Item>
                )}
                {o.extra_change_count>0 && <Tab.Item title={"加购变更（"+o.extra_change_count+"）"} key="extraHistory">
                  {tab==="extraHistory" && <ExtraHistory id={id} revision={rev}/>}</Tab.Item>}
                {o.state==="DONE" && canSchedule(actor.role) && <Tab.Item title="服务评价" key="quality">
                  {tab==="quality" && <FeedbackInfo order={o} actor={actor} onAction={setAction} revision={rev}/>}</Tab.Item>}
                <Tab.Item title="办理记录" key="history">
                  {tab === "history" && (
                    <OrderRecords
                      id={id}
                      stream="events"
                      columns={[
                        { key: "gmt_create", title: "时间", cell: time },
                        { key: "actor_name", title: "经办人" },
                        {
                          key: "action_code",
                          title: "操作",
                          cell: (v) => actions[v] || v,
                        },
                        { key: "note", title: "说明" },
                      ]}
                    />
                  )}
                </Tab.Item>
                {o.onsite_change && <Tab.Item title="现场变更" key="onsite">
                  {tab==="onsite" && <OnsiteHistory id={id} revision={rev}/>}</Tab.Item>}
                {actor.role!=="FINANCE" && <Tab.Item title="上门工时" key="visitTimes">
                  {tab==="visitTimes" && <VisitTimeLog key={id} id={id} version={o.version} role={actor.role} planned={o.duration_min}/>}
                </Tab.Item>}
                {["ADMIN", "DISPATCH", "WORKER"].includes(actor.role) && (
                  <Tab.Item title="内部交接" key="handover">
                    {tab === "handover" && <>
                      <p className="hint">仅调度、管理员和本单保洁员可见。请勿记录门禁密码等敏感信息。</p>
                      {((worker && ["ACCEPTED", "ARRIVED", "WORKING"].includes(o.state)) ||
                        (!worker && ["PENDING", "ASSIGNED", "ACCEPTED", "ARRIVED", "WORKING"].includes(o.state))) && (
                        <Button type="primary" onClick={() => setAction(worker ? "FIELD_UPDATE" : "VISIT_BRIEF")}>
                          {worker ? actions.FIELD_UPDATE : actions.VISIT_BRIEF}
                        </Button>
                      )}
                      <OrderRecords id={id} stream="handover" columns={[
                        { key: "gmt_create", title: "时间", cell: time },
                        { key: "actor_name", title: "经办人" },
                        { key: "action_code", title: "类别", cell: (v) => v === "VISIT_BRIEF" ? "上门交底" : "现场反馈" },
                        { key: "note", title: "交接内容" },
                      ]} />
                    </>}
                  </Tab.Item>
                )}
                {!worker && (
                  <Tab.Item title="收款明细" key="receipts">
                    {tab === "receipts" && (
                      <OrderRecords
                        id={id}
                        stream="receipts"
                        min={710}
                        onVoid={canVoid ? openVoid : undefined}
                        onReentry={
                          canVoid && o.paid_cent < o.amount_cent
                            ? openReentry
                            : undefined
                        }
                        columns={[
                          {
                            key: "gmt_create",
                            title: "登记时间",
                            width: 135,
                            cell: time,
                          },
                          {
                            key: "channel",
                            title: "方式",
                            width: 88,
                            cell: (v) => channels[v] || v,
                          },
                          { key: "reference_no", title: "凭证号" },
                          {
                            key: "amount_cent",
                            title: "金额",
                            width: 94,
                            cell: money,
                          },
                          {
                            key: "voided_at",
                            title: "状态",
                            width: 86,
                            cell: (v) => (
                              <Status value={v ? "已作废" : "已登记"} />
                            ),
                          },
                          {
                            key: "void_reason",
                            title: "作废原因",
                            cell: (v) => v || "—",
                          },
                          ...(canVoid
                            ? [
                                {
                                  key: "id",
                                  title: "操作",
                                  width: 104,
                                  cell: (v, i, x) =>
                                    x.voided_at ? (
                                      x.reference_in_use ? (
                                        "已重录"
                                      ) : o.paid_cent < o.amount_cent ? (
                                        <Button
                                          text
                                          type="primary"
                                          onClick={() => openReentry(x)}
                                        >
                                          重新登记
                                        </Button>
                                      ) : (
                                        "—"
                                      )
                                    ) : (
                                      <Button
                                        text
                                        warning
                                        onClick={() => openVoid(v)}
                                      >
                                        作废登记
                                      </Button>
                                    ),
                                },
                              ]
                            : []),
                        ]}
                      />
                    )}
                  </Tab.Item>
                )}
              </Tab>
              {action.startsWith("ONSITE_") ? <OnsiteForm action={action} order={o} close={()=>setAction("")}
                stale={()=>{setAction("");refresh(n=>n+1);changed();}} saved={()=>{setAction("");refresh(n=>n+1);changed();setTab("onsite");}}/> :
                action==="RATE_VISIT" ? <RatingForm id={id} close={()=>setAction("")} saved={()=>{refresh(n=>n+1);changed();setTab("quality");}}/> :
                action==="QUALITY_CONTACT" ? <ContactForm order={o} close={()=>setAction("")} saved={()=>{refresh(n=>n+1);changed();}}
                  stale={()=>{setAction("");refresh(n=>n+1);changed();}}/> :
                action==="ADJUST_EXTRAS" ? <ExtraChange id={id} actor={actor} close={()=>setAction("")}
                saved={()=>{refresh(n=>n+1);changed();setTab("extraHistory");}}/> :
                action==="REBOOK" ? <RepeatForm actor={actor} sourceId={id} close={()=>setAction("")}
                onSaved={r=>{setAction("");changed();openRelated(r.ids[0]);}}/> :
                action==="SERIES_EXTRAS" ? <SeriesExtras order={o} actor={actor} close={()=>setAction("")} saved={r=>{
                  setSeriesNotice("已调整 "+r.changed+" 次预约的加购，"+r.reaccept+" 次需保洁员重新接单。");
                  refresh(n=>n+1);changed();
                }}/> :
                action.startsWith("SERIES_") ? <SeriesChange order={o} action={action==="SERIES_ASSIGN"?"ASSIGN":action==="SERIES_MOVE"?"RESCHEDULE":"CANCEL"}
                close={()=>setAction("")} saved={r=>{
                  setSeriesNotice(action==="SERIES_ASSIGN"?"已派工 "+r.changed+" 次，可在派工跟进查看接单情况。":"已办理 "+r.changed+" 次预约，释放 "+r.released+" 次原派工。");
                  refresh(n=>n+1);changed();
                }}/> : action && (
                <OrderAction
                  order={o}
                  extras={extras}
                  action={action}
                  actor={actor}
                  receiptId={receiptId}
                  receiptSource={receiptSource}
                  close={() => setAction("")}
                  stale={() => {
                    setAction("");
                    refresh((x) => x + 1);
                    changed();
                  }}
                  saved={() => {
                    refresh((x) => x + 1);
                    changed();
                    if (["DECLINE"].includes(action)) close();
                  }}
                />
              )}
            </>
          );
        }}
      </Result>
    </Drawer>
  );
}

const extraLabel = (line) => line.title + " × " + line.quantity;

/** 同组订单列表支持回看单笔详情；批量操作在上方独立确认。 */
function SeriesOrders({ id, openRelated }) {
  const [rev, refresh] = useState(0);
  const [filter,setFilter]=useState("ALL");
  const result = useQuery("/orders/" + id + "/series", rev);
  return (
    <Result value={result} retry={() => refresh((v) => v + 1)}>
      {(rows) => {
        const group=seriesOverview(rows,filter);
        return <>
        <p className="work-band"><strong>未取消 {group.active} 次</strong><span>预约金额 {money(group.cents)} · 计划服务 {group.minutes} 分钟</span></p>
        <Button.Group aria-label="周期预约筛选">
          {[["ALL","全部",rows.length],["EXTRAS","有加购",group.withExtras],["CANCELLED","已取消",group.cancelled]].map(([value,label,count])=>
            <Button key={value} size="small" type={filter===value?"primary":"normal"} aria-pressed={filter===value}
              onClick={()=>setFilter(value)}>{label}（{count}）</Button>)}
        </Button.Group>
        <List
          dataSource={group.shown}
          emptyContent="没有符合当前筛选的预约"
          renderItem={(row) => (
            <List.Item
              key={row.id}
              title={
                <div className="split">
                  <div>
                    {row.id === id ? (
                      <span>{row.order_no} · 当前订单</span>
                    ) : (
                      <Button
                        text
                        type="primary"
                        onClick={() => openRelated(row.id)}
                      >
                        {row.order_no}
                      </Button>
                    )}
                  </div>
                  <Status value={row.state} />
                </div>
              }
              description={
                <><div>{dateTime(row.start_at)} 至 {dateTime(row.end_at)}
                  {row.worker_name ? " · 保洁员："+row.worker_name : row.state==="PENDING" ? " · 待安排保洁员" : ""}</div>
                  <div>预约金额 {money(row.amount_cent)} · 计划 {row.duration_min} 分钟{row.state==="CANCELLED"?" · 不计入合计":""}</div>
                  <div>加购：{row.extras?.length?row.extras.map(extraLabel).join("、"):"无"}</div></>
              }
            />
          )}
        /></>;
      }}
    </Result>
  );
}

/** 记录与订单走相同的鉴权，不一次加载完整账单历史。 */
function OrderRecords({ id, stream, columns, min, onVoid, onReentry }) {
  const [page, setPage] = useState(1),
    [revision, refresh] = useState(0);
  const result = useQuery(
    "/orders/" + id + "/records?" + new URLSearchParams({ stream, page }),
    revision,
  );
  return (
    <Result value={result} retry={() => refresh((v) => v + 1)}>
      {({ rows, total, pageSize }) => (
        <>
          <div className="desktop-only">
            <Grid rows={rows} min={min} columns={columns} />
          </div>
          <div className="mobile-only">
            <List
              className="order-record-list"
              dataSource={rows}
              emptyContent="暂无记录"
              renderItem={(row) =>
                stream === "receipts" ? (
                  <List.Item
                    key={row.id}
                    title={
                      <div className="split">
                        <span>{money(row.amount_cent)}</span>
                        <Status value={row.voided_at ? "已作废" : "已登记"} />
                      </div>
                    }
                    description={
                      <>
                        <div>
                          {time(row.gmt_create)} ·{" "}
                          {channels[row.channel] || row.channel}
                        </div>
                        <div>凭证号：{row.reference_no}</div>
                        {row.voided_at && (
                          <div>作废原因：{row.void_reason}</div>
                        )}
                        {!row.voided_at && onVoid && (
                          <Button text warning onClick={() => onVoid(row.id)}>
                            作废登记
                          </Button>
                        )}
                        {row.voided_at &&
                          onReentry &&
                          !row.reference_in_use && (
                            <Button
                              text
                              type="primary"
                              onClick={() => onReentry(row)}
                            >
                              重新登记
                            </Button>
                          )}
                        {row.voided_at && !!row.reference_in_use && (
                          <div>已重录</div>
                        )}
                      </>
                    }
                  />
                ) : (
                  <List.Item
                    key={row.id}
                    title={actions[row.action_code] || row.action_code}
                    description={
                      <>
                        <div>
                          {time(row.gmt_create)} · {row.actor_name}
                        </div>
                        <div>{row.note}</div>
                      </>
                    }
                  />
                )
              }
            />
          </div>
          <Pager page={page} total={total} size={pageSize} onChange={setPage} />
        </>
      )}
    </Result>
  );
}

function VisitChecks({order,extras}) {
  const {checks,savedAt}=order.checkpoint;
  const items=[...order.checklist.split("\n").map(title=>({title,done:checks.basic.includes(title)})),
    ...extras.map(row=>({title:extraLabel(row),done:checks.extras.includes(row.id)}))];
  const done=items.filter(x=>x.done).length;
  return <section className="visit-checks" aria-label="本次服务清单">
    <strong>已勾选 {done} / {items.length} 项</strong>
    <Progress percent={Math.round(done*100/items.length)} size="small" hasBorder={false} showInfo={false}/>
    <ul>{items.map((x,i)=><li key={i}>{x.title}<span>{x.done?"已勾选":"未勾选"}</span></li>)}</ul>
    <small>{time(savedAt)} 保存</small>
  </section>;
}

function OrderAction({
  order: o,
  extras,
  action,
  actor,
  receiptId,
  receiptSource,
  close,
  saved,
  stale,
}) {
  const [workerId, setWorker] = useState(""),
    [start, setStart] = useState(o.start_at);
  const [reason, setReason] = useState(""),
    [checkedItems, setChecks] = useState(o.checkpoint?.checks.basic ?? []),
    [checkedExtraIds, setCheckedExtras] = useState(o.checkpoint?.checks.extras ?? []);
  const checklistAction=["SAVE_CHECKS","COMPLETE"].includes(action);
  const sameSet=(left,right)=>left.length===right.length && left.every(x=>right.includes(x));
  const [etaMinutes,setEtaMinutes] = useState(null);
  const [amount, setAmount] = useState(
      receiptSource ? "" : ((o.amount_cent - o.paid_cent) / 100).toFixed(2),
    ),
    [channel, setChannel] = useState(receiptSource?.channel || "BANK"),
    [reference, setRef] = useState(receiptSource?.reference_no || "");
  const [rev, refresh] = useState(0);
  const workers = useQuery(
    action === "ASSIGN" ? "/orders/" + o.id + "/workers" : null,
    rev,
  );
  const reasonNeeded =
    [
      "UNASSIGN",
      "CANCEL",
      "RESCHEDULE",
      "REWORK",
      "DECLINE",
      "COMPLETE",
      "VOID_RECEIPT",
      "VISIT_BRIEF",
      "FIELD_UPDATE",
    ].includes(action) ||
    (action === "ASSIGN" && !!o.worker_id) ||
    (action === "CONFIRM" && actor.role !== "CUSTOMER");
  return (
    <Editor
      title={
        receiptSource && action === "RECEIPT"
          ? "重新登记线下收款"
          : action === "ASSIGN" && o.worker_id
            ? "改派"
            : actions[action]
      }
      close={close}
      onSuccess={saved}
      onStale={stale}
      label={action==="SAVE_CHECKS"?"保存进度":"确认"}
      submitDisabled={(action==="SAVE_CHECKS" && sameSet(checkedItems,o.checkpoint?.checks.basic ?? []) && sameSet(checkedExtraIds,o.checkpoint?.checks.extras ?? [])) ||
        (action==="COMPLETE" && (!reason.trim() || checkedItems.length!==o.checklist.split("\n").length || checkedExtraIds.length!==extras.length)) ||
        (action==="REPORT_ACCESS" && !reason) || (action === "ASSIGN" && !workers.data?.some(x=>x.id===workerId)) ||
        (action === "ON_MY_WAY" && !o.eta_options?.includes(etaMinutes))}
      submit={(write) =>
        write("/orders/" + o.id + "/actions", {
          action,
          version: o.version,
          ...(action==="ON_MY_WAY" ? {etaMinutes} : {}),
          workerId,
          start,
          reason,
          checkedItems,
          ...(checklistAction && extras.length
            ? { checkedExtraIds }
            : {}),
          amountCent: action === "RECEIPT" ? cents(amount) : null,
          channel,
          reference,
          receiptId: action === "VOID_RECEIPT" ? receiptId : null,
        })
      }
    >
      {action==="REPORT_ACCESS" && <Field name="受阻原因" required>
        <SelectField name="受阻原因" value={reason} onChange={setReason}
          items={["未能联系到现场联系人","无法进入服务地址","现场尚未具备开工条件"].map(label=>({label,value:label}))}/>
        <p className="hint">原因将显示在客户预约中。报告后由调度处理，不会取消预约或收费。</p>
      </Field>}
      {action==="CLEAR_ACCESS" && <p>已与现场核实，可以入户？确认后由保洁员自行登记开工，不会自动开始服务。</p>}
      {action === "ON_MY_WAY" && <Field name="预计多久到达" required>
        <div className="actions" aria-label="预计多久到达">{o.eta_options.map(m=><Button key={m} htmlType="button"
          type={etaMinutes===m?"primary":"normal"} aria-pressed={etaMinutes===m} onClick={()=>setEtaMinutes(m)}>{m} 分钟</Button>)}</div>
        <p className="hint">确认后，客户和调度可在原预约中看到预计到达时间。到达后仍须登记到场。</p>
      </Field>}
      {action === "ASSIGN" && (
        <Field name="可派保洁员" required>
          <Result value={workers} retry={() => refresh((x) => x + 1)}>
            {(rows) =>
              rows.length ? (
                <><SelectField
                  name="可派保洁员"
                  value={workerId}
                  onChange={setWorker}
                  items={rows.map((x) => ({ value: x.id, label: x.display_name + (Number(x.preferred)?" · 客户优先":"") + (x.travel_advice?" · 转场紧张":"") }))}
                />
                  {o.preferred_worker_name && <p className="hint">客户希望优先安排 {o.preferred_worker_name}。{rows.some(x=>Number(x.preferred))?
                    "请按当日安排选择。":"该人员不在当前可选名单，可选择其他保洁员。"}</p>}
                  {rows.find(x=>x.id===workerId)?.travel_advice && <Message shape="inline" type="warning"
                    title={travelLabel(rows.find(x=>x.id===workerId).travel_advice)} />}
                </>
              ) : (
                <Message
                  type="notice"
                  title="该时段无可派人员，请核对服务接单范围、区域、排班及占用，或改约。"
                />
              )
            }
          </Result>
        </Field>
      )}
      {["RESCHEDULE", "REWORK"].includes(action) && (
        <Field name="新预约（北京时间）" required>
          <Slot label="新预约" value={start} onChange={setStart} />
          {start.split("T")[0] && <SlotFinder key={start.split("T")[0]} orderId={o.id}
            input={{day:start.split("T")[0]}} start={start} onPick={setStart}/>}
        </Field>
      )}
      {checklistAction && (
        <>
          {action==="SAVE_CHECKS" && <p className="hint">可分次勾选或更正。保存不会完工；全部完成后，再提交客户验收。</p>}
          <Field name="基础服务验收" required={action==="COMPLETE"}>
            <Checkbox.Group
              aria-label="基础服务验收"
              value={checkedItems}
              onChange={setChecks}
              direction="ver"
              dataSource={o.checklist
                .split("\n")
                .map((x) => ({ value: x, label: x }))}
            />
          </Field>
          {extras.length > 0 && (
            <Field name="加购服务验收" required={action==="COMPLETE"}>
              <Checkbox.Group
                aria-label="加购服务验收"
                value={checkedExtraIds}
                onChange={setCheckedExtras}
                direction="ver"
                dataSource={extras.map((line) => ({
                  value: line.id,
                  label: extraLabel(line),
                }))}
              />
            </Field>
          )}
        </>
      )}
      {reasonNeeded && (
        <Field name={action === "COMPLETE" ? "履约说明" : "办理说明"} required>
          <Input.TextArea
            aria-label={action === "COMPLETE" ? "履约说明" : "办理说明"}
            value={reason}
            onChange={setReason}
            maxLength={500}
          />
        </Field>
      )}
      {action === "RECEIPT" && (
        <>
          <Message
            type="notice"
            title={
              "待收 " +
              money(o.amount_cent - o.paid_cent) +
              "。登记实际收款，不会发起支付。"
            }
          />
          <Field name="实收金额（元）" required>
            <Text name="实收金额" value={amount} onChange={setAmount} />
          </Field>
          <Field name="收款方式" required>
            <SelectField
              name="收款方式"
              value={channel}
              onChange={setChannel}
              items={options(channels)}
            />
          </Field>
          <Field name="线下凭证号" required>
            <Text
              name="线下凭证号"
              value={reference}
              onChange={setRef}
              maxLength={80}
            />
          </Field>
        </>
      )}
      {action === "VOID_RECEIPT" && (
        <Message
          type="warning"
          title="只更正系统内的收款记录，不退回已收款项。"
        />
      )}
      {action === "REMIND_ACCEPT" && <p>向{o.worker_name}的「我的任务」发送接单提醒？本次派工仅提醒一次，不会变更预约或班次。</p>}
      {action==="REMIND_REVIEW" && <p>在客户的「我的预约」内提醒验收？不发送短信，不代客户确认或收款；24 小时内不重复提醒。</p>}
      {!reasonNeeded && !["ASSIGN", "RECEIPT","REMIND_ACCEPT","REMIND_REVIEW","ON_MY_WAY","REPORT_ACCESS","CLEAR_ACCESS"].includes(action) && (
        <p>
          确认对 {o.order_no} 执行「{actions[action]}」？
        </p>
      )}
    </Editor>
  );
}
