// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import test from "node:test";
import assert from "node:assert/strict";
import { travelLabel } from "../src/travelAdvice.js";
test("转场显示保留零分钟、区分前后单，不将缺失提示显示为警告",()=>{
  assert.equal(travelLabel(null),"");
  assert.equal(travelLabel({thresholdMinutes:30,beforeMinutes:null,afterMinutes:5}),"跨址转场：距后单 5 分钟（建议 30 分钟）");
  assert.equal(travelLabel({thresholdMinutes:30,beforeMinutes:0,afterMinutes:12}),"跨址转场：距前单 0 分钟，距后单 12 分钟（建议 30 分钟）");
});
