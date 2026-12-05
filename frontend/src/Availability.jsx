// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React, { useState, useRef, useEffect } from "react";
import { Button, List, Message } from "@alifd/next";
import { api } from "./api.js";
import { Editor, Field, SelectField, Slot, dateTime, options } from "./common.jsx";
import { gaps } from "./shiftDates.js";
import { timeBands } from "./presentation.js";

export const blockLabels = {BREAK:"休息", TRAINING:"培训", UNAVAILABLE:"临时不可接单"};

/** 候选时段来自原查询；点选只回填表单，不代替提交或预占人力。 */
function TimeChoices({data,start,onPick}) {
  const [search,setSearch] = useState(false);
  return <section className="time-choices" aria-label="可约开始时间">
    <header className="agenda-week-head"><strong>可约开始时间</strong>
      <Button text type="primary" htmlType="button" onClick={()=>setSearch(v=>!v)}>
        {search ? "按时段点选" : "搜索时间"}
      </Button></header>
    {search ? <SelectField name="可约开始时间" value={data.starts.includes(start) ? start : ""} onChange={onPick}
      items={data.starts.map(s=>({value:s,label:s.slice(11)}))}/> :
      timeBands(data.starts).map(({label,values})=><div className="time-band" role="group" aria-label={label} key={label}>
        <span>{label}</span><div className="time-options">{values.map(value=><Button htmlType="button"
          key={value} aria-pressed={value===start} onClick={()=>onPick(value)}>{value.slice(11)}</Button>)}</div>
      </div>)}
    <p className="hint">本次服务 {data.durationMin} 分钟，查询不锁定人员。</p>
  </section>;
}

// 父组件按日期、地址和服务组合重建，旧响应不得回填到新预约。
export function SlotFinder({ input, onPick, start, orderId, series=false }) {
  const [data,setData] = useState(null), [busy,setBusy] = useState(false), [error,setError] = useState("");
  const pending = useRef(null);
  useEffect(() => () => pending.current?.abort(),[]);
  async function query() {
    pending.current?.abort();
    const ctl = new AbortController();
    pending.current = ctl;
    setError(""); setBusy(true); setData(null);
    try {
      const found = orderId ? await api("/orders/"+orderId+"/slots?"+new URLSearchParams({day:input.day}),{signal:ctl.signal})
        : await api(series ? "/booking-slots/series" : "/booking-slots",{body:input,signal:ctl.signal});
      if (!ctl.signal.aborted) setData(found);
    } catch (e) {if (!ctl.signal.aborted) setError(e.message);}
    finally {if (!ctl.signal.aborted) setBusy(false);}
  }
  return <div className="availability-slot">
    <Button loading={busy} onClick={query}>{series ? "核对各次预约" : data ? "刷新可约时段" : "查询当日可约时段"}</Button>
    {error && <Message type="error" shape="inline" title={error}/>}
    {data && series && <List size="small" header={"共 "+data.visits.length+" 次 · 按各次实际服务时长核对"}>
      {data.visits.map(v=><List.Item key={v.start} title={dateTime(v.start)}>
        {v.durationMin} 分钟 · 至 {dateTime(v.end)} ·
        {{AVAILABLE:"可安排，未锁定",ADDRESS_BUSY:"同址已有预约，需改期",NO_CAPACITY:"人力不足，需调度确认",OUT_OF_RANGE:"超出预约期限"}[v.status]}
      </List.Item>)}</List>}
    {data && !series && (data.starts.length ? <TimeChoices data={data} start={start} onPick={onPick}/>
      : <span role="status">当日没有能完整容纳本次服务的空档，可更换日期。</span>)}
  </div>;
}

export function BlockEditor({ shift, block, close, saved, stale }) {
  const now = new Date(Date.now()+8*3600000);
  const minute = new Date(Math.ceil(now.getTime()/60000)*60000).toISOString().slice(0,16);
  const first = gaps(shift.start_at > minute ? shift.start_at : minute, shift.end_at,[...shift.tasks,...shift.blocks])[0];
  const [start,setStart] = useState(first?.[0] || shift.start_at);
  const [end,setEnd] = useState(() => {
    const half = new Date(Date.parse(start+"Z")+30*60000).toISOString().slice(0,16);
    return first && first[1] < half ? first[1] : half;
  });
  const [kind,setKind] = useState("BREAK");
  return <Editor title={block ? "解除停派" : "设置停派时段"} close={close} onSuccess={saved}
    staleMessage="班次已变更，请刷新排班" staleLabel="刷新班次" onStale={stale}
    label={block ? "确认解除" : "保存停派"} submit={write => block
      ? write("/shifts/"+shift.id+"/blocks/"+block.id+"/release?version="+shift.version,{})
      : write("/shifts/"+shift.id+"/blocks",{version:shift.version,start,end,kind})}>
    <p>{shift.display_name} · {shift.area_title} · {dateTime(shift.start_at)} 至 {dateTime(shift.end_at)}</p>
    {block ? <p>{blockLabels[block.kind]}：{dateTime(block.start_at)} 至 {dateTime(block.end_at)}。解除后将重新参与派工匹配。</p> : <>
      <Field name="停派类型" required><SelectField name="停派类型" items={options(blockLabels)} value={kind} onChange={setKind}/></Field>
      <Field name="停派开始" required><Slot label="停派开始" value={start} onChange={setStart}/></Field>
      <Field name="停派结束" required><Slot label="停派结束" value={end} onChange={setEnd}/></Field>
    </>}
  </Editor>;
}
