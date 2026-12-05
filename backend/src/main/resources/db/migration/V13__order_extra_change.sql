-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
-- 保存已确认的加购变更，不将试算草稿或历史价格写回目录。
CREATE TABLE order_extra_change (
    order_id VARCHAR(36) NOT NULL, order_version INT NOT NULL,
    before_json TEXT NOT NULL, after_json TEXT NOT NULL,
    before_amount BIGINT NOT NULL, after_amount BIGINT NOT NULL,
    before_end VARCHAR(16) NOT NULL, after_end VARCHAR(16) NOT NULL,
    reason VARCHAR(200) NOT NULL, actor_name VARCHAR(80) NOT NULL, saved_at BIGINT NOT NULL,
    PRIMARY KEY(order_id,order_version), FOREIGN KEY(order_id) REFERENCES cleaning_order(id)
);
