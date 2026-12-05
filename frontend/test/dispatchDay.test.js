// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import test from "node:test";
import assert from "node:assert/strict";
import { validCalendarDay } from "../src/shiftDates.js";

test("待派订单链接仅把有效的上门日期带入排班日历", () => {
  assert.equal(validCalendarDay("2028-02-29"), true);
  for (const day of ["2026-02-29","2026-00-12","2026-01-32","",null,"next"]) {
    assert.equal(validCalendarDay(day), false);
  }
});
