// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React,{useState} from "react";
import {Input,List,Message} from "@alifd/next";
import {Editor,Field,Pager,Result,SelectField,Slot,dateTime,time} from "./common.jsx";
import {SlotFinder} from "./Availability.jsx";
import {useQuery} from "./api.js";

const names={OPEN:"待核实",APPROVED:"已同意",DECLINED:"未同意",WITHDRAWN:"客户已撤回"};
const titles={ONSITE_NEW:"申请现场变更",ONSITE_APPROVE:"同意现场变更",ONSITE_DECLINE:"不同意现场变更",ONSITE_WITHDRAW:"撤回申请"};
export const changeSummary=r=>(r.change_type==="CANCEL"?"取消预约":"改约至 "+dateTime(r.proposed_start))+" · "+names[r.state];

export function OnsiteForm({order,action,close,saved,stale}) {
  const [type,setType]=useState("RESCHEDULE"),[start,setStart]=useState(order.start_at.slice(0,10)+"T"),[note,setNote]=useState("");
  const create=action==="ONSITE_NEW",withdraw=action==="ONSITE_WITHDRAW";
  const path="/orders/"+order.id+"/onsite-changes";
  return <Editor title={titles[action]} close={close} onStale={stale} onSuccess={saved}
    label={create?"提交申请":withdraw?"确认撤回":"确认处理"}
    submitDisabled={(!withdraw && !note.trim()) || (create && type==="RESCHEDULE" && !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(start))}
    submit={write=>create?write(path,{version:order.version,type,reason:note,...(type==="RESCHEDULE"?{start}:{})})
      :write(path+"/decision",{version:order.version,requestId:order.onsite_change.id,action:action.slice(7),note})}>
    {create ? <><Message type="notice" title="调度核实前保留原时段和人员，暂缓开工。"/>
      <Field name="申请事项" required><SelectField name="申请事项" value={type} onChange={setType}
        items={[{value:"RESCHEDULE",label:"改约"},{value:"CANCEL",label:"取消预约"}]}/></Field>
      {type==="RESCHEDULE" && <Field name="期望新时段" required><Slot label="期望新时段" value={start} onChange={setStart}/>
        {start.split("T")[0] && <SlotFinder key={start.split("T")[0]} orderId={order.id} input={{day:start.split("T")[0]}} start={start} onPick={setStart}/>}</Field>}</>
      :<><p>{changeSummary(order.onsite_change)}</p><p>客户申请原因：{order.onsite_change.reason}</p>
        <Message type="notice" title={action==="ONSITE_APPROVE"?"同意后按申请修改原预约并释放原派工。":"原预约时段和派工将保留。"}/></>}
    {!withdraw && <Field name={create?"申请原因":"核实说明（客户可见）"} required>
      <Input.TextArea aria-label={create?"申请原因":"核实说明"} value={note} onChange={setNote} maxLength={500}/></Field>}
  </Editor>;
}

export function OnsiteHistory({id,revision}) {
  const [page,setPage]=useState(1),[rev,refresh]=useState(0);
  const q=useQuery("/orders/"+id+"/onsite-changes?page="+page,revision+":"+rev);
  return <Result value={q} retry={()=>refresh(n=>n+1)}>{data=><>
    <List header="到场后变更申请" size="small">{data.rows.map(r=><List.Item key={r.id} title={changeSummary(r)}>
      <div>{time(r.created_at)} · {r.reason}</div>
      {r.resolved_at && <small>{time(r.resolved_at)} · {r.decision_note}</small>}
    </List.Item>)}</List><Pager total={data.total} page={page} onChange={setPage}/>
  </>}</Result>;
}
