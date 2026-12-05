-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
-- 不复制地址、联系人、办理原因、价格或其他人员的信息。
CREATE TABLE worker_notice (
    id VARCHAR(36) PRIMARY KEY, recipient_id VARCHAR(36) NOT NULL, order_id VARCHAR(36) NOT NULL,
    order_version INT NOT NULL, kind VARCHAR(20) NOT NULL, snapshot_start VARCHAR(16) NOT NULL,
    snapshot_end VARCHAR(16) NOT NULL, created_at BIGINT NOT NULL, seen_at BIGINT,
    CONSTRAINT uq_worker_notice_change UNIQUE(recipient_id,order_id,order_version),
    FOREIGN KEY(recipient_id) REFERENCES account(id), FOREIGN KEY(order_id) REFERENCES cleaning_order(id)
);
CREATE INDEX idx_worker_notice_inbox ON worker_notice(recipient_id,seen_at,created_at,id);
