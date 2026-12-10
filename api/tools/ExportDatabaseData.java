import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;

// 只读当前业务库，按一致性快照更新 data.sql；日志只输出表名和数量。
public class ExportDatabaseData {
    private static final List<String> TABLES = List.of("user", "product", "orders", "order_item", "cart", "payment",
        "seckill_activity", "seckill_purchase", "product_favorite", "product_notification_event",
        "product_notification", "order_notification", "order_shipment_notification", "shipping_address", "announcement_notification", "announcement_publication");
    private static final Set<String> NUMERIC = Set.of("tinyint", "smallint", "mediumint", "int", "bigint", "decimal", "float", "double");
    private static final Set<String> BINARY = Set.of("binary", "varbinary", "tinyblob", "blob", "mediumblob", "longblob", "bit");
    private record Column(String name, String type) {}
    private static final Properties CHECKSUMS = new Properties();

    public static void main(String[] args) throws Exception {
        Properties settings = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(".env"), StandardCharsets.UTF_8)) { settings.load(reader); }
        String database = setting(settings, "DB_NAME", "mall_platform");
        CHECKSUMS.setProperty("database", database);
        String url = "jdbc:mysql://" + setting(settings,"DB_HOST","localhost") + ":" + setting(settings,"DB_PORT","3306")
            + "/" + database + "?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true";
        StringBuilder sql = new StringBuilder("""
            /*
             * Prompt Pals 当前业务库数据快照。
             * 先执行 schema.sql，再执行本文件；仅在16张业务表全部为空时恢复快照。
             * 有数据的业务库会跳过恢复，不覆盖现有记录；可重复执行。
             * 所有记录来自当前数据库，空表不添加数据，生成列由 MySQL 计算。
             * 通过 tools/ExportDatabaseData.java 重新同步，导出过程不修改数据库。
             */

            """);
        sql.append("-- 同步时间：").append(LocalDateTime.now(ZoneId.of("Asia/Shanghai"))
            .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))).append(" Asia/Shanghai\n");
        sql.append("USE ").append(identifier(database)).append(";\n\nSET time_zone = '+08:00';\nSTART TRANSACTION;\n\n");
        sql.append("SET @mall_restore_data = IF(\n");
        for (int i=0;i<TABLES.size();i++) sql.append(i==0 ? "  " : "  AND ")
            .append("(SELECT COUNT(*) FROM ").append(identifier(TABLES.get(i))).append(") = 0\n");
        sql.append("  , 1, 0\n);\n");
        try (var connection = DriverManager.getConnection(url, setting(settings,"DB_USERNAME","root"), setting(settings,"DB_PASSWORD",""))) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            try (var statement=connection.createStatement()) { statement.execute("SET time_zone = '+08:00'"); }
            connection.setAutoCommit(false);
            // 在导出任何表前建立同一个 InnoDB 一致性视图。
            try (var statement=connection.createStatement()) { statement.execute("START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY"); }
            for (String table : TABLES) export(connection, database, table, sql);
            connection.rollback();
        }
        sql.append("\nCOMMIT;\n");
        Path output = Path.of("src/main/resources/db/data.sql");
        Path temporary = Files.createTempFile(output.getParent(), "data-export-", ".tmp");
        try {
            Files.writeString(temporary, sql.toString(), StandardCharsets.UTF_8);
            try { Files.move(temporary, output, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE); }
            catch (java.nio.file.AtomicMoveNotSupportedException error) { Files.move(temporary, output, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temporary); }
        Files.createDirectories(Path.of("target"));
        try (var writer=Files.newBufferedWriter(Path.of("target/data-snapshot-manifest.properties"),StandardCharsets.UTF_8)) {
            CHECKSUMS.store(writer, "Exported row counts, column order, primary keys and SHA-256 checksums");
        }
        System.out.println("data.sql synchronized. Source database was read only.");
    }

    private static void export(Connection connection, String database, String table, StringBuilder sql) throws Exception {
        List<Column> columns = new ArrayList<>();
        try (var query=connection.prepareStatement("SELECT COLUMN_NAME, DATA_TYPE FROM information_schema.columns WHERE table_schema=? AND table_name=? AND COALESCE(GENERATION_EXPRESSION,'')='' ORDER BY ORDINAL_POSITION")) {
            query.setString(1,database); query.setString(2,table);
            try (var rows=query.executeQuery()) { while(rows.next()) columns.add(new Column(rows.getString(1),rows.getString(2))); }
        }
        if (columns.isEmpty()) throw new IllegalStateException("Missing business table: "+table);
        TreeMap<Short,String> primary = new TreeMap<>();
        try (var keys=connection.getMetaData().getPrimaryKeys(database,null,table)) {
            while(keys.next()) primary.put(keys.getShort("KEY_SEQ"),keys.getString("COLUMN_NAME"));
        }
        if (primary.isEmpty()) throw new IllegalStateException("Missing primary key: "+table);
        String columnNames = String.join(", ", columns.stream().map(column->identifier(column.name())).toList());
        String order = String.join(", ", primary.values().stream().map(ExportDatabaseData::identifier).toList());
        sql.append("\n/* ---------- ").append(table).append(" ---------- */\n");
        int count = 0;
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try (var statement=connection.createStatement(); var rows=statement.executeQuery("SELECT "+columnNames+" FROM "+identifier(table)+" ORDER BY "+order)) {
            while(rows.next()) {
                if(count==0) sql.append("INSERT INTO ").append(identifier(table)).append(" (").append(columnNames).append(")\n");
                else sql.append("UNION ALL\n");
                List<String> values=new ArrayList<>();
                for(int i=0;i<columns.size();i++) {
                    values.add(literal(rows,i+1,columns.get(i).type()));
                    String value=rows.getString(i+1);
                    byte[] bytes=value==null?null:value.getBytes(StandardCharsets.UTF_8);
                    digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes==null?-1:bytes.length).array());
                    if(bytes!=null) digest.update(bytes);
                }
                sql.append("SELECT ").append(String.join(", ",values)).append("\nWHERE @mall_restore_data = 1\n");
                count++;
            }
        }
        if(count>0) sql.setCharAt(sql.length()-1,';');
        else sql.append("-- 当前表为空。\n");
        sql.append("\n");
        CHECKSUMS.setProperty(table+".columns",String.join(",",columns.stream().map(Column::name).toList()));
        CHECKSUMS.setProperty(table+".order",String.join(",",primary.values()));
        CHECKSUMS.setProperty(table+".count",String.valueOf(count));
        CHECKSUMS.setProperty(table+".sha256",HexFormat.of().formatHex(digest.digest()));
        System.out.println(table+": "+count+" rows");
    }

    private static String literal(ResultSet rows,int index,String type) throws Exception {
        Object value=rows.getObject(index);
        if(value==null) return "NULL";
        if(BINARY.contains(type)) return "0x"+HexFormat.of().formatHex(rows.getBytes(index));
        if(NUMERIC.contains(type)) {
            if(value instanceof Boolean flag) return flag?"1":"0";
            return value instanceof java.math.BigDecimal decimal ? decimal.toPlainString() : value.toString();
        }
        String text=rows.getString(index);
        if(text.indexOf('\\')>=0 || text.chars().anyMatch(Character::isISOControl))
            return "CONVERT(0x"+HexFormat.of().formatHex(text.getBytes(StandardCharsets.UTF_8))+" USING utf8mb4)";
        return "'"+text.replace("'","''")+"'";
    }

    private static String identifier(String value) { return "`"+value.replace("`","``")+"`"; }
    private static String setting(Properties settings,String name,String fallback) { String value=System.getenv(name);return value==null?settings.getProperty(name,fallback):value; }
}
