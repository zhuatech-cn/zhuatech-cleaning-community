// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
/** 零分钟表示前后两单首尾相接，不可当成空值隐藏。 */
export function travelLabel(hint) {
  if (!hint) return "";
  const parts = [];
  if (Number.isInteger(hint.beforeMinutes)) parts.push("距前单 "+hint.beforeMinutes+" 分钟");
  if (Number.isInteger(hint.afterMinutes)) parts.push("距后单 "+hint.afterMinutes+" 分钟");
  return parts.length ? "跨址转场："+parts.join("，")+"（建议 "+hint.thresholdMinutes+" 分钟）" : "";
}
