-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
-- 每次开工产生一个独立履约轮次；保留历次快照，不为历史完工单补造勾选。
CREATE TABLE visit_checkpoint (
    order_id VARCHAR(36) NOT NULL,
    start_event_id BIGINT NOT NULL,
    order_version INT NOT NULL,
    checked_json TEXT NOT NULL,
    actor_id VARCHAR(36) NOT NULL,
    saved_at BIGINT NOT NULL,
    PRIMARY KEY(order_id, start_event_id, order_version),
    FOREIGN KEY(order_id) REFERENCES cleaning_order(id),
    FOREIGN KEY(start_event_id) REFERENCES order_event(id),
    FOREIGN KEY(actor_id) REFERENCES account(id)
);
