// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React,{useEffect,useRef,useState} from "react";
import {Button,Dialog,Input,List,Message} from "@alifd/next";
import {api,useQuery} from "./api.js";
import {Editor,Field,Pager,Result,dateTime,money,time} from "./common.jsx";
import ExtraSelector from "./ExtraSelector.jsx";

export default function ExtraChange({id,actor,close,saved}) {
  const [rev,refresh]=useState(0);
  const value=useQuery("/orders/"+id+"/extra-change",rev);
  if(!value.data) return <Dialog visible title="调整本次加购" onClose={close} footer={<Button onClick={close}>关闭</Button>}>
    <Result value={value} retry={()=>refresh(n=>n+1)}>{()=>null}</Result></Dialog>;
  return <AmendForm key={rev} id={id} actor={actor} options={value.data} close={close} saved={saved} reload={()=>refresh(n=>n+1)}/>;
}

function AmendForm({id,actor,options,close,saved,reload}) {
  const {choices,version}=options;
  const [qty,setQty]=useState(()=>Object.fromEntries(choices.map(x=>[x.id,x.quantity])));
  const [reason,setReason]=useState(""),[proposal,setProposal]=useState(null),[error,setError]=useState(""),[busy,setBusy]=useState(false);
  const generation=useRef(0);
  useEffect(()=>()=>{generation.current++;},[]);
  const path="/orders/"+id+"/extra-change";
  const selections=choices.filter(x=>qty[x.id]>0).map(x=>({extraId:x.id,quantity:qty[x.id]}));
  const changed=choices.some(x=>(qty[x.id]||0)!==x.quantity);
  async function preview() {
    const g=++generation.current;setBusy(true);setProposal(null);setError("");
    try {
      const data=await api(path+"/preview",{body:{version,extras:selections}});
      if(g===generation.current)setProposal(data);
    } catch(e) {if(g===generation.current)setError(e.message);}
    finally {if(g===generation.current)setBusy(false);}
  }
  return <Editor title="调整本次加购" close={close} onSuccess={saved} label="确认变更"
    onStale={reload} staleLabel="重新载入本次加购" submitDisabled={!proposal || !reason.trim()}
    submit={async write=>{
      try {return await write(path,{version,extras:selections,fingerprint:proposal.fingerprint,reason});}
      catch(e) {setProposal(null);setError(e.message);throw e;}
    }}>
    <p className="hint">仅修改这次预约。原有项目沿用约定单价和工时，新增项目按当前目录计价。</p>
    {choices.length ? <ExtraSelector extras={choices.map(x=>({id:x.id,title:x.title,price_cent:x.unitCent,
      duration_min:x.unitMin,max_qty:x.maxQty}))} quantities={qty} onChange={(key,n)=>{
        generation.current++;setBusy(false);setProposal(null);setError("");setQty(s=>({...s,[key]:n||0}));
      }}/> : <Message type="notice" title="本服务没有可调整的加购"/>}
    <div className="actions"><Button loading={busy} disabled={!changed} onClick={preview}>试算变更</Button>
      {error && <Button text type="primary" onClick={reload}>重新载入</Button>}</div>
    {error && <Message type="error" title={error}/>}
    {proposal && <section className="amend-diff" aria-label="本次变更试算">
      <dl><dt>单次预约金额</dt><dd>{money(proposal.beforeAmount)} → <strong>{money(proposal.afterAmount)}</strong></dd>
        <dt>预计结束时间</dt><dd>{dateTime(proposal.beforeEnd)} → <strong>{dateTime(proposal.afterEnd)}</strong></dd></dl>
      {proposal.mustAccept && <Message type="warning" shape="inline" title="保留原保洁员，须重新接单"/>}
    </section>}
    <Field name={actor.role==="CUSTOMER"?"调整原因":"客户确认依据"} required>
      <Input.TextArea aria-label={actor.role==="CUSTOMER"?"调整原因":"客户确认依据"} value={reason} maxLength={200} onChange={setReason}/>
    </Field>
  </Editor>;
}

function itemText(items) {
  return items.length?items.map(x=>x.title+" × "+x.quantity+"（"+money(x.unitCent)+"/份）").join("；"):"无加购";
}

export function ExtraHistory({id,revision}) {
  const [page,setPage]=useState(1),[retry,refresh]=useState(0);
  const value=useQuery("/orders/"+id+"/extra-changes?page="+page,revision+":"+retry);
  return <Result value={value} retry={()=>refresh(n=>n+1)}>{data=><>
    <List size="small">{data.rows.map(r=><List.Item key={r.order_version} title={time(r.saved_at)+" · "+r.actor_name}>
      <dl className="details"><dt>调整前</dt><dd>{itemText(r.before)}</dd><dt>调整后</dt><dd>{itemText(r.after)}</dd>
        <dt>预约金额</dt><dd>{money(r.before_amount)} → {money(r.after_amount)}</dd>
        <dt>预计结束</dt><dd>{dateTime(r.before_end)} → {dateTime(r.after_end)}</dd>
        <dt>变更依据</dt><dd>{r.reason}</dd></dl>
    </List.Item>)}</List><Pager page={page} total={data.total} onChange={setPage}/></>}</Result>;
}
