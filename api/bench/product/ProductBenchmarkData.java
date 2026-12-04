import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Properties;

import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.ScanCursor;

// 在 api/ 下运行，只维护带专用标记的商品压测样品；不启动应用或消息消费者。
public class ProductBenchmarkData {
    private static final String MARKER = "[product-bench-v2] 毛绒陪伴样品";

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--help")) {
            System.out.println("ProductBenchmarkData.java seed|cleanup [--database <name>]");
            return;
        }
        if ((args.length != 1 && args.length != 3) || !java.util.Set.of("seed", "cleanup").contains(args[0])
            || (args.length == 3 && (!args[1].equals("--database") || !args[2].matches("[A-Za-z0-9_]{1,64}")))) {
            throw new IllegalArgumentException("用法：seed|cleanup [--database <name>]");
        }
        Properties settings = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(".env"), StandardCharsets.UTF_8)) { settings.load(reader); }
        String database = args.length == 3 ? args[2] : setting(settings, "DB_NAME", "mall_platform");
        if (!database.matches("[A-Za-z0-9_]{1,64}")) { throw new IllegalArgumentException("数据库名称无效"); }
        String url = "jdbc:mysql://" + setting(settings, "DB_HOST", "localhost") + ":" + setting(settings, "DB_PORT", "3306")
            + "/" + database + "?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true";
        String file = args[0].equals("seed") ? "bench-product.sql" : "cleanup-product.sql";
        try (Connection connection = DriverManager.getConnection(url, setting(settings, "DB_USERNAME", "root"), setting(settings, "DB_PASSWORD", ""))) {
            if (args[0].equals("seed")) {
                try (var statement = connection.prepareStatement("SELECT COUNT(*) FROM product WHERE id BETWEEN 1001 AND 101000 AND COALESCE(subtitle,'') <> ?")) {
                    statement.setString(1, MARKER);
                    try (var rows = statement.executeQuery()) {
                        rows.next();
                        if (rows.getLong(1) > 0) { throw new IllegalStateException("压测 ID 范围内有其他商品，请改用独立压测库；已有商品未修改。"); }
                    }
                }
            }
            String sql = Files.readString(Path.of("bench/product/sql", file), StandardCharsets.UTF_8);
            try {
                ScriptUtils.executeSqlScript(connection, new EncodedResource(new ByteArrayResource(sql.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8));
            } catch (Exception exception) {
                try (var rollback = connection.createStatement()) { rollback.execute("ROLLBACK"); }
                throw exception;
            }
            try (var statement = connection.prepareStatement("SELECT COUNT(*),COALESCE(SUM(status=1),0),COUNT(DISTINCT category) FROM product WHERE id BETWEEN 1001 AND 101000 AND subtitle=?")) {
                statement.setString(1, MARKER);
                try (var rows = statement.executeQuery()) {
                    rows.next();
                    System.out.printf("数据库 %s：压测样品 %d 件，上架 %d 件，分类 %d 个。%n", database, rows.getLong(1), rows.getLong(2), rows.getLong(3));
                    if (args[0].equals("seed") && rows.getLong(1) != 100000) { throw new IllegalStateException("导入未达到 10 万件，请检查商品 ID 冲突。"); }
                    if (args[0].equals("cleanup") && rows.getLong(1) != 0) { System.out.println("剩余样品已有业务引用，已保留；请在独立测试库完成购买类实验。"); }
                }
            }
        }
        clearProductCaches(settings);
    }

    private static void clearProductCaches(Properties settings) {
        var builder = RedisURI.builder().withHost(setting(settings, "REDIS_HOST", "127.0.0.1"))
            .withPort(Integer.parseInt(setting(settings, "REDIS_PORT", "6379")))
            .withDatabase(Integer.parseInt(setting(settings, "REDIS_DATABASE", "0")))
            .withTimeout(java.time.Duration.ofSeconds(3));
        String password = setting(settings, "REDIS_PASSWORD", "");
        String username = setting(settings, "REDIS_USERNAME", "");
        if (!password.isBlank()) {
            if (username.isBlank()) { builder.withPassword(password.toCharArray()); }
            else { builder.withAuthentication(username, password.toCharArray()); }
        }
        RedisClient client = RedisClient.create(builder.build());
        try (var connection = client.connect()) {
            var commands = connection.sync();
            long removed = 0;
            for (String cache : new String[] { "product:detail", "product:list", "product:count", "product:categories" }) {
                ScanCursor cursor = ScanCursor.INITIAL;
                do {
                    var scan = commands.scan(cursor, ScanArgs.Builder.matches(cache + "::*").limit(1000));
                    if (!scan.getKeys().isEmpty()) { removed += commands.del(scan.getKeys().toArray(String[]::new)); }
                    cursor = scan;
                } while (!cursor.isFinished());
            }
            System.out.println("已清理商品缓存 " + removed + " 项。");
        } catch (RuntimeException exception) {
            System.err.println("商品数据操作已完成，但 Redis 缓存清理失败；恢复 Redis 后重新执行本命令。");
        } finally { client.shutdown(); }
    }

    private static String setting(Properties settings, String name, String fallback) {
        String value = System.getenv(name);
        return value == null ? settings.getProperty(name, fallback) : value;
    }
}
