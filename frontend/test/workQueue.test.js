// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import test from "node:test";
import assert from "node:assert/strict";
import {queueLanes} from "../src/workQueue.js";

test("待派页按同一匹配人数分流，不吞单、不改变原优先级",()=>{
  const rows=Object.freeze([0,"2",3,"0"].map((matched_count,id)=>({id,matched_count})));
  const lanes=queueLanes(rows,false);
  assert.deepEqual(lanes.map(l=>[l.key,l.rows.map(r=>r.id)]),[["ready",[1,2]],["uncovered",[0,3]]]);
  assert.deepEqual(rows.map(r=>r.id),[0,1,2,3]);
});
test("过期单不显示为可派或待补班；空页保留分栏",()=>{
  const rows=[{id:1,matched_count:2}];
  assert.deepEqual(queueLanes(rows,true),[{key:"expired",label:"时段已过",rows}]);
  assert.deepEqual(queueLanes([],false).map(l=>l.rows.length),[0,0]);
});
