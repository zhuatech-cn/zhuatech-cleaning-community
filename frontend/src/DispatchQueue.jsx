// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
// 商业授权或定制开发请微信添加微信号zhuatech或zhuatech2进行咨询。
import React, { useEffect, useState } from "react";
import { Button, Tab } from "@alifd/next";
import { useQuery } from "./api.js";
import { Day, Grid, Heading, Pager, Result, SelectField, dateTime, options, time } from "./common.jsx";
import { OrderDetail } from "./Orders.jsx";
import { validCalendarDay } from "./shiftDates.js";
import { queueLanes } from "./workQueue.js";
import WorkerScope from "./WorkerScope.jsx";

const causes = {BOOK:"新预约", DECLINE:"保洁员退单", UNASSIGN:"调度撤回", RESCHEDULE:"预约改期", REWORK:"返工复派"};

/** 直接办理原预约；区域与日期随缺人订单带入排班日历。 */
export default function DispatchQueue({ actor, params }) {
  const [windowType, setWindow] = useState(params.get("window")==="EXPIRED"?"EXPIRED":"OPEN");
  const [cause, setCause] = useState(Object.hasOwn(causes,params.get("cause")) ? params.get("cause") : "");
  const [day, setDay] = useState(validCalendarDay(params.get("day")) ? params.get("day") : "");
  const initialPage = Number(params.get("page"));
  const [page, setPage] = useState(Number.isInteger(initialPage) && initialPage>=1 && initialPage<=5000 ? initialPage : 1);
  const [rev, setRev] = useState(0), [detail, setDetail] = useState("");
  const refresh = () => setRev(n => n + 1);
  const result = useQuery("/dispatch-queue?" + new URLSearchParams({window:windowType,cause,day,page}), rev);
  const total = result.data?.total;
  useEffect(() => {
    if (total !== undefined && page > 1 && (page - 1) * 20 >= total) setPage(Math.max(1,Math.ceil(total / 20)));
  }, [total,page]);
  const expired = windowType === "EXPIRED";
  const [board,setBoard] = useState(true);
  const [scope,inspectScope]=useState(null);
  const scopeLink=row=>Number(row.restricted_workers)===1 && <Button text type="primary"
    onClick={()=>inspectScope({id:row.service_id,title:row.service_title})}>专项名单</Button>;
  function checkShifts(row) {
    history.replaceState(history.state,"","#dispatch-queue?" + new URLSearchParams({window:windowType,cause,day,page}));
    location.hash = "shifts?" + new URLSearchParams({day:row.start_at.slice(0,10),area:row.area_id});
  }
  const columns = [
    {key:"order_no", title:"预约单号", width:175, cell:(v,i,row) => <Button text type="primary" onClick={() => setDetail(row.id)}>{v}</Button>},
    {key:"start_at", title:"预约时段", width:168, cell:(v,i,row) => <>{dateTime(v)}<br/><small className="muted">至 {dateTime(row.end_at)}</small></>},
    {key:"service_title", title:"服务 / 区域", width:140, cell:(v,i,row) => <>{v}<br/><small className="muted">{row.area_title}</small></>},
    {key:"cause", title:"待派来源", width:118, cell:(v,i,row) => <>{causes[v]}<br/><small className="muted">{time(row.queued_at)}</small></>},
    {key:"note", title:"办理原因", cell:(v,i,row) => row.cause === "BOOK" ? "—" : v},
    {key:"matched_count", title:"人员匹配", width:110, cell:(v,i,row) => <>{expired ? "时段已过" : Number(v) ? v+" 人可派" : "暂无可派人员"}{scopeLink(row)}</>},
    {key:"id", title:"操作", width:145, cell:(v,i,row) => <div className="actions">
      <Button text type="primary" onClick={() => setDetail(v)}>办理</Button>
      {!expired && !Number(row.matched_count) && <Button text type="primary" onClick={() => checkShifts(row)}>查排班</Button>}
    </div>},
  ];
  return <>
    <Heading title="待派队列"><Button.Group aria-label="队列视图">
      <Button aria-pressed={board} type={board?"primary":"normal"} onClick={()=>setBoard(true)}>分派看板</Button>
      <Button aria-pressed={!board} type={board?"normal":"primary"} onClick={()=>setBoard(false)}>明细列表</Button>
    </Button.Group><Button onClick={refresh}>刷新</Button></Heading>
    <Tab shape="pure" activeKey={windowType} onChange={v=>{setWindow(v);setPage(1);}}>
      <Tab.Item key="OPEN" title="待派预约" /><Tab.Item key="EXPIRED" title="已过期未派" />
    </Tab>
    <div className="toolbar shift-filters">
      <label>来源 <SelectField name="待派来源" clear value={cause} items={options(causes)} onChange={v=>{setCause(v);setPage(1);}} /></label>
      <label>上门日期 <Day label="上门日期" value={day} onChange={v=>{setDay(v);setPage(1);}} /></label>
      {(cause || day) && <Button text type="primary" onClick={()=>{setCause("");setDay("");setPage(1);}}>清除筛选</Button>}
    </div>
    <Result value={result} retry={refresh}>{data => <>
      {board ? <div className="dispatch-board" aria-label="分派看板">
        {queueLanes(data.rows,expired).map(lane=><section key={lane.key} className={"dispatch-lane "+lane.key} aria-label={lane.label}>
          <header className="work-band"><strong>{lane.label}</strong><span>本页 {lane.rows.length} 单</span></header>
          {lane.rows.length ? lane.rows.map(row=><article className="dispatch-entry" key={row.id}>
            <div className="dispatch-entry-title"><strong>{row.service_title}</strong>
              <span>{lane.key==="ready" ? row.matched_count+" 人可派" : causes[row.cause]}</span></div>
            <div>{dateTime(row.start_at)} 至 {row.start_at.slice(0,10)===row.end_at.slice(0,10)?row.end_at.slice(11):dateTime(row.end_at)}</div>
            <div className="muted">{row.area_title} · {row.order_no}</div>
            <div className="muted">入队：{time(row.queued_at)}{lane.key==="ready" && " · "+causes[row.cause]}</div>
            {row.cause!=="BOOK" && row.note && <div>办理原因：{row.note}</div>}
            <div className="actions"><Button text type="primary" onClick={()=>setDetail(row.id)}>办理</Button>{scopeLink(row)}
              {lane.key==="uncovered" && <Button text type="primary" onClick={()=>checkShifts(row)}>查排班</Button>}</div>
          </article>) : <p className="queue-empty">本页没有此类预约</p>}
        </section>)}
      </div> : <Grid rows={data.rows} columns={columns} min={1050} empty={expired ? "没有符合条件的过期未派预约" : "没有符合条件的待派预约"} />}
      <Pager page={page} total={data.total} onChange={setPage} />
    </>}</Result>
    {scope && <WorkerScope service={scope} close={()=>inspectScope(null)}/>}
    {detail && <OrderDetail key={detail} actor={actor} id={detail} initialTab="overview" close={()=>setDetail("")}
      changed={refresh} openRelated={setDetail} />}
  </>;
}
