import test from "node:test";
import assert from "node:assert/strict";
import {propertyVisit,entryModes,visitChoices} from "../src/propertyVisit.js";

test("上门约定仅展示明确选择，不把未提供显示为无宠物",()=>{
  assert.equal(propertyVisit({entry_mode:"UNSPECIFIED",pet_notice:"UNSPECIFIED"}),"");
  assert.equal(propertyVisit(null),"");
  assert.equal(propertyVisit({entry_mode:"CALL",pet_notice:"SEPARATED"}),"到达后致电联系人；客户会提前隔离宠物");
  assert.equal(propertyVisit({entry_mode:"other",pet_notice:"PRESENT"}),"现场有宠物");
  assert.equal(visitChoices(entryModes)[0].value,"UNSPECIFIED");
});
