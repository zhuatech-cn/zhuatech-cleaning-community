// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React,{useEffect,useRef,useState} from "react";
import {Button,List,Message,Tab} from "@alifd/next";
import {api,useQuery} from "./api.js";
import {Pager,Result,dateTime,time,money} from "./common.jsx";

const kinds={ASSIGNED:"新任务已分派",REASSIGNED:"原任务已改派",UNASSIGN:"原任务已撤回",ONSITE_DECLINE:"现场变更申请未获同意，原预约不变",
  CANCEL:"原预约已取消",RESCHEDULE:"原时段已改约",REWORK:"原预约需重新派工",EXTRAS_CHANGE:"加购清单已调整，请核对任务",
  CHANGE_PENDING:"客户申请现场变更，暂缓开工",CHANGE_CLEARED:"现场变更已处理，请核对原任务"};

/** 从「我的任务」查看本人的历史变更；是否还能打开单据由后端按当前派工判断。 */
export default function WorkerNotices({revision,detailOpen,openOrder,customer=false}) {
  const [expanded,expand]=useState(false),[filter,setFilter]=useState("UNREAD"),[page,setPage]=useState(1);
  const [rev,refresh]=useState(0),[busy,setBusy]=useState(false),[error,setError]=useState("");
  const lock=useRef(false);
  const version=revision+":"+rev,paused=busy||detailOpen;
  const path=customer?"/customer-notices":"/worker-notices";
  const heading=customer?"预约变更":"任务变更";
  const count=useQuery(path+"/unread",version,30000,paused);
  const list=useQuery(expanded?path+"?"+new URLSearchParams({filter,page}):null,version,30000,paused);
  const total=list.data?.total;
  useEffect(()=>{if(total!==undefined && page>1 && (page-1)*20>=total)setPage(Math.max(1,Math.ceil(total/20)));},[page,total]);
  async function mark(ids) {
    if(lock.current || !ids.length)return;
    lock.current=true;setBusy(true);setError("");
    try {await api(path+"/read",{body:{ids},key:crypto.randomUUID()});refresh(n=>n+1);}
    catch(e) {setError(e.message);}
    finally {lock.current=false;setBusy(false);}
  }
  return <section aria-label={"本人"+heading}>
    <div className="work-band"><strong>{heading}</strong>
      <span>{count.error?"未读数暂不可用":count.data?"未读 "+count.data.unread+" 条":"正在读取"}</span>
      <Button text type="primary" aria-expanded={expanded} onClick={()=>{expand(!expanded);setError("");}}>
        {expanded?"收起变更记录":"查看变更记录"}</Button></div>
    {expanded && <>
      <Tab shape="pure" activeKey={filter} onChange={v=>{setFilter(v);setPage(1);setError("");}}>
        <Tab.Item key="UNREAD" title="未读"/><Tab.Item key="ALL" title="全部变更"/>
      </Tab>
      {error && <Message type="error" title={error}/>}
      <Result value={list} retry={()=>refresh(n=>n+1)}>{data=>{
        const ids=data.rows.filter(r=>!r.seen_at).map(r=>r.id);
        return data.rows.length ? <>
          <List size="small" header={<div className="work-band"><span>{customer?"调度办理的变更，请以当前预约为准":"变更记录不替代当前派工日程"}</span>
            <Button size="small" disabled={!ids.length||busy} onClick={()=>mark(ids)}>本页标为已读</Button></div>}>
            {data.rows.map(r=><List.Item key={r.id} title={<div className="visit-notice-title">
              <strong>{(customer && r.kind==="EXTRAS_CHANGE")?"预约加购已调整":(kinds[r.kind]||heading)}</strong>
              <span>{r.order_no}</span></div>}>
              <div className="visit-notice-body">
              <div>{customer?"原时段":"关联时段"}：{dateTime(r.snapshot_start)} 至 {dateTime(r.snapshot_end)}</div>
              {customer && r.new_start && <div>调整后：{dateTime(r.new_start)} 至 {dateTime(r.new_end)}</div>}
              {customer && r.after_amount!=null && <div>本次应收：{money(r.before_amount)} → {money(r.after_amount)}</div>}
              <small>{time(r.created_at)} · {r.seen_at?"已读":"未读"}</small>
              <div className="actions">{r.accessible_order && <Button text type="primary" onClick={()=>openOrder(r.accessible_order)}>{customer?"查看当前预约":"查看当前任务"}</Button>}
                {!r.seen_at && <Button text disabled={busy} onClick={()=>mark([r.id])}>标为已读</Button>}</div></div>
            </List.Item>)}
          </List><Pager page={page} total={data.total} onChange={setPage}/>
        </> : <Message type="notice" title={(filter==="UNREAD"?"没有未读的":"暂无")+heading}/>;
      }}</Result>
    </>}
  </section>;
}
