// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import test from "node:test";
import assert from "node:assert/strict";
import {dispatchAlerts, extraEstimate, followupFilter, followupGroups} from "../src/serviceDesk.js";
test("工作台待办直达准确分类，失效链接不提交非法筛选",()=>{
  for(const [stage,timing] of dispatchAlerts) assert.deepEqual(followupFilter(new URLSearchParams({stage,timing})),{stage,timing});
  assert.deepEqual(followupFilter(new URLSearchParams("stage=STALLED&timing=SOON")),{stage:"STALLED",timing:"ALL"});
  assert.deepEqual(followupFilter(new URLSearchParams("stage=constructor&timing=ETA_PASSED")),{stage:"ASSIGNED",timing:"ALL"});
});

test("单次加购预估基于当前目录，以分累计，不把主服务或周期次数混入",()=>{
  const extras=[{id:"a",price_cent:1234,duration_min:15},{id:"b",price_cent:299,duration_min:10}];
  assert.deepEqual(extraEstimate(extras,{a:2,b:1,old:5}),{units:3,cents:2767,minutes:40});
  assert.deepEqual(extraEstimate(extras,{a:0}),{units:0,cents:0,minutes:0});
});
test("跟进按后台标记定位，不因提醒标记或未知时段漏单，不改变同组顺序",()=>{
  const rows=["FUTURE","DUE","EXPIRED","SOON","DUE","UNKNOWN"].map((timing,id)=>({timing,id,reminder_at:12345}));
  assert.deepEqual(followupGroups(Object.freeze(rows)).map(([k,items])=>[k,items.map(x=>x.id)]),
    [["DUE",[1,4]],["SOON",[3]],["FUTURE",[0]],["EXPIRED",[2]],["OTHER",[5]]]);
  assert.deepEqual(followupGroups([]),[]);
});
