// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
/** 对照最新目录保留有效选择；不替客户缩减数量或确认不含已下架项目的订单。 */
export function reconcileSelection(catalog, serviceId, quantities, previous) {
  if (!catalog.services.some((row) => row.id === serviceId && row.active)) {
    return { serviceId: "", quantities: {}, issues: ["所选服务已停用，请重新选择保洁服务。"] };
  }
  const current = new Map(catalog.extras.filter((x) => x.active && x.service_id === serviceId).map((x) => [x.id, x]));
  const kept = {}, issues = [];
  for (const [id, quantity] of Object.entries(quantities)) {
    if (!quantity) continue;
    const row = current.get(id);
    const name = row?.title || previous.extras.find((x) => x.id === id)?.title || "加购项目";
    if (!row) issues.push(name + "已下架，已从选择中移除。");
    else if (quantity > row.max_qty) issues.push(name + "现限购" + row.max_qty + "份，请重新选择数量。");
    else kept[id] = quantity;
  }
  return { serviceId, quantities: kept, issues };
}

/** 不根据文本猜测；预填与当前地址簿不一致时必须重新选择。 */
export function reusableAddress(rows,preset) {
  return !preset?.addressId || rows.some(x=>x.id===preset.addressId && !!x.active && !!x.area_active
      && x.version===preset.addressVersion);
}

/** 已移除的加购与单次预约不得把陈旧的周期选项送到后端。 */
export function activeFirstOnly(visits,selections,firstOnly) {
  return visits>1 ? selections.filter(x=>firstOnly.includes(x.extraId)).map(x=>x.extraId).sort() : [];
}
