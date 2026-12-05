// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
/** 仅汇总本次可见加购目录，不是正式报价，不参与订单提交。金额单位为分。 */
export function extraEstimate(extras, quantities) {
  return extras.reduce((sum, row) => {
    const qty = Number(quantities[row.id] || 0);
    return { units: sum.units + qty, cents: sum.cents + row.price_cent * qty,
      minutes: sum.minutes + row.duration_min * qty };
  }, { units: 0, cents: 0, minutes: 0 });
}

export const urgency = {DUE:"已到上门时间", SOON:"两小时内上门", FUTURE:"未到上门时间", EXPIRED:"时段已过"};
export const followupStages = { ASSIGNED:"已派未接单", EN_ROUTE:"已出发未到场", ACCEPTED:"到点未到场",
  ACCESS_ISSUE:"入户受阻", STALLED:"到场超时未开工", OVERTIME:"超时未完工" };
export const dispatchAlerts = [
  ["ACCESS_ISSUE","ALL","入户受阻"], ["EN_ROUTE","ETA_PASSED","已过预计到达时间"],
  ["STALLED","ALL","到场超时未开工"], ["OVERTIME","ALL","超时未完工"]
];
export function overdueStage(stage) { return stage==="STALLED" || stage==="OVERTIME"; }
/** 从运营工作台进入时只接受当前分类支持的筛选，不沿用无效组合。 */
export function followupFilter(params) {
  const s=params?.get("stage"), t=params?.get("timing");
  const stage=Object.hasOwn(followupStages,s)?s:"ASSIGNED";
  const allowed=overdueStage(stage)?[]:["SOON","EXPIRED",...(stage==="EN_ROUTE"?["ETA_PASSED"]:[])];
  return {stage,timing:allowed.includes(t)?t:"ALL"};
}
/** 仅消费后台判定结果，轮询时不根据浏览器时钟推断到场或重发提醒。 */
export function followupGroups(rows) {
  const groups = new Map(Object.keys(urgency).map(key => [key, []]));
  for (const row of rows) {
    const key = Object.hasOwn(urgency, row.timing) ? row.timing : "OTHER";
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key).push(row);
  }
  return [...groups].filter(([, items])=>items.length);
}
