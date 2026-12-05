-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
-- 商业授权或定制开发请微信添加微信号zhuatech或zhuatech2进行咨询。
CREATE TABLE write_guard (id INT PRIMARY KEY);
INSERT INTO write_guard (id) VALUES (1);
CREATE TABLE account (
    id VARCHAR(36) PRIMARY KEY, username VARCHAR(40) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL, display_name VARCHAR(80) NOT NULL,
    role_code VARCHAR(20) NOT NULL, active SMALLINT NOT NULL
);
CREATE TABLE login_session (
    token_hash CHAR(64) PRIMARY KEY, account_id VARCHAR(36) NOT NULL,
    expires_at BIGINT NOT NULL,
    CONSTRAINT fk_session_account FOREIGN KEY (account_id) REFERENCES account(id)
);
CREATE INDEX idx_session_account ON login_session(account_id);
CREATE INDEX idx_session_expire ON login_session(expires_at);
CREATE TABLE service_area (
    id VARCHAR(36) PRIMARY KEY, title VARCHAR(80) NOT NULL UNIQUE,
    active SMALLINT NOT NULL
);
CREATE TABLE service_catalog (
    id VARCHAR(36) PRIMARY KEY, title VARCHAR(80) NOT NULL UNIQUE,
    description VARCHAR(500) NOT NULL, price_cent BIGINT NOT NULL, duration_min INT NOT NULL,
    checklist VARCHAR(1000) NOT NULL, version INT NOT NULL, active SMALLINT NOT NULL
);
CREATE TABLE service_extra (
    id VARCHAR(36) PRIMARY KEY, service_id VARCHAR(36) NOT NULL,
    title VARCHAR(80) NOT NULL, price_cent BIGINT NOT NULL, duration_min INT NOT NULL,
    max_qty INT NOT NULL, version INT NOT NULL, active SMALLINT NOT NULL,
    UNIQUE (service_id, title),
    CONSTRAINT fk_extra_service FOREIGN KEY (service_id) REFERENCES service_catalog(id)
);
CREATE TABLE customer_address (
    id VARCHAR(36) PRIMARY KEY, customer_id VARCHAR(36) NOT NULL, area_id VARCHAR(36) NOT NULL,
    contact_name VARCHAR(80) NOT NULL, phone VARCHAR(32) NOT NULL, address_text VARCHAR(300) NOT NULL,
    active SMALLINT NOT NULL,
    CONSTRAINT fk_address_customer FOREIGN KEY (customer_id) REFERENCES account(id),
    CONSTRAINT fk_address_area FOREIGN KEY (area_id) REFERENCES service_area(id)
);
CREATE INDEX idx_address_customer ON customer_address(customer_id, active);
CREATE TABLE worker_shift (
    id VARCHAR(36) PRIMARY KEY, worker_id VARCHAR(36) NOT NULL, area_id VARCHAR(36) NOT NULL,
    start_at VARCHAR(16) NOT NULL, end_at VARCHAR(16) NOT NULL, active SMALLINT NOT NULL,
    CONSTRAINT fk_shift_worker FOREIGN KEY (worker_id) REFERENCES account(id),
    CONSTRAINT fk_shift_area FOREIGN KEY (area_id) REFERENCES service_area(id)
);
CREATE INDEX idx_shift_worker ON worker_shift(worker_id, active, start_at, end_at);
CREATE INDEX idx_shift_area ON worker_shift(area_id, active, start_at, end_at);
CREATE TABLE cleaning_order (
    id VARCHAR(36) PRIMARY KEY, order_no VARCHAR(32) NOT NULL UNIQUE,
    series_id VARCHAR(36) NOT NULL, customer_id VARCHAR(36) NOT NULL, worker_id VARCHAR(36),
    service_id VARCHAR(36) NOT NULL, service_title VARCHAR(80) NOT NULL, area_id VARCHAR(36) NOT NULL,
    address_text VARCHAR(300) NOT NULL, contact_name VARCHAR(80) NOT NULL, phone VARCHAR(32) NOT NULL,
    start_at VARCHAR(16) NOT NULL, end_at VARCHAR(16) NOT NULL, duration_min INT NOT NULL,
    amount_cent BIGINT NOT NULL, paid_cent BIGINT NOT NULL DEFAULT 0, version INT NOT NULL DEFAULT 0,
    state VARCHAR(24) NOT NULL, customer_note VARCHAR(500) NOT NULL, checklist VARCHAR(1000) NOT NULL,
    work_note VARCHAR(500), accepted_at BIGINT, finished_at BIGINT,
    gmt_create BIGINT NOT NULL, gmt_modified BIGINT NOT NULL,
    CONSTRAINT fk_order_customer FOREIGN KEY (customer_id) REFERENCES account(id),
    CONSTRAINT fk_order_worker FOREIGN KEY (worker_id) REFERENCES account(id),
    CONSTRAINT fk_order_service FOREIGN KEY (service_id) REFERENCES service_catalog(id),
    CONSTRAINT fk_order_area FOREIGN KEY (area_id) REFERENCES service_area(id)
);
CREATE INDEX idx_order_worker_slot ON cleaning_order(worker_id, start_at, end_at);
CREATE INDEX idx_order_customer_slot ON cleaning_order(customer_id, start_at, end_at);
CREATE INDEX idx_order_day_state ON cleaning_order(start_at, state);
CREATE INDEX idx_order_series ON cleaning_order(series_id);
CREATE TABLE order_line (
    id VARCHAR(36) PRIMARY KEY, order_id VARCHAR(36) NOT NULL, item_type VARCHAR(12) NOT NULL,
    item_id VARCHAR(36) NOT NULL, title VARCHAR(80) NOT NULL, quantity INT NOT NULL,
    unit_cent BIGINT NOT NULL, unit_min INT NOT NULL,
    CONSTRAINT fk_line_order FOREIGN KEY (order_id) REFERENCES cleaning_order(id)
);
CREATE INDEX idx_line_order ON order_line(order_id, item_type);
CREATE TABLE order_event (
    id BIGINT AUTO_INCREMENT PRIMARY KEY, order_id VARCHAR(36) NOT NULL,
    actor_id VARCHAR(36) NOT NULL, actor_name VARCHAR(80) NOT NULL, action_code VARCHAR(24) NOT NULL,
    before_state VARCHAR(24), after_state VARCHAR(24) NOT NULL, note VARCHAR(1000) NOT NULL,
    gmt_create BIGINT NOT NULL,
    CONSTRAINT fk_event_order FOREIGN KEY (order_id) REFERENCES cleaning_order(id)
);
CREATE INDEX idx_event_order ON order_event(order_id, id);
CREATE TABLE receipt (
    id VARCHAR(36) PRIMARY KEY, order_id VARCHAR(36) NOT NULL, amount_cent BIGINT NOT NULL,
    channel VARCHAR(20) NOT NULL, reference_no VARCHAR(80) NOT NULL,
    actor_id VARCHAR(36) NOT NULL, gmt_create BIGINT NOT NULL,
    UNIQUE (channel, reference_no),
    CONSTRAINT fk_receipt_order FOREIGN KEY (order_id) REFERENCES cleaning_order(id)
);
CREATE INDEX idx_receipt_order ON receipt(order_id, gmt_create);
CREATE TABLE submitted_request (
    actor_id VARCHAR(36) NOT NULL, request_key VARCHAR(64) NOT NULL,
    fingerprint CHAR(64) NOT NULL, response_text VARCHAR(8000) NOT NULL, gmt_create BIGINT NOT NULL,
    PRIMARY KEY (actor_id, request_key)
);
CREATE TABLE admin_event (
    id BIGINT AUTO_INCREMENT PRIMARY KEY, actor_id VARCHAR(36) NOT NULL, actor_name VARCHAR(80) NOT NULL,
    action_code VARCHAR(32) NOT NULL, object_id VARCHAR(36) NOT NULL, gmt_create BIGINT NOT NULL
);
