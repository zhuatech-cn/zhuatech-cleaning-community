// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
/** 只对服务端当前页做展示分组；组内保留服务端优先级，不能据此承诺锁定人员。 */
export function queueLanes(rows, expired) {
  if (expired) return [{ key: "expired", label: "时段已过", rows }];
  const ready = [], uncovered = [];
  for (const row of rows) (Number(row.matched_count) > 0 ? ready : uncovered).push(row);
  return [
    { key: "ready", label: "有可派人员", rows: ready },
    { key: "uncovered", label: "暂无可派人员", rows: uncovered },
  ];
}
