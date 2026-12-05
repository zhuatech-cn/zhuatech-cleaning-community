// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React, { useState } from "react";
import { Button, Checkbox, Input } from "@alifd/next";
import { useQuery } from "./api.js";
import { travelLabel } from "./travelAdvice.js";
import { Editor, Field, Grid, Result, SelectField, Text, dateTime, states } from "./common.jsx";

const checks = { READY:"可办理", NO_CAPACITY:"人力不足，改约后待派", BEFORE_ANCHOR:"早于当前次",
  PROTECTED:"当前状态不可批量办理", PAST:"原时段已开始", UNCHANGED:"时间未改变",
  OUT_OF_RANGE:"不在可预约期限内", ADDRESS_BUSY:"同址已有预约", NO_SHIFT:"没有覆盖全程的本区班次",
  NOT_QUALIFIED:"不在该服务接单名单", BUSY:"与订单或停派时段冲突", SAME_WORKER:"已派给所选人员", OTHER_WORKER:"已派给其他人员" };
const allowed = r => r.result === "READY" || r.result === "NO_CAPACITY";

/** 取消和改约均不默认勾选。变更目标时间或重新预览后必须重选，避免沿用过期的确认。 */
export default function SeriesChange({ order, action, close, saved }) {
  const move = action === "RESCHEDULE";
  const assign = action === "ASSIGN";
  const [workerId,setWorker] = useState("");
  const [clock,setClock] = useState(""), [reason,setReason] = useState("");
  const [selection,select] = useState([]), [revision,refresh] = useState(0);
  const directory = useQuery(assign?"/directory":null, revision);
  const people = (directory.data?.users || []).filter(p=>p.role_code==="WORKER" && p.active);
  const worker = people.find(p=>p.id===workerId);
  const valid = assign ? !!worker : !move || /^(?:[01]\d|2[0-3]):[0-5]\d$/.test(clock);
  const path = "/orders/"+order.id+"/series";
  const preview = useQuery(valid ? path+"/preview?"+new URLSearchParams({action,time:clock,...(assign?{workerId}:{})}) : null,revision);
  const rows = preview.data || [], ready = rows.filter(allowed);
  const chosen = ready.filter(r=>selection.includes(r.id));
  const overlap = move && chosen.some((r,i)=>chosen.slice(i+1).some(s=>s.newStart<r.newEnd && r.newStart<s.newEnd));
  function retry() {select([]);refresh(n=>n+1);}
  function toggle(id,yes) {select(ids=>yes ? [...ids,id] : ids.filter(x=>x!==id));}
  return <Editor title={assign?"安排后续保洁员":move ? "调整后续上门时间" : "取消后续预约"} close={close} label={(assign?"确认派工":move?"确认改约":"确认取消")+"（"+chosen.length+"）"}
    submitDisabled={overlap || !chosen.length || (!assign && !reason.trim())} errorRevision={revision}
    onStale={retry} staleMessage="预约已变化，请重新预览" staleLabel="重新预览" onSuccess={saved}
    submit={write=>write(path+"/change",{action,time:clock,reason,...(assign?{workerId}:{}),selected:chosen.map(({id,version,result})=>({id,version,result}))})}>
    <p>从 {dateTime(order.start_at)} 这次起，只办理勾选的预约。{assign?"保留已有派工，不调整价格或服务时段。":move?"保留各次服务日期、时长与报价，需重新派工。":"已到场、已履约和已结算的记录不变。"}</p>
    {assign && <Result value={directory} retry={retry}>{()=>people.length
      ? <Field name="保洁员" required><SelectField name="保洁员" items={people.map(p=>({value:p.id,label:p.display_name}))}
          value={worker?.id || ""} onChange={id=>{setWorker(id);select([]);}}/></Field>
      : <p role="status">暂无启用的保洁员，无法派工。</p>}</Result>}
    {move && <Field name="新的上门时刻（北京时间）" required><Text name="新的上门时刻" placeholder="例如 14:30" maxLength={5} value={clock}
      onChange={s=>{setClock(s);select([]);}} state={clock.length===5 && !valid ? "error" : undefined}/></Field>}
    {valid && <Result value={preview} retry={retry}>{()=><>
      <div className="toolbar"><Checkbox disabled={!ready.length} checked={!!ready.length && chosen.length===ready.length}
        indeterminate={!!chosen.length && chosen.length<ready.length}
        onChange={yes=>select(yes?ready.map(r=>r.id):[])}>全选可办理项</Checkbox>
        <Button text type="primary" onClick={retry}>重新预览</Button></div>
      <Grid rows={rows} min={480} columns={[
        {key:"id",title:"选择",width:68,cell:(id,i,r)=><Checkbox aria-label={"选择 "+r.orderNo} disabled={!allowed(r)}
          checked={chosen.some(x=>x.id===id)} onChange={yes=>toggle(id,yes)}/>},
        {key:"start",title:"原预约",cell:(v,i,r)=><>{dateTime(v)}{assign && <> 至 {r.end.slice(0,10)===v.slice(0,10)?r.end.slice(11):dateTime(r.end)}</>}<br/>{states[r.state]}</>},
        ...(move?[{key:"newStart",title:"调整后时段",cell:(v,i,r)=>allowed(r) ? <>{dateTime(v)}<br/>至 {dateTime(r.newEnd)}</> : "—"}]:[]),
        {key:"result",title:"检查结果",cell:(v,i,r)=><>{checks[v]}{r.travelAdvice && <span className="subline">{travelLabel(r.travelAdvice)}</span>}{allowed(r)&&r.assigned && <><br/>将释放派工</>}</>},
      ]}/>
      <p role="status">{assign?"已选 "+chosen.length+" 次，派给："+worker?.display_name:"已选 "+chosen.length+" 次，其中 "+chosen.filter(r=>r.assigned).length+" 次将释放原派工。"}</p>
      {overlap && <p className="shift-warning" role="alert">所选预约的新时段相互重叠，请分开调整。</p>}
    </>}</Result>}
    {!assign && <Field name="办理原因" required><Input.TextArea aria-label="批量办理原因" value={reason} onChange={setReason} maxLength={300}/></Field>}
  </Editor>;
}
