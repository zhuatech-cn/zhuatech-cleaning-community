// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import test from "node:test";
import assert from "node:assert/strict";
import {stageIndex,stages,startGroups,timeBands,visitClock} from "../src/presentation.js";

test("时间线按完整日期时间归组，同刻不同人的订单都保留，原结果不变",()=>{
  const day="2026-12-01T08:00", next="2026-12-02T08:00";
  const rows=Object.freeze([{id:3,start_at:next},{id:1,start_at:day},{id:2,start_at:day}]);
  assert.deepEqual(startGroups(rows),[[day,[rows[1],rows[2]]],[next,[rows[0]]]]);
  assert.deepEqual(startGroups([]),[]);
});
test("可约按钮保留后台精确分钟，跨分段边界不丢失",()=>{
  const hours=["05:59","06:00","11:37","12:00","17:59","18:00","23:59"];
  const values=hours.map(h=>"2026-12-01T"+h);
  const groups=timeBands(values);
  assert.deepEqual(groups.map(g=>[g.label,g.values.length]),[["凌晨",1],["上午",2],["下午",2],["晚间",2]]);
  assert.deepEqual(groups.flatMap(g=>g.values),values);
  assert.deepEqual(timeBands([]),[]);
});
test("履约步骤尊重后端当前状态，取消和未知状态不显示已完成",()=>{
  assert.deepEqual(["PENDING","ASSIGNED","ACCEPTED","ARRIVED","WORKING","REVIEW","DONE","CANCELLED","UNKNOWN"].map(stageIndex),[0,1,2,3,3,4,stages.length,-1,-1]);
});
test("跨午夜上门显示结束日期",()=>{
  assert.equal(visitClock("2026-12-01T23:45","2026-12-01"),"23:45");
  assert.equal(visitClock("2026-12-02T00:15","2026-12-01"),"2026-12-02 00:15");
});
