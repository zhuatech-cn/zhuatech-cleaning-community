// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React, { useState } from "react";
import { Checkbox } from "@alifd/next";
import { useQuery } from "./api.js";
import { Editor, Result, dateTime } from "./common.jsx";
import { addDays } from "./shiftDates.js";

const labels = {READY:"可复制", EXISTS:"相同班次已存在", CONFLICT:"与已有班次冲突", INACTIVE:"人员或区域已停用", PAST:"目标时间已过"};

/** 预览不写入。只提交用户确认的来源及版本，不从浏览器传入新班次时间。 */
export default function ShiftCopy({ day, workerId, areaId, close, onDone }) {
  const [revision, refresh] = useState(0), [excluded, setExcluded] = useState(new Set());
  const query = useQuery("/shifts/copy-preview?"+new URLSearchParams({day,workerId,areaId}),revision);
  const ready = (query.data || []).filter(r => r.status === "READY");
  const selected = ready.filter(r => !excluded.has(r.id));
  function retry() {setExcluded(new Set());refresh(x => x+1);}
  function toggle(id, include) {
    setExcluded(old => {const next = new Set(old); if (include) next.delete(id); else next.add(id); return next;});
  }
  return <Editor title="复制排班到下周" label={"确认复制（"+selected.length+"）"} close={close}
    submitDisabled={!selected.length} staleMessage="排班已变化，请重新预览" staleLabel="重新预览"
    onStale={retry} errorRevision={revision} onSuccess={onDone}
    submit={write => write("/shifts/copy",{day,workerId,areaId,selected:selected.map(({id,version})=>({id,version}))})}>
    <p>目标周：{addDays(day,7)} 至 {addDays(day,13)}。只复制班次，不复制订单。</p>
    <Result value={query} retry={retry}>{rows => <>
      <div className="toolbar"><Checkbox checked={!!ready.length && ready.length === selected.length}
        indeterminate={selected.length > 0 && selected.length < ready.length} disabled={!ready.length}
        onChange={yes => setExcluded(new Set(yes ? [] : ready.map(r=>r.id)))}>全选可复制班次</Checkbox>
        <span>可复制 {ready.length} · 不可复制 {rows.length-ready.length}</span></div>
      {rows.length ? <div className="copy-scroll"><table className="copy-table"><thead><tr><th>选择</th><th>保洁员 / 区域</th><th>目标班次（北京时间）</th><th>检查结果</th></tr></thead>
        <tbody>{rows.map(r=><tr key={r.id}><td><Checkbox aria-label={r.name+" "+r.start} disabled={r.status!=="READY"}
          checked={r.status==="READY" && !excluded.has(r.id)} onChange={yes=>toggle(r.id,yes)}/></td>
          <td>{r.name}<small>{r.area}</small></td><td>{dateTime(r.start)}<small>至 {dateTime(r.end)}</small></td><td>{labels[r.status]}</td></tr>)}</tbody></table></div>
        : <p className="hint">没有符合筛选条件、在本周开始的班次。</p>}
    </>}</Result>
  </Editor>;
}
