-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
-- 预约人在选地址与提交之间若地址簿变化，要求重新确认；不修改已生成订单快照。
ALTER TABLE customer_address ADD COLUMN version INT NOT NULL DEFAULT 0;
