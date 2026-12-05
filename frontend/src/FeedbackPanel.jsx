// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React,{useState} from "react";
import {Button,Input,List,Radio} from "@alifd/next";
import {Editor,Field,Pager,Result,Slot,time,today} from "./common.jsx";
import {useQuery} from "./api.js";

export const feedbackStates={OPEN:"待回访",FOLLOW_UP:"待再次联系",CLOSED:"回访已完成",RECORDED:"已记录"};

export function RatingForm({id,close,saved}) {
  const [score,choose]=useState(null),[comment,setComment]=useState("");
  const low=score!==null && score<=3;
  return <Editor title="评价本次保洁" close={close} onSuccess={saved} label="提交评价"
    submitDisabled={!score || (low && !comment.trim())}
    submit={write=>write("/orders/"+id+"/feedback",{score,comment})}>
    <Field name="服务评分" required><Radio.Group aria-label="服务评分" value={score} onChange={choose}
      dataSource={[1,2,3,4,5].map(value=>({value,label:value+" 分"}))}/></Field>
    <Field name={low?"需跟进的问题":"服务感受"} required={low}>
      <Input.TextArea aria-label="评价内容" value={comment} maxLength={500} onChange={setComment}/>
      <p className="hint">1–3 分将由调度回访。每次已验收服务仅可提交一次。</p>
    </Field>
  </Editor>;
}

export function ContactForm({order,close,saved,stale}) {
  const [action,choose]=useState(""),[note,setNote]=useState(""),[nextAt,setNext]=useState(today()+"T"),[reply,setReply]=useState("");
  return <Editor title="登记服务回访" close={close} onSuccess={saved} onStale={stale} staleMessage="评价已更新，请刷新"
    staleLabel="关闭并刷新回访" label="保存回访记录" submitDisabled={!action || !note.trim() ||
      (action==="RESOLVE"?!reply.trim():!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(nextAt))}
    submit={write=>write("/orders/"+order.id+"/feedback/contact",{version:order.feedback.version,action,note,
      ...(action==="RESOLVE"?{reply}:{nextAt})})}>
    <p>{order.feedback.score} 分 · {order.feedback.comment_text}</p>
    <Field name="办理方式" required><Radio.Group aria-label="办理方式" value={action} onChange={choose}
      dataSource={[{value:"RETRY",label:"安排下次联系"},{value:"RESOLVE",label:"完成并答复客户"}]}/></Field>
    <Field name="内部办理记录" required><Input.TextArea aria-label="内部办理记录" value={note} onChange={setNote} maxLength={500}/>
      <p className="hint">仅管理员、调度可见。</p></Field>
    {action==="RETRY" && <Field name="下次联系（北京时间）" required><Slot label="下次联系" value={nextAt} onChange={setNext}/></Field>}
    {action==="RESOLVE" && <Field name="给客户的处理结果" required><Input.TextArea aria-label="给客户的处理结果" value={reply} onChange={setReply} maxLength={500}/></Field>}
  </Editor>;
}

export function FeedbackInfo({order,actor,onAction,revision}) {
  const f=order.feedback,staff=["ADMIN","DISPATCH"].includes(actor.role);
  if(!f) return <div className="work-band"><span>客户尚未评价本次服务。</span>
    {actor.role==="CUSTOMER" && <Button type="primary" onClick={()=>onAction("RATE_VISIT")}>评价本次保洁</Button>}</div>;
  return <>
    <div className="work-band"><strong>{f.score} / 5 分 · {feedbackStates[f.follow_state]}</strong>
      {staff && ["OPEN","FOLLOW_UP"].includes(f.follow_state) && <Button type="primary" onClick={()=>onAction("QUALITY_CONTACT")}>登记回访</Button>}</div>
    <dl className="details"><dt>评价时间</dt><dd>{time(f.created_at)}</dd><dt>客户反馈</dt><dd>{f.comment_text || "未填写"}</dd>
      {f.next_contact && <><dt>下次联系</dt><dd>{time(f.next_contact)}</dd></>}
      {f.public_reply && <><dt>处理结果</dt><dd>{f.public_reply}</dd><dt>答复时间</dt><dd>{time(f.updated_at)}</dd></>}
    </dl>
    {staff && f.version>0 && <ContactLog id={order.id} revision={revision}/>}
  </>;
}

function ContactLog({id,revision}) {
  const [page,setPage]=useState(1),[rev,refresh]=useState(0);
  const q=useQuery("/orders/"+id+"/feedback/contacts?page="+page,revision+":"+rev);
  return <Result value={q} retry={()=>refresh(n=>n+1)}>{data=><>
    <List size="small" header="内部回访记录">{data.rows.map(r=><List.Item key={r.feedback_version} title={time(r.created_at)+" · "+r.staff_name}>
      <div>{r.internal_note}</div><small>{r.action_code==="RETRY"?"下次联系："+time(r.next_contact):"已完成并答复客户"}</small>
    </List.Item>)}</List><Pager page={page} total={data.total} onChange={setPage}/>
  </>}</Result>;
}
