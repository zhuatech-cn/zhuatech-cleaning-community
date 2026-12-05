// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React,{useEffect,useState} from "react";
import {Button,Tab} from "@alifd/next";
import {useQuery} from "./api.js";
import {Grid,Heading,Pager,Result,dateTime,time} from "./common.jsx";
import {feedbackStates} from "./FeedbackPanel.jsx";
import {OrderDetail} from "./Orders.jsx";

/** 实时回访清单按联系时间到期，打开的是原服务订单而非第二张工单。 */
export default function FeedbackQueue({actor}) {
  const [filter,select]=useState("DUE"),[page,setPage]=useState(1),[rev,refresh]=useState(0),[id,open]=useState("");
  const q=useQuery("/service-feedback?"+new URLSearchParams({filter,page}),rev,30000,!!id);
  const total=q.data?.total;
  useEffect(()=>{if(total!==undefined && page>1 && (page-1)*20>=total)setPage(Math.max(1,Math.ceil(total/20)));},[page,total]);
  return <><Heading title="服务回访"><Button onClick={()=>refresh(n=>n+1)}>刷新</Button></Heading>
    <Tab shape="pure" activeKey={filter} onChange={v=>{select(v);setPage(1);}}>
      <Tab.Item key="DUE" title="待联系"/><Tab.Item key="LATER" title="已约下次联系"/><Tab.Item key="CLOSED" title="已完成"/>
    </Tab>
    <Result value={q} retry={()=>refresh(n=>n+1)}>{data=><>
      <Grid rows={data.rows} min={780} empty="该分类暂无回访记录" columns={[
        {key:"order_no",title:"预约与服务",cell:(v,i,r)=><><Button text type="primary" onClick={()=>open(r.id)}>{v}</Button><small className="subline">{r.service_title} · {dateTime(r.start_at)}</small></>},
        {key:"score",title:"评分",width:66,cell:v=>v+" 分"},
        {key:"comment_text",title:"客户反馈"},{key:"follow_state",title:"状态",width:100,cell:v=>feedbackStates[v]},
        {key:"created_at",title:"评价时间",cell:time},{key:"next_contact",title:"下次联系",cell:v=>v?time(v):"—"},
        {key:"id",title:"操作",width:80,cell:v=><Button text type="primary" onClick={()=>open(v)}>{filter==="CLOSED"?"查看":"办理"}</Button>},
      ]}/><Pager page={page} total={data.total} onChange={setPage}/>
    </>}</Result>
    {id && <OrderDetail key={id} id={id} actor={actor} initialTab="quality" openRelated={open} close={()=>open("")} changed={()=>refresh(n=>n+1)}/>}
  </>;
}
