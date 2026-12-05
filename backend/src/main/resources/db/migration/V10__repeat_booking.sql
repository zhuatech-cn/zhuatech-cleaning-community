-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
-- 地址簿来源和历史服务来源只用于再次预约，不回写历史地址、不继承派工或实收。
ALTER TABLE cleaning_order ADD COLUMN booking_address_id VARCHAR(36);
ALTER TABLE cleaning_order ADD COLUMN repeat_source_id VARCHAR(36);
ALTER TABLE cleaning_order ADD CONSTRAINT fk_order_booking_address FOREIGN KEY (booking_address_id) REFERENCES customer_address(id);
ALTER TABLE cleaning_order ADD CONSTRAINT fk_order_repeat_source FOREIGN KEY (repeat_source_id) REFERENCES cleaning_order(id);
