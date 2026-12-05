-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
-- 只保存该客户自己的变更摘要，不复制调度内部原因、员工资料或上门约定。
CREATE TABLE customer_booking_notice (
    id VARCHAR(36) PRIMARY KEY, recipient_id VARCHAR(36) NOT NULL, order_id VARCHAR(36) NOT NULL,
    order_version INT NOT NULL, kind VARCHAR(20) NOT NULL, snapshot_start VARCHAR(16) NOT NULL,
    snapshot_end VARCHAR(16) NOT NULL, new_start VARCHAR(16), new_end VARCHAR(16),
    before_amount BIGINT, after_amount BIGINT, created_at BIGINT NOT NULL, seen_at BIGINT,
    FOREIGN KEY(recipient_id) REFERENCES account(id), FOREIGN KEY(order_id) REFERENCES cleaning_order(id),
    CONSTRAINT uq_customer_booking_notice UNIQUE(recipient_id,order_id,order_version)
);
CREATE INDEX idx_customer_booking_inbox ON customer_booking_notice(recipient_id,seen_at,created_at,id);
