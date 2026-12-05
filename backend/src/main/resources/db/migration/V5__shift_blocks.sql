-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
-- 临时停派只属于一次班次，并非人事请假记录；撤销后保留历史。
CREATE TABLE shift_block (
    id VARCHAR(36) PRIMARY KEY, shift_id VARCHAR(36) NOT NULL,
    start_at VARCHAR(16) NOT NULL, end_at VARCHAR(16) NOT NULL,
    kind VARCHAR(16) NOT NULL, active SMALLINT NOT NULL,
    CONSTRAINT fk_block_shift FOREIGN KEY (shift_id) REFERENCES worker_shift(id)
);
CREATE INDEX idx_block_shift_slot ON shift_block(shift_id,active,start_at,end_at);

-- 客户查空档与调度实际派工复用同一占用口径；已验收或已撤销不占用人力。
CREATE VIEW worker_busy_slot AS
SELECT worker_id,start_at,end_at FROM cleaning_order
WHERE worker_id IS NOT NULL AND state IN ('ASSIGNED','ACCEPTED','ARRIVED','WORKING')
UNION ALL
SELECT s.worker_id,b.start_at,b.end_at FROM shift_block b JOIN worker_shift s ON s.id=b.shift_id
WHERE b.active=1 AND s.active=1;
