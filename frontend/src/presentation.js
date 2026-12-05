// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
// 只组织已有查询结果，不推断接单、到场或支付结果。
export const stages = ["派工","接单","上门","服务","验收"];
export function stageIndex(state) {
  return ({PENDING:0, ASSIGNED:1, ACCEPTED:2, ARRIVED:3, WORKING:3, REVIEW:4, DONE:5})[state] ?? -1;
}
export function startGroups(rows) {
  const groups=new Map();
  for (const row of rows) {
    if (!groups.has(row.start_at)) groups.set(row.start_at,[]);
    groups.get(row.start_at).push(row);
  }
  return [...groups].sort(([a],[b])=>a.localeCompare(b));
}
export function timeBands(starts) {
  const bins=[[],[],[],[]];
  for (const value of starts) bins[Math.floor(Number(value.slice(11,13))/6)].push(value);
  return bins.map((values,i)=>({label:["凌晨","上午","下午","晚间"][i],values})).filter(g=>g.values.length);
}
export function visitClock(stamp,day) {
  return stamp.slice(0,10)===day ? stamp.slice(11) : stamp.slice(0,10)+" "+stamp.slice(11);
}
