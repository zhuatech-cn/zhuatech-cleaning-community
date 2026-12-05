// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React, { useState } from "react";
import { Button, Icon, Message } from "@alifd/next";
import { dateTime, money, Status, time } from "./common.jsx";
import { OrderProgress } from "./VisitAgenda.jsx";

/** 行内速览只读当前查询结果；办理和记录仍走原单详情的权限、版本与审计逻辑。 */
export default function OrderBriefs({data, expired, open}) {
  const [selected, select] = useState("");
  if (!data.rows.length) return <Message type="notice" title="没有符合条件的预约"/>;
  return <section className="order-briefs" aria-label="订单速览">
    <header className="work-band"><strong>预约摘要</strong><span>本页 {data.rows.length} 单 · 共 {data.total} 单</span></header>
    {data.rows.map(row=>{
      const expanded = selected === row.id;
      const panel = "brief-"+row.id;
      return <article className="order-brief" key={row.id}>
        <Button className="brief-trigger" aria-expanded={expanded} aria-controls={expanded ? panel : undefined}
          onClick={()=>select(expanded ? "" : row.id)}>
          <Icon type={expanded?"arrow-down":"arrow-right"} size="xs" aria-hidden/>
          <span className="brief-name"><strong>{row.service_title}</strong><small>{row.order_no}</small></span>
          <span className="brief-slot">{dateTime(row.start_at)}<small>{row.area_title} · {row.worker_name || "未分配人员"}</small>
            {row.arrival_eta && <small>{row.arrival_eta_passed?"已过预计时间，待核实":"已出发"} · 预计 {dateTime(row.arrival_eta)} 到达</small>}
            {row.review_reminded_at && <small>验收提醒 · {time(row.review_reminded_at)}</small>}</span>
          <Status value={row.access_issue ? "入户受阻" : row.state}/>
        </Button>
        {expanded && <div className="brief-content" id={panel}>
          <dl className="brief-facts"><div><dt>预约结束</dt><dd>{dateTime(row.end_at)}</dd></div>
            <div><dt>订单金额</dt><dd>{money(row.amount_cent)}</dd></div>
            <div><dt>已收金额</dt><dd>{money(row.paid_cent)}</dd></div></dl>
          {expired(row) && <Message shape="inline" type="warning" title="原预约时段已结束"/>}
          <OrderProgress state={row.state} onHistory={()=>open(row.id,"history")}/>
          <div className="actions"><Button type="primary" onClick={()=>open(row.id,"overview")}>打开订单</Button>
            <Button text type="primary" onClick={()=>open(row.id,"receipts")}>收款明细</Button></div>
        </div>}
      </article>;
    })}
  </section>;
}
