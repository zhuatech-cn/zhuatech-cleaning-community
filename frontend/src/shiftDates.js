// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
// 输入为北京时间的业务日期；仅做日历运算，不按浏览器本地时区换算。
export function validCalendarDay(value) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value || "")) return false;
  const stamp = Date.parse(value + "T00:00:00Z");
  return Number.isFinite(stamp) && new Date(stamp).toISOString().slice(0,10) === value;
}
export function addDays(day, delta) {
  const date = new Date(day + "T00:00:00Z");
  date.setUTCDate(date.getUTCDate() + delta);
  return date.toISOString().slice(0, 10);
}
export function weekOf(day) {
  const monday = addDays(day, -((new Date(day + "T00:00:00Z").getUTCDay() + 6) % 7));
  return Array.from({ length: 7 }, (_, i) => addDays(monday, i));
}
export function sliceShift(shift, day) {
  const lower = day + "T00:00", upper = addDays(day, 1) + "T00:00";
  if (shift.start_at >= upper || shift.end_at <= lower) return null;
  const start = shift.start_at < lower ? "00:00" : shift.start_at.slice(11);
  const end = shift.end_at >= upper ? "24:00" : shift.end_at.slice(11);
  return start + "–" + end;
}

// 所有区间均为左闭右开。先裁剪再合并，避免相邻任务或异常重复数据造成空档误算。
export function gaps(start, end, intervals) {
  let cursor = start;
  const result = [];
  for (const row of [...intervals].sort((a,b) => a.start_at.localeCompare(b.start_at))) {
    if (row.end_at <= cursor || row.start_at >= end) continue;
    if (row.start_at > cursor) result.push([cursor, row.start_at]);
    cursor = row.end_at > cursor ? row.end_at : cursor;
  }
  if (cursor < end) result.push([cursor, end]);
  return result;
}
export function minutes(start, end) {
  return (Date.parse(end+"Z") - Date.parse(start+"Z")) / 60000;
}
export function durationLabel(min) {
  return [Math.floor(min/60) ? Math.floor(min/60)+"小时" : "", min%60 ? min%60+"分" : ""].join("") || "0分钟";
}
// 首选日间空档，允许在已有班次的同一天补排，不替调度员自动跨日排班。
export function suggestedShift(day, shifts) {
  const lower = day+"T00:00", upper = addDays(day,1)+"T00:00";
  return gaps(day+"T08:00",day+"T18:00",shifts)[0] ||
    gaps(day+"T18:00",upper,shifts)[0] || gaps(lower,day+"T08:00",shifts)[0];
}
export function shiftIssue({workerId,areaId,start,end,original,rows}) {
  if (!workerId || !areaId || !start || !end) return "请选择保洁员、服务区域和起止时间";
  const length = minutes(start,end);
  if (!(length > 0 && length <= 960)) return "班次须大于0且不超过16小时";
  const overlapping = rows.find(r => r.id !== original?.id && r.worker_id === workerId && r.start_at < end && r.end_at > start);
  if (overlapping) return "与已有班次重叠："+overlapping.start_at.replace("T"," ")+" 至 "+overlapping.end_at.replace("T"," ");
  const outside = original?.tasks?.find(t => t.start_at < start || t.end_at > end);
  if (outside) return "新班次未覆盖订单 "+outside.order_no+"，请先调整派工";
  if (original?.blocks?.some(b=>b.start_at<start || b.end_at>end)) return "新班次未覆盖停派时段，请先解除停派";
  return "";
}
