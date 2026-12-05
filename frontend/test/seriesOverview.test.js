import test from "node:test";
import assert from "node:assert/strict";
import {seriesOverview} from "../src/seriesOverview.js";

test("周期清单以原单金额和计划工时为准，查看筛选不改变全组汇总",()=>{
  const rows=[{state:"CANCELLED",amount_cent:25000,duration_min:180,extras:[{title:"冰箱",quantity:1}]},
    {state:"DONE",amount_cent:20000,duration_min:150,extras:[]},{state:"PENDING",amount_cent:23000,duration_min:165,extras:[{title:"玻璃",quantity:1}]}];
  const data=seriesOverview(rows,"EXTRAS");assert.equal(data.cents,43000);assert.equal(data.minutes,315);
  assert.equal(data.active,2);assert.equal(data.withExtras,2);assert.equal(data.cancelled,1);
  assert.deepEqual(data.shown,[rows[0],rows[2]]);
  assert.deepEqual(seriesOverview(rows,"CANCELLED").shown,[rows[0]]);
  assert.equal(seriesOverview([rows[0]]).cents,0);
});
