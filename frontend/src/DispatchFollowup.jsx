// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
// 商业授权或定制开发请微信添加微信号zhuatech或zhuatech2进行咨询。
import React, { useEffect, useState } from "react";
import { Button, Message, Tab } from "@alifd/next";
import { Day, Grid, Heading, Pager, Result, SelectField, dateTime, options, time } from "./common.jsx";
import { useQuery } from "./api.js";
import { OrderDetail } from "./Orders.jsx";
import { followupFilter, followupGroups, followupStages, overdueStage, urgency } from "./serviceDesk.js";

const timingLabels = {ALL:"全部时段",SOON:"两小时内需跟进",EXPIRED:"时段已过"};

function FollowupList({rows,assigned,empty,open}) {
  const [folded,setFolded] = useState({});
  if (!rows.length) return <Message type="notice" title={empty}/>;
  return <section className="follow-list" aria-label="分时跟进清单">
    {followupGroups(rows).map(([key,items])=><section key={key} className="follow-group" data-timing={key}>
      <header className="work-band"><strong>{urgency[key] || "其他时段"}</strong>
        <span>本页 {items.length} 单</span>
        <Button text type="primary" aria-expanded={!folded[key]} aria-controls={"follow-"+key}
          aria-label={(folded[key]?"展开":"收起")+(urgency[key] || "其他时段")}
          onClick={()=>setFolded(state=>({...state,[key]:!state[key]}))}>{folded[key]?"展开":"收起"}</Button>
      </header>
      <div id={"follow-"+key} hidden={!!folded[key]}>{items.map(r=><article key={r.id} className="follow-entry">
        <div><strong>{r.worker_name}</strong><small>{r.area_title}</small></div>
        <div><strong>{r.service_title}</strong><small>{r.order_no}</small></div>
        <div>{dateTime(r.start_at)} 至 {r.end_at.slice(0,10)===r.start_at.slice(0,10)?r.end_at.slice(11):dateTime(r.end_at)}
          <small>{assigned?"最近派工":"接单时间"}：{time(assigned?r.assigned_at:r.accepted_at)}</small>
          {r.arrival_eta && <small>{r.arrival_eta_passed?"已过预计时间，待核实":"已出发"} · 预计 {dateTime(r.arrival_eta)} 到达</small>}</div>
        <div className="follow-actions">{r.access_issue && <small>{r.access_issue}</small>}{assigned && <small>{r.reminder_at?"已提醒 · "+time(r.reminder_at):"未提醒"}</small>}
          <Button text type="primary" onClick={()=>open(r.id)} aria-label={"办理 "+r.order_no}>办理</Button></div>
      </article>)}</div>
    </section>)}
  </section>;
}

/** 两类名单均按原订单实时查询；改派、退单、到场后不留过时的副本。 */
export default function DispatchFollowup({actor,params}) {
  const initial=followupFilter(params);
  const [stage,setStage] = useState(initial.stage), [timing,setTiming] = useState(initial.timing);
  const [day,setDay] = useState(""), [page,setPage] = useState(1);
  const [rev,setRev] = useState(0), [detail,setDetail] = useState("");
  const refresh = () => setRev(n=>n+1);
  const value = useQuery("/dispatch-followup?" + new URLSearchParams({stage,timing,day,page}), rev, 30000, Boolean(detail));
  const total = value.data?.total;
  useEffect(()=>{
    if(total !== undefined && page>1 && (page-1)*20>=total) setPage(Math.max(1,Math.ceil(total/20)));
  },[total,page]);
  const assigned = stage === "ASSIGNED";
  const [grouped,setGrouped] = useState(true);
  const empty = "没有符合条件的预约（"+followupStages[stage]+"）";
  const columns = [
    {key:"order_no", title:"预约单号 / 服务", width:215, cell:(n,i,r)=><><Button text type="primary" onClick={()=>setDetail(r.id)}>{n}</Button><span className="subline">{r.service_title}</span></>},
    {key:"start_at", title:"预约时段", width:165, cell:(n,i,r)=><>{dateTime(n)}<span className="subline">至 {dateTime(r.end_at)}</span></>},
    {key:"worker_name", title:"保洁员 / 区域", cell:(n,i,r)=><>{n}<span className="subline">{r.area_title}</span></>},
    {key:assigned?"assigned_at":"accepted_at", title:assigned?"最近派工":"接单时间", cell:time},
    {key:"timing", title:"跟进状态", cell:(v,i,r)=><>{urgency[v]}{assigned && <span className="subline">{r.reminder_at?"已提醒 · "+time(r.reminder_at):"未提醒"}</span>}
      {r.access_issue && <span className="subline">{r.access_issue}</span>}
      {r.arrival_eta && <span className="subline">{r.arrival_eta_passed?"已过预计时间，待核实 · ":""}预计到达 {dateTime(r.arrival_eta)}</span>}</>},
    {key:"id", title:"操作", width:78, cell:v=><Button text type="primary" onClick={()=>setDetail(v)}>办理</Button>},
  ];
  return <>
    <Heading title="派工跟进"><Button.Group aria-label="跟进视图">
      <Button type={grouped?"primary":"normal"} aria-pressed={grouped} onClick={()=>setGrouped(true)}>分时清单</Button>
      <Button type={grouped?"normal":"primary"} aria-pressed={!grouped} onClick={()=>setGrouped(false)}>明细列表</Button>
    </Button.Group><Button onClick={refresh}>刷新</Button></Heading>
    <Tab shape="pure" activeKey={stage} onChange={v=>{setStage(v);setTiming(followupFilter(new URLSearchParams({stage:v,timing})).timing);setPage(1);}}>
      {Object.entries(followupStages).map(([key,title])=><Tab.Item key={key} title={title}/>)}
    </Tab>
    <div className="toolbar shift-filters">
      {!overdueStage(stage) && <label>预约时段 <SelectField name="预约时段" items={options(stage==="EN_ROUTE"?{...timingLabels,ETA_PASSED:"已过预计到达时间"}:timingLabels)} value={timing} onChange={v=>{setTiming(v);setPage(1);}}/></label>}
      <label>上门日期 <Day label="上门日期" value={day} onChange={v=>{setDay(v);setPage(1);}}/></label>
      {(timing!=="ALL" || day) && <Button text type="primary" onClick={()=>{setTiming("ALL");setDay("");setPage(1);}}>重置</Button>}
    </div>
    <Result value={value} retry={refresh}>{data=><>
      {grouped ? <FollowupList rows={data.rows} assigned={assigned} empty={empty} open={setDetail}/> :
        <Grid rows={data.rows} columns={columns} min={890} empty={empty}/>}
      <Pager page={page} total={data.total} onChange={setPage}/>
    </>}</Result>
    {detail && <OrderDetail key={detail} actor={actor} id={detail} initialTab="overview" openRelated={setDetail}
      close={()=>setDetail("")} changed={refresh}/>}
  </>;
}
