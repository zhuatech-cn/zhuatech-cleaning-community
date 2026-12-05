// 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
export const entryModes={UNSPECIFIED:"未约定",DOORBELL:"到门按铃",CALL:"到达后致电联系人",RECEPTION:"先到前台登记"};
export const petNotices={UNSPECIFIED:"未提供",PRESENT:"现场有宠物",SEPARATED:"客户会提前隔离宠物"};
export const visitChoices=labels=>Object.entries(labels).map(([value,label])=>({value,label}));
/** 不把未提供解释成没有宠物或已经获得入户许可。 */
export function propertyVisit(row){
  return [row?.entry_mode && row.entry_mode!=="UNSPECIFIED" && entryModes[row.entry_mode],
    row?.pet_notice && row.pet_notice!=="UNSPECIFIED" && petNotices[row.pet_notice]].filter(Boolean).join("；");
}
