-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
-- 只保存枚举值。历史地址与原预约均标为未约定，不从用户备注推断现场条件。
ALTER TABLE customer_address ADD COLUMN entry_mode VARCHAR(20) NOT NULL DEFAULT 'UNSPECIFIED';
ALTER TABLE customer_address ADD COLUMN pet_notice VARCHAR(20) NOT NULL DEFAULT 'UNSPECIFIED';
ALTER TABLE cleaning_order ADD COLUMN entry_mode VARCHAR(20) NOT NULL DEFAULT 'UNSPECIFIED';
ALTER TABLE cleaning_order ADD COLUMN pet_notice VARCHAR(20) NOT NULL DEFAULT 'UNSPECIFIED';
