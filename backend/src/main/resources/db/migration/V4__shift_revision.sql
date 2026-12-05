-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
ALTER TABLE worker_shift ADD COLUMN version INT NOT NULL DEFAULT 0;
ALTER TABLE admin_event ADD COLUMN detail VARCHAR(600);
