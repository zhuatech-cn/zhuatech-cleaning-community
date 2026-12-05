-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
-- 旧服务保持全员可派；名单按版本留存，不更改历史预约与履约记录。
ALTER TABLE service_catalog ADD COLUMN restricted_workers SMALLINT NOT NULL DEFAULT 0;
ALTER TABLE service_catalog ADD COLUMN scope_version INT NOT NULL DEFAULT 0;
CREATE TABLE service_worker_scope (
    service_id VARCHAR(36) NOT NULL,
    scope_version INT NOT NULL,
    worker_id VARCHAR(36) NOT NULL,
    PRIMARY KEY(service_id,scope_version,worker_id),
    FOREIGN KEY(service_id) REFERENCES service_catalog(id),
    FOREIGN KEY(worker_id) REFERENCES account(id)
);
