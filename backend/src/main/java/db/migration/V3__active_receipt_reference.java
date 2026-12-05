package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * 保留原凭证号，仅对未作废记录实施同渠道唯一约束。
 * V1 的匿名索引名称由数据库生成，先识别旧约束，再创建新约束并切换。
 *
 * @author 上海如静知华信息科技有限公司 https://www.zhuatech.cn/
 * @since 2026-11-29
 */
@SuppressWarnings("PMD.ClassNamingConventions") // Flyway requires V<version>__<description>.
public class V3__active_receipt_reference extends BaseJavaMigration {
    /** Flyway 使用当前连接执行迁移，不改写历史凭证与支付金额。 */
    @Override
    public void migrate(Context context) throws SQLException {
        Connection connection = context.getConnection();
        String engine = connection.getMetaData().getDatabaseProductName();
        if (!"MySQL".equals(engine) && !"H2".equals(engine)) {
            throw new SQLException("收款唯一约束迁移仅支持 MySQL 与 H2");
        }
        boolean h2 = "H2".equals(engine);
        String oldConstraint = findOldConstraint(connection, h2 ? connection.getSchema() : connection.getCatalog());
        String quote = connection.getMetaData().getIdentifierQuoteString().strip();
        try (var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE receipt ADD COLUMN current_reference_no VARCHAR(80)");
            statement.executeUpdate("UPDATE receipt SET current_reference_no=reference_no WHERE voided_at IS NULL");
            statement.execute("CREATE UNIQUE INDEX uk_receipt_current_ref ON receipt(channel,current_reference_no)");
            statement.execute("""
                    ALTER TABLE receipt ADD CONSTRAINT ck_receipt_current_ref CHECK (
                      (voided_at IS NULL AND current_reference_no IS NOT NULL AND current_reference_no=reference_no)
                      OR (voided_at IS NOT NULL AND current_reference_no IS NULL)
                    )
                    """);
            statement.execute("ALTER TABLE receipt " + (h2 ? "DROP CONSTRAINT " : "DROP INDEX ")
                    + quote + oldConstraint + quote);
        }
    }

    /** 只匹配 receipt 上由 channel 与 reference_no 构成的唯一约束。 */
    private static String findOldConstraint(Connection connection, String schema) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT t.constraint_name FROM information_schema.table_constraints t
                JOIN information_schema.key_column_usage k
                 ON k.constraint_schema=t.constraint_schema AND k.table_schema=t.table_schema
                 AND k.table_name=t.table_name AND k.constraint_name=t.constraint_name
                WHERE t.table_schema=? AND LOWER(t.table_name)='receipt' AND t.constraint_type='UNIQUE'
                GROUP BY t.constraint_name
                HAVING COUNT(*)=2 AND SUM(CASE WHEN LOWER(k.column_name) IN ('channel','reference_no') THEN 1 ELSE 0 END)=2
                """)) {
            query.setString(1, schema);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) {
                    throw new SQLException("找不到 V1 收款唯一约束");
                }
                String name = rows.getString(1);
                if (!name.matches("[A-Za-z0-9_]+") || rows.next()) {
                    throw new SQLException("旧收款唯一约束名称无效或不唯一");
                }
                return name;
            }
        }
    }
}
