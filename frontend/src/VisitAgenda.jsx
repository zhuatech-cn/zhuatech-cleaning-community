// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React from "react";
import { Button, Message, Step } from "@alifd/next";
import { Status, money, today } from "./common.jsx";
import { addDays, validCalendarDay, weekOf } from "./shiftDates.js";
import { stages, stageIndex, startGroups, visitClock } from "./presentation.js";
import { travelLabel } from "./travelAdvice.js";

export function WeekNavigator({day,onDay}) {
  const now=today(), anchor=validCalendarDay(day)?day:now, days=weekOf(anchor);
  return <section className="agenda-week" aria-label="日程日期导航">
    <div className="agenda-week-head"><strong>{days[0]} 至 {days[6]}</strong>
      <Button.Group><Button size="small" onClick={()=>onDay(addDays(anchor,-7))}>上周</Button>
        <Button size="small" onClick={()=>onDay(now)}>今天</Button>
        <Button size="small" onClick={()=>onDay(addDays(anchor,7))}>下周</Button></Button.Group>
    </div>
    <div className="agenda-days">{days.map((d,i)=><Button key={d} aria-label={"查看 "+d+" 的日程"} aria-pressed={day===d}
      className={day===d?"agenda-day selected":"agenda-day"} onClick={()=>onDay(d)}>
      <span>{d===now?"今天":"周"+"一二三四五六日"[i]}</span><b>{Number(d.slice(-2))}</b>
    </Button>)}</div>
  </section>;
}

/** 相同上门时刻并列，不将不同人员的预约误画为某个人的路线。 */
export function VisitAgenda({data,day,worker,open,expired}) {
  if (!data.rows.length) return <Message type="notice" title="当前日期和筛选条件下没有预约"/>;
  return <section aria-label="上门时间线" className="visit-agenda">
    <header><strong>{day} 上门安排</strong><span className="muted">本页 {data.rows.length} 单 · 共 {data.total} 单</span></header>
    <ol className="agenda-times">{startGroups(data.rows).map(([start,rows])=><li key={start} className="agenda-time">
      <time dateTime={start}>{start.slice(0,10)!==day && <small>{start.slice(0,10)}</small>}{start.slice(11)}</time>
      <div className="agenda-run">{rows.map(r=><article key={r.id} className="agenda-visit">
        <div className="agenda-line"><Button text type="primary" onClick={()=>open(r.id)}>{r.service_title}</Button><Status value={r.state}/></div>
        <div className="agenda-meta"><span>{r.worker_name || (r.state==="PENDING"?"待安排人员":"未分配人员")} · {r.area_title}</span>
          <span>至 {visitClock(r.end_at,day)}</span></div>
        <div className="agenda-meta muted"><span>{r.order_no}</span>{!worker && <span>订单 {money(r.amount_cent)} · 已收 {money(r.paid_cent)}</span>}</div>
        {expired(r) && <span className="subline">时段已过</span>}
        {worker && r.reminder_at && !expired(r) && <span className="subline">调度已提醒接单</span>}
        {r.travel_advice && <span className="subline">{travelLabel(r.travel_advice)}</span>}
      </article>)}</div>
    </li>)}</ol>
  </section>;
}

export function OrderProgress({state,onHistory}) {
  const index=stageIndex(state);
  return <section className="order-progress" aria-label="本次服务进度">
    <div className="agenda-week-head"><strong>本次服务进度</strong><Button text type="primary" onClick={onHistory}>查看办理记录</Button></div>
    {index<0 ? <span>{state==="CANCELLED"?"预约已取消，流程已结束。":"当前状态请查看办理记录。"}</span> :
      <Step current={index} shape="dot" labelPlacement="ver" readOnly animation={false}>
        {stages.map(title=><Step.Item key={title} title={title}/>)}
      </Step>}
  </section>;
}
