-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
-- 每次预约独立保留客户明确选择的意愿；历史单不推定为偏好，不产生实际派工。
CREATE TABLE order_worker_preference (
    order_id VARCHAR(36) PRIMARY KEY,
    worker_id VARCHAR(36) NOT NULL,
    worker_name VARCHAR(80) NOT NULL,
    CONSTRAINT fk_visit_pref_order FOREIGN KEY (order_id) REFERENCES cleaning_order(id),
    CONSTRAINT fk_visit_pref_worker FOREIGN KEY (worker_id) REFERENCES account(id)
);
