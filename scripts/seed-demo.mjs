// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
// 仅对隔离演示库执行；无真实地址、人员资料或支付调用。
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import { randomUUID } from "node:crypto";
import {waitForLocalReady} from "./local-readiness.mjs";
const dir = new URL("../var/demo/", import.meta.url);
const marker = new URL("fixture.json", dir);
if (existsSync(marker)) throw Error("演示数据已初始化，不重复写入");
const base=await waitForLocalReady(process.env.PORT || 18961);
const passwords = JSON.parse(
  readFileSync(new URL("credentials.json", dir), "utf8"),
);
async function call(path, body, token) {
  const headers = {
    "Content-Type": "application/json",
    "Idempotency-Key": randomUUID(),
  };
  if (token) headers.Authorization = "Bearer " + token;
  const response = await fetch(base + path, {
    method: body === undefined ? "GET" : "POST",
    headers,
    redirect:"error",
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(10000),
  });
  const result = await response.json();
  if (!response.ok)
    throw Error(path + ": " + response.status + " " + result.error);
  return result;
}
const token = (
  await call("/login", { username: "admin", password: passwords.admin })
).token;
const admin = (path, body) => call(path, body, token);
const data = await admin("/directory");
if (data.users.length !== 1 || data.services.length || data.areas.length)
  throw Error("仅支持初始化空演示库");
const accounts = {};
for (const [username, name, role] of [
  ["dispatch", "演示调度", "DISPATCH"],
  ["worker", "演示保洁员", "WORKER"],
  ["customer", "演示客户", "CUSTOMER"],
  ["finance", "演示财务", "FINANCE"],
]) {
  accounts[username] = (
    await admin("/accounts", {
      username,
      name,
      role,
      password: passwords[username],
    })
  ).id;
}
const areaId = (await admin("/areas", { title: "浦东新区", active: true })).id;
const addressId = (
  await admin("/addresses", {
    customerId: accounts.customer,
    areaId,
    name: "演示客户",
    phone: "10000",
    address: "培训园区 A 楼（虚构）",
  })
).id;
const full = (title, description, priceCent, durationMin, checklist) =>
  admin("/services", {
    title,
    description,
    priceCent,
    durationMin,
    checklist,
    version: 0,
    active: true,
  });
const serviceId = (
  await full("日常保洁", "地面、家具表面、厨房台面与卫生间清洁", 15900, 120, [
    "地面清洁",
    "台面擦拭",
    "垃圾清理",
  ])
).id;
await full("深度保洁", "包含日常项目及厨房、卫生间重点清洁", 32900, 240, [
  "厨房去油",
  "卫生间除垢",
  "地面清洁",
]);
const extraId = (
  await admin("/extras", {
    serviceId,
    title: "冰箱内部清洁",
    priceCent: 3900,
    durationMin: 30,
    maxQty: 2,
    version: 0,
    active: true,
  })
).id;
await admin("/extras", {
  serviceId,
  title: "室内玻璃清洁",
  priceCent: 4900,
  durationMin: 45,
  maxQty: 3,
  version: 0,
  active: true,
});
const slots = [1, 2, 3].map((delta) =>
  new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Shanghai" }).format(
    new Date(Date.now() + delta * 86400000),
  ),
);
const ids = [];
for (let i = 0; i < slots.length; i++) {
  const date = slots[i];
  await admin("/shifts", {
    workerId: accounts.worker,
    areaId,
    start: date + "T08:00",
    end: date + "T18:00",
  });
  const extras = i === 1 ? [] : [{ extraId, quantity: 1 }];
  const q = await admin("/quote", { serviceId, extras });
  const order = (
    await admin("/orders", {
      customerId: accounts.customer,
      addressId,
      serviceId,
      extras,
      quoteFingerprint: q.fingerprint,
      start: date + "T09:00",
      visits: 1,
      intervalDays: 7,
      note: "演示预约",
    })
  ).ids[0];
  ids.push(order);
  if (i === 0)
    await admin("/orders/" + order + "/actions", {
      action: "ASSIGN",
      version: 0,
      workerId: accounts.worker,
    });
}
writeFileSync(
  marker,
  JSON.stringify(
    { accounts, areaId, serviceId, addressId, extraId, ids, slots },
    null,
    2,
  ) + "\n",
  { mode: 0o600, flag: "wx" },
);
await admin("/logout", {});
console.log("演示库已初始化：3 张预约、2 项服务、2 项加购、3 个班次。");
