// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React,{useState} from "react";
import {List,Message} from "@alifd/next";
import {useQuery} from "./api.js";
import {Pager,Result,time} from "./common.jsx";

/** 同一预约多次上门按轮次核对，等待客户验收和返工间隔均不计入服务时长。 */
export default function VisitTimeLog({id,version,role,planned}) {
  const [page,setPage]=useState(1),[rev,refresh]=useState(0);
  const query=useQuery("/orders/"+id+"/visit-times?page="+page,version+":"+rev,30000);
  return <Result value={query} retry={()=>refresh(n=>n+1)}>{data=><>
    <div className="work-band"><strong>预约工时 {planned} 分钟</strong><span>实际用时不改变本单价格</span></div>
    {data.rows.length ? <List size="small" header="上门工时记录">{data.rows.map(r=><List.Item key={r.round}
      title={(r.round===1?"首次上门":"第 "+r.round+" 次上门（返工）")+" · "+r.workerName}>
      <div>{time(r.startAt)} 开工　{r.endAt?time(r.endAt)+" 提交验收":r.state==="RUNNING"?"服务中":"记录待核对"}</div>
      <small>{r.minutes==null?"无法计算实际用时":(r.state==="RUNNING"?"截至 "+time(data.asOf)+" 已用 ":"本次用时 ")+(r.minutes===0?"不足 1 分钟":r.minutes+" 分钟")}</small>
    </List.Item>)}</List> : <Message type="notice" title={role==="CUSTOMER"?"暂无已提交验收的上门工时":"暂无上门开工记录"}/>}
    <Pager page={page} total={data.total} onChange={setPage}/>
  </>}</Result>;
}
