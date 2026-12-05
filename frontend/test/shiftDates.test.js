// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import test from "node:test";
import assert from "node:assert/strict";
import { addDays, weekOf, sliceShift, gaps, minutes, durationLabel, suggestedShift, shiftIssue } from "../src/shiftDates.js";

test("周历从周一开始，周日与跨年定位正确", () => {
  assert.equal(weekOf("2027-01-03")[0], "2026-12-28");
  assert.equal(weekOf("2027-01-03")[6], "2027-01-03");
  assert.equal(addDays("2027-01-03", 1), "2027-01-04");
});

const day = "2026-12-01", at = time => day+"T"+time;
const range = (a,b) => ({start_at:at(a),end_at:at(b)});
test("班内空档按时间排序，合并交叠、相接和跨界任务", () => {
  assert.deepEqual(gaps(at("08:00"),at("18:00"),[range("11:00","12:00"),range("07:00","10:00"),range("10:00","11:30"),range("17:00","19:00")]), [[at("12:00"),at("17:00")]]);
  assert.deepEqual(gaps(at("08:00"),at("10:00"),[range("07:00","12:00")]),[]);
});
test("补班优先使用日间空档，已排满不生成重叠建议", () => {
  assert.deepEqual(suggestedShift(day,[range("08:00","12:00")]),[at("12:00"),at("18:00")]);
  assert.deepEqual(suggestedShift(day,[range("08:00","18:00")]),[at("18:00"),"2026-12-02T00:00"]);
  assert.equal(suggestedShift(day,[{start_at:at("00:00"),end_at:"2026-12-02T00:00"}]),undefined);
  assert.equal(durationLabel(minutes(at("23:30"),"2026-12-02T01:00")),"1小时30分");
});
test("只能调整至覆盖订单的时间，跨区域冲突也拦截，相邻班次可衔接", () => {
  const original={id:"s",worker_id:"w",...range("08:00","12:00"),tasks:[{order_no:"CL123",...range("10:00","11:30")}]};
  const fields={workerId:"w",areaId:"a",start:at("08:00"),end:at("12:00"),original,rows:[original,{id:"t",worker_id:"w",area_id:"b",...range("12:00","14:00")}]};
  assert.equal(shiftIssue(fields),"");
  assert.match(shiftIssue({...fields,end:at("11:00")}),/CL123/);
  assert.match(shiftIssue({...fields,end:at("12:01")}),/重叠/);
  assert.match(shiftIssue({...fields,end:at("08:00")}),/16小时/);
});
test("跨午夜按自然日拆开，但午夜结束不占用次日", () => {
  const shift = {start_at:"2026-11-29T22:30", end_at:"2026-11-30T06:00"};
  assert.equal(sliceShift(shift,"2026-11-29"),"22:30–24:00");
  assert.equal(sliceShift(shift,"2026-11-30"),"00:00–06:00");
  assert.equal(sliceShift({...shift,end_at:"2026-11-30T00:00"},"2026-11-30"),null);
});

test("班内空档同时扣除订单和临时停派；缩班不可切断停派时段",()=>{
  const original={id:"s",tasks:[range("09:00","11:00")],blocks:[range("11:00","12:30")]};
  assert.deepEqual(gaps(at("08:00"),at("15:00"),[...original.tasks,...original.blocks]),
    [[at("08:00"),at("09:00")],[at("12:30"),at("15:00")]]);
  assert.match(shiftIssue({workerId:"w",areaId:"a",start:at("08:00"),end:at("12:00"),original,rows:[]}),/停派/);
});
