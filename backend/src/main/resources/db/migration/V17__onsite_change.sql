-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
CREATE TABLE onsite_change (
    id VARCHAR(36) PRIMARY KEY, order_id VARCHAR(36) NOT NULL, order_version INT NOT NULL,
    change_type VARCHAR(12) NOT NULL, proposed_start VARCHAR(16), reason VARCHAR(500) NOT NULL,
    state VARCHAR(12) NOT NULL, open_marker INT, created_at BIGINT NOT NULL,
    resolved_at BIGINT, resolved_by VARCHAR(36), decision_note VARCHAR(500),
    FOREIGN KEY(order_id) REFERENCES cleaning_order(id), FOREIGN KEY(resolved_by) REFERENCES account(id),
    UNIQUE(order_id,open_marker), UNIQUE(order_id,order_version),
    CHECK(open_marker IS NULL OR open_marker=1),
    CHECK((state='OPEN' AND open_marker IS NOT NULL AND open_marker=1) OR (state IN ('APPROVED','DECLINED','WITHDRAWN') AND open_marker IS NULL))
);
CREATE INDEX idx_onsite_queue ON onsite_change(state,created_at);
