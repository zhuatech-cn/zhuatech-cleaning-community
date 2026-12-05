// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
import test from "node:test";
import assert from "node:assert/strict";
import { activeFirstOnly,reconcileSelection, reusableAddress } from "../src/bookingCatalog.js";

test("仅首次范围随有效加购和次数变化，不能复用失效选择",()=>{
  const selected=[{extraId:"g",quantity:1},{extraId:"f",quantity:2}];
  assert.deepEqual(activeFirstOnly(3,selected,["removed","f"]),["f"]);
  assert.deepEqual(activeFirstOnly(1,selected,["g","f"]),[]);
  assert.deepEqual(activeFirstOnly(2,selected,["g","f"]),["f","g"]);
});

const service = { id: "s", active: 1 };
const glass = { id: "g", title: "玻璃", service_id: "s", max_qty: 3, active: 1 };
const fridge = { ...glass, id: "f", title: "冰箱" };
const previous = { services: [service], extras: [glass, fridge] };
const check = (catalog) => reconcileSelection(catalog, "s", { g: 2, f: 1 }, previous);

test("目录刷新保留仍有效的加购数量", () => {
  assert.deepEqual(check(previous), { serviceId: "s", quantities: { g: 2, f: 1 }, issues: [] });
});
test("限购降低时不静默减量，并保留其他有效项", () => {
  const r = check({ services: [service], extras: [{ ...glass, max_qty: 1 }, fridge] });
  assert.deepEqual(r.quantities, { f: 1 });
  assert.match(r.issues.join(""), /玻璃现限购1份/);
});
test("缺失或停用的加购按原名称提示", () => {
  const r = check({ services: [service], extras: [{ ...glass, active: 0 }] });
  assert.deepEqual(r.quantities, {});
  assert.equal(r.issues.length, 2);
  assert.match(r.issues.join(""), /冰箱已下架/);
});
test("主服务下架需重新选择，不保留任何加购", () => {
  const r = check({ services: [], extras: [] });
  assert.equal(r.serviceId, "");
  assert.deepEqual(r.quantities, {});
  assert.match(r.issues[0], /服务已停用/);
});
test("复约地址只在 ID、版本和两级启用状态匹配时自动带入",()=>{
  const row={id:"a",version:0,active:1,area_active:1},preset={addressId:"a",addressVersion:0};
  assert.equal(reusableAddress([row],preset),true);
  for(const patch of [{id:"b"},{version:1},{active:0},{area_active:0}])
    assert.equal(reusableAddress([{...row,...patch}],preset),false);
  assert.equal(reusableAddress([],undefined),true);
});
