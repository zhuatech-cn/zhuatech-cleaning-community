// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React,{useState} from "react";
import {Button,Checkbox,Input,List,NumberPicker} from "@alifd/next";
import {useQuery} from "./api.js";
import {Editor,Field,Grid,Result,SelectField,dateTime,money} from "./common.jsx";

/** 单项差量变更：表格仅比较该项，多选不默认触及其他日期或其他服务。 */
export default function SeriesExtras({order,actor,close,saved}) {
  const [item,setItem]=useState(""),[qty,setQty]=useState(1),[reason,setReason]=useState("");
  const [ids,select]=useState([]),[revision,refresh]=useState(0);
  const path="/orders/"+order.id+"/series/extras";
  const options=useQuery(path,revision), ready=!!item && Number.isInteger(qty) && qty>=0 && qty<=20;
  const preview=useQuery(ready?path+"/preview?"+new URLSearchParams({extraId:item,quantity:qty}):null,revision);
  const rows=preview.data || [], available=rows.filter(r=>r.proposal), chosen=available.filter(r=>ids.includes(r.id));
  const diff=chosen.reduce((sum,r)=>sum+r.proposal.afterAmount-r.amountCent,0);
  function reload(){select([]);refresh(v=>v+1);}
  function choose(row,checked){select(old=>checked?[...old,row.id]:old.filter(x=>x!==row.id));}
  return <Editor title="调整后续加购" close={close} onSuccess={saved} errorRevision={revision}
    submitDisabled={!chosen.length || !reason.trim()} label={"确认变更（"+chosen.length+"）"}
    onStale={reload} staleMessage="预约或报价已变化，请重新核对" staleLabel="重新预览"
    submit={write=>write(path,{extraId:item,quantity:qty,reason,selected:chosen.map(r=>({id:r.id,fingerprint:r.proposal.fingerprint}))})}>
    <p className="hint">从 {dateTime(order.start_at)} 这次起，只修改勾选预约的指定项目。其他加购保持不变。</p>
    <Result value={options} retry={reload}>{(data)=>data.length?<div className="actions">
      <Field name="加购项目" required><SelectField name="加购项目" value={item}
        items={data.map(x=>({value:x.id,label:x.title}))} onChange={v=>{select([]);setItem(v);}}/></Field>
      <Field name="调整后数量" required><span hidden id="series-extra-qty-name">调整后数量</span>
        <NumberPicker min={0} max={20} precision={0} aria-labelledby="series-extra-qty-name"
          value={qty} onChange={v=>{select([]);setQty(v);}}/></Field>
    </div>:<p role="status">本组服务没有可调整的加购。</p>}</Result>
    {ready && <Result value={preview} retry={reload}>{()=><>
      <div className="toolbar"><Checkbox checked={available.length>0 && chosen.length===available.length}
        indeterminate={chosen.length>0 && chosen.length<available.length} disabled={!available.length}
        onChange={v=>select(v?available.map(r=>r.id):[])}>全选可办理项</Checkbox>
        <Button text type="primary" onClick={reload}>重新预览</Button></div>
      <div className="desktop-only"><Grid rows={rows} min={530} columns={[
        {key:"id",title:"选择",width:64,cell:(id,i,r)=><Checkbox aria-label={"选择 "+r.orderNo} disabled={!r.proposal}
          checked={!!r.proposal && ids.includes(id)} onChange={v=>choose(r,v)}/>},
        {key:"start",title:"上门时间",cell:dateTime},
        {key:"currentQty",title:"份数／应收",cell:(v,i,r)=><>{v} 份{r.proposal && " → "+qty+" 份"}<br/>
          {money(r.amountCent)}{r.proposal && " → "+money(r.proposal.afterAmount)}</>},
        {key:"message",title:"检查结果",cell:(v,i,r)=><>{v}{r.proposal && <small className="subline">
          至 {dateTime(r.proposal.afterEnd)}{r.proposal.mustAccept?" · 须重新接单":""}</small>}</>},
      ]}/></div>
      <div className="mobile-only"><List size="small" dataSource={rows} renderItem={r=><List.Item key={r.id}
        title={<Checkbox checked={!!r.proposal && ids.includes(r.id)} disabled={!r.proposal}
          onChange={v=>choose(r,v)} aria-label={"选择 "+r.orderNo}>{dateTime(r.start)}</Checkbox>}
        description={<div className="visit-notice-body">
          <div>{r.currentQty} 份{r.proposal?" → "+qty+" 份":""} · {money(r.amountCent)}{r.proposal?" → "+money(r.proposal.afterAmount):""}</div>
          <div>{r.proposal?"调整后至 "+dateTime(r.proposal.afterEnd):r.message}{r.proposal?.mustAccept?" · 须重新接单":""}</div>
        </div>}/>} /></div>
      <p role="status">已选 {chosen.length} 次；应收合计{diff>=0?"增加":"减少"} {money(Math.abs(diff))}。
        {qty===0?"所选项目将从勾选预约移除。":""}</p>
    </>}</Result>}
    <Field name={actor.role==="CUSTOMER"?"调整原因":"客户确认依据"} required><Input.TextArea aria-label="调整依据" maxLength={200}
      value={reason} onChange={setReason}/></Field>
  </Editor>;
}
