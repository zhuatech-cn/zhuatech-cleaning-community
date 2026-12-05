// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React, { useEffect, useRef } from "react";
import { Button } from "@alifd/next";
import { sliceShift, minutes, durationLabel, suggestedShift, addDays } from "./shiftDates.js";
import { today } from "./common.jsx";

export default function ShiftWeek({ days, day, rows, allRows, people, onAdd, onInspect, onDay }) {
  const scroll = useRef(null);
  useEffect(() => {
    const el = scroll.current;
    const cell = el.querySelector("[data-selected]");
    if (cell && el.clientWidth < 700)
      el.scrollLeft = cell.offsetLeft - el.querySelector("th").offsetWidth;
  }, [day]);
  const roster = new Map(people.map((p) => [p.id, p.display_name]));
  const byCell = new Map();
  const allByPerson = new Map();
  for (const row of allRows) {
    if (!allByPerson.has(row.worker_id)) allByPerson.set(row.worker_id, []);
    allByPerson.get(row.worker_id).push(row);
  }
  const totals = new Map();
  for (const row of rows) {
    roster.set(row.worker_id, row.display_name);
    const lower = days[0]+"T00:00", upper = addDays(days[6],1)+"T00:00";
    totals.set(row.worker_id, (totals.get(row.worker_id)||0) + minutes(row.start_at < lower ? lower : row.start_at, row.end_at > upper ? upper : row.end_at));
    for (const d of days) {
      const range = sliceShift(row, d);
      if (!range) continue;
      const key = row.worker_id + "/" + d;
      if (!byCell.has(key)) byCell.set(key, []);
      byCell.get(key).push({ row, range });
    }
  }
  return <div className="shift-scroll" ref={scroll} role="region" aria-label="每周人员排班" tabIndex={0}>
    <table className="shift-week"><caption>周排班 · 北京时间</caption>
      <thead><tr><th scope="col">保洁员</th>{days.map((d,i) =>
        <th key={d} scope="col" aria-current={d === today() ? "date" : undefined} data-selected={d === day ? "" : undefined}>
          <Button text onClick={() => onDay(d)} aria-label={"查看 "+d+" 日排班"}>周{"一二三四五六日"[i]} <span>{d.slice(5)}</span></Button>
        </th>)}</tr></thead>
      <tbody>{Array.from(roster, ([id, name]) => <tr key={id}><th scope="row">{name}<small>{durationLabel(totals.get(id)||0)}</small></th>
        {days.map((d) => {
          const entries = byCell.get(id + "/" + d) || [];
          const slot = onAdd && people.some(p => p.id === id) && suggestedShift(d,allByPerson.get(id)||[]);
          return <td key={d}>{entries.map(({ row, range }) =>
          <Button key={row.id} text type="primary" className="shift-entry"
            aria-label={name+" "+d+" "+range+" "+row.area_title} onClick={() => onInspect(row)}>
            <strong>{range}</strong><small>{row.area_title} · {row.tasks.filter(t => sliceShift(t,d)).length} 单</small>
            {row.blocks.some(b=>sliceShift(b,d)) && <small className="shift-warning">含停派时段</small>}
          </Button>)}
          {slot ? <Button text className={"shift-empty"+(entries.length ? " shift-extra" : "")}
            aria-label={"排班："+name+" "+d} title={"为"+name+"新增班次"} onClick={() => onAdd(id,d,slot)}>＋</Button> : !entries.length && "—"}
        </td>})}</tr>)}</tbody>
    </table>
    {!roster.size && <p className="hint">当前条件下无排班人员</p>}
  </div>;
}
