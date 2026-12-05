// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
/** 合同金额与实收不是同一口径；取消记录可追溯，但不参与预约金额与工时汇总。 */
export function seriesOverview(rows,filter="ALL") {
  const active=rows.filter(row=>row.state!=="CANCELLED");
  const withExtras=rows.filter(row=>row.extras?.length);
  const cancelled=rows.filter(row=>row.state==="CANCELLED");
  return {shown:filter==="EXTRAS"?withExtras:filter==="CANCELLED"?cancelled:rows,
    withExtras:withExtras.length,cancelled:cancelled.length,active:active.length,
    cents:active.reduce((n,r)=>n+r.amount_cent,0),minutes:active.reduce((n,r)=>n+r.duration_min,0)};
}
