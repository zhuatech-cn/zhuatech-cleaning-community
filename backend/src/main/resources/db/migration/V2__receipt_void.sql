-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
ALTER TABLE receipt ADD COLUMN voided_at BIGINT;
ALTER TABLE receipt ADD COLUMN voided_by VARCHAR(36);
ALTER TABLE receipt ADD COLUMN void_reason VARCHAR(500);
