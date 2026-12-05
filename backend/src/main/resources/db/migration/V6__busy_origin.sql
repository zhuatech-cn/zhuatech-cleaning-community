-- 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
-- 改约试排只排除当前订单，不能把同一员工的其他服务或停派排除掉。
CREATE OR REPLACE VIEW worker_busy_slot AS
SELECT worker_id,start_at,end_at,id AS order_id FROM cleaning_order
WHERE worker_id IS NOT NULL AND state IN ('ASSIGNED','ACCEPTED','ARRIVED','WORKING')
UNION ALL
SELECT s.worker_id,b.start_at,b.end_at,NULL AS order_id FROM shift_block b JOIN worker_shift s ON s.id=b.shift_id
WHERE b.active=1 AND s.active=1;
