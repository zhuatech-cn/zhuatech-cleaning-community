// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React,{useState} from "react";
import {Button,Input,List} from "@alifd/next";
import {useQuery} from "./api.js";
import {Editor,Field,Result,SelectField,Slot,dateTime,states} from "./common.jsx";
import {travelLabel} from "./travelAdvice.js";

const blocked={ON_SITE:"已到场或已开工，不能替班",EXPIRED:"预约时段已过，须先处理原单",NO_COVER:"暂无可替班人员，请先核对排班"};

/** 每张预约独立选人，必须完整交接后才能停派；修改区间不沿用之前的选择。 */
export default function ShiftCover({shift,close,onDone}) {
  const minute=new Date(Date.now()+8*3600000).toISOString().slice(0,16);
  const [start,setStart]=useState(shift.start_at>minute?shift.start_at:minute),[end,setEnd]=useState(shift.end_at);
  const [reason,setReason]=useState(""),[selected,select]=useState({}),[rev,refresh]=useState(0);
  const valid=start>=shift.start_at && end<=shift.end_at && end>start;
  const base="/shifts/"+shift.id;
  const result=useQuery(valid?base+"/cover-preview?"+new URLSearchParams({start,end}):null,rev);
  const tasks=result.data?.tasks || [];
  const complete=tasks.length>0 && tasks.every(t=>t.result==="READY" && t.candidates.some(c=>c.id===selected[t.id]));
  function retry(){select({});refresh(v=>v+1);}
  return <Editor title="替班并停派" label={"确认交接（"+tasks.length+"）"} close={close} onSuccess={onDone}
    submitDisabled={!valid || !complete || !reason.trim()} errorRevision={rev} staleMessage="班次或任务已变化，请重新核对"
    staleLabel="重新核对" onStale={retry} submit={write=>write(base+"/cover",{start,end,version:result.data.version,reason,
      choices:tasks.map(t=>({id:t.id,version:t.version,workerId:selected[t.id]}))})}>
    <p>{shift.display_name} · {shift.area_title} · {dateTime(shift.start_at)} 至 {dateTime(shift.end_at)}</p>
    <Field name="缺岗开始" required><Slot label="缺岗开始" value={start} onChange={v=>{setStart(v);select({});}}/></Field>
    <Field name="缺岗结束" required><Slot label="缺岗结束" value={end} onChange={v=>{setEnd(v);select({});}}/></Field>
    {!valid && <p role="alert">请选择班次内的有效时段。</p>}
    {valid && <Result value={result} retry={retry}>{()=> <>
      <div className="split"><h4>受影响预约（{tasks.length}）</h4><Button text type="primary" onClick={retry}>重新核对</Button></div>
      {tasks.length ? <List size="small" dataSource={tasks} renderItem={t=><List.Item key={t.id} title={t.service+" · "+t.orderNo}
        description={<>{dateTime(t.start)} 至 {dateTime(t.end)} · {states[t.state]}
          {t.result==="READY"?<div><SelectField name={"替班人员 "+t.orderNo} value={selected[t.id]||""}
              items={t.candidates.map(c=>({value:c.id,label:c.display_name+(Number(c.preferred)?" · 客户优先":"")+(c.travel_advice?" · 转场紧张":"")}))}
              onChange={v=>select(s=>({...s,[t.id]:v}))}/>
            <span className="subline">{travelLabel(t.candidates.find(c=>c.id===selected[t.id])?.travel_advice)}</span></div>
            :<div role="status">{blocked[t.result]}</div>}</>}/>} />
        : <p role="status">此时段没有在办预约，可返回班次详情直接设置停派。</p>}
    </>}</Result>}
    <Field name="内部交接说明" required><Input.TextArea aria-label="内部交接说明" value={reason} maxLength={300} onChange={setReason}/></Field>
    <p className="muted">预约整单移交，新人员须重新接单。仅原人员在所选时段停止接单。</p>
  </Editor>;
}
