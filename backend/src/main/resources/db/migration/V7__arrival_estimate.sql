-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
-- 仅保留本轮接单有效的预估；历史值由 order_event 追溯，旧单无需回填。
ALTER TABLE cleaning_order ADD COLUMN arrival_eta VARCHAR(16);
