-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
-- 一次已验收服务一份评价；不把客户反馈作为验收、支付或工资计算依据。
CREATE TABLE visit_feedback (
    order_id VARCHAR(36) PRIMARY KEY, customer_id VARCHAR(36) NOT NULL, score INT NOT NULL,
    comment_text VARCHAR(500) NOT NULL, follow_state VARCHAR(12) NOT NULL,
    next_contact BIGINT, public_reply VARCHAR(500), version INT NOT NULL,
    created_at BIGINT NOT NULL, updated_at BIGINT NOT NULL,
    CHECK(score BETWEEN 1 AND 5), FOREIGN KEY(order_id) REFERENCES cleaning_order(id),
    FOREIGN KEY(customer_id) REFERENCES account(id)
);
CREATE INDEX idx_feedback_follow ON visit_feedback(follow_state,next_contact,created_at);
CREATE TABLE feedback_contact (
    order_id VARCHAR(36) NOT NULL, feedback_version INT NOT NULL, action_code VARCHAR(16) NOT NULL,
    staff_id VARCHAR(36) NOT NULL, staff_name VARCHAR(80) NOT NULL, internal_note VARCHAR(500) NOT NULL,
    next_contact BIGINT, public_reply VARCHAR(500), created_at BIGINT NOT NULL,
    PRIMARY KEY(order_id,feedback_version), FOREIGN KEY(order_id) REFERENCES visit_feedback(order_id),
    FOREIGN KEY(staff_id) REFERENCES account(id)
);
