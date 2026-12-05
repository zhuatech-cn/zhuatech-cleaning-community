// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React,{useState} from "react";
import {Button,Dialog,Input,Message,Radio,Select} from "@alifd/next";
import {Editor,Field,Result} from "./common.jsx";
import {useQuery} from "./api.js";

/** 从资料维护与待派队列复用一个名单视图，客户和保洁员不读取职员名单。 */
export default function WorkerScope({service,users,close,saved}) {
  const [rev,reload]=useState(0);
  const value=useQuery("/services/"+service.id+"/worker-scope",rev);
  if(users && value.data) return <ScopeEditor key={rev} service={service} users={users} scope={value.data}
    close={close} saved={saved} refresh={()=>reload(n=>n+1)}/>;
  return <Dialog visible title={service.title+" · 接单范围"} onClose={close} footer={<Button onClick={close}>关闭</Button>}>
    <Result value={value} retry={()=>reload(n=>n+1)}>{data=><>
      <strong>{data.restricted?"限指定保洁员":"不限人员"}</strong>
      {data.restricted ? (data.workers.length ? <ul>{data.workers.map(w=><li key={w.id}>{w.display_name}{w.active?"":"（已停用）"}</li>)}</ul>
        : <Message type="notice" title="当前没有指定人员，本服务暂无可派人员"/>) : <p>按班次、区域和时段匹配。</p>}
    </>}</Result></Dialog>;
}

function ScopeEditor({service,users,scope,close,saved,refresh}) {
  const [limited,setLimited]=useState(scope.restricted),[ids,setIds]=useState(scope.workerIds),[reason,setReason]=useState("");
  const workers=users.filter(w=>w.role_code==="WORKER" && w.active);
  const invalid=limited && ids.some(id=>!workers.some(w=>w.id===id));
  const changed=limited!==scope.restricted || (limited && (ids.length!==scope.workerIds.length || ids.some(id=>!scope.workerIds.includes(id))));
  return <Editor title={service.title+" · 接单范围"} close={close} onSuccess={saved}
    onStale={refresh} staleLabel="重新载入名单" staleMessage="接单范围已更新，请刷新"
    submitDisabled={!changed || invalid || !reason.trim()}
    submit={write=>write("/services/"+service.id+"/worker-scope",{version:scope.version,restricted:limited,workerIds:limited?ids:[],reason})}>
    <Field name="派工规则"><Radio.Group aria-label="派工规则" value={limited?"LIST":"ALL"}
      onChange={v=>setLimited(v==="LIST")} dataSource={[{value:"ALL",label:"不限人员"},{value:"LIST",label:"指定保洁员"}]}/></Field>
    {limited && <Field name="可接单保洁员"><Select mode="multiple" showSearch aria-label="可接单保洁员"
      placeholder="搜索姓名或账号" value={ids} onChange={v=>setIds(v??[])}
      dataSource={users.filter(w=>w.role_code==="WORKER" && (w.active || ids.includes(w.id))).map(w=>({
        value:w.id,label:w.display_name+" · "+w.username+(w.active?"":"（已停用）")}))}/>
      {invalid && <Message type="warning" shape="inline" title="请移除已停用人员再保存"/>}
      {!ids.length && <Message type="warning" shape="inline" title="名单为空时，本服务不会推荐任何保洁员"/>}</Field>}
    <Field name="调整原因" required><Input.TextArea value={reason} aria-label="调整原因" onChange={setReason} maxLength={200}/></Field>
  </Editor>;
}
