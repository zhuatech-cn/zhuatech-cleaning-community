// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import React from "react";
import { NumberPicker } from "@alifd/next";
import { money } from "./common.jsx";
import { extraEstimate } from "./serviceDesk.js";

export default function ExtraSelector({extras, quantities, onChange, estimateLabel="单次预估"}) {
  const estimate = extraEstimate(extras, quantities);
  return <section className="extra-selector" aria-label="选择加购项目">
    {extras.map(row=><div className="extra-option" data-selected={Boolean(quantities[row.id])} key={row.id}>
      <div><strong>{row.title}</strong><small>{money(row.price_cent)} / 份 · 增加 {row.duration_min} 分钟 · 最多 {row.max_qty} 份</small></div>
      <span hidden id={"qty-name-"+row.id}>{row.title}数量</span>
      <span hidden id={"qty-add-"+row.id}>增加{row.title}</span>
      <span hidden id={"qty-minus-"+row.id}>减少{row.title}</span>
      <NumberPicker type="inline" min={0} max={row.max_qty} step={1} precision={0}
        aria-labelledby={"qty-name-"+row.id} upBtnProps={{"aria-labelledby":"qty-add-"+row.id}}
        downBtnProps={{"aria-labelledby":"qty-minus-"+row.id}} value={quantities[row.id] || 0} onChange={qty=>onChange(row.id,qty)}/>
    </div>)}
    <div className="extra-recap" role="status">
      <strong>已选 {estimate.units} 份加购</strong>
      <span>{estimateLabel} {money(estimate.cents)} · 增加 {estimate.minutes} 分钟</span>
    </div>
  </section>;
}
