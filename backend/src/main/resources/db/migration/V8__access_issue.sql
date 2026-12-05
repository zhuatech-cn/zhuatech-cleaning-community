-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
-- 原单只保留本次未解决原因；历次报告与解除另有 order_event 审计记录。
ALTER TABLE cleaning_order ADD COLUMN access_issue VARCHAR(32);
CREATE INDEX idx_order_access_issue ON cleaning_order(state, access_issue, start_at);
