import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Properties;

import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

// 在 api/ 下运行，从 .env 读取连接信息，依次执行结构与数据脚本，不输出凭据。
public class UpgradeDatabase {
    public static void main(String[] args) throws Exception {
        Properties settings = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(".env"), StandardCharsets.UTF_8)) {
            settings.load(reader);
        }
        String database = setting(settings, "DB_NAME", "mall_platform");
        String url = "jdbc:mysql://" + setting(settings, "DB_HOST", "localhost") + ":"
            + setting(settings, "DB_PORT", "3306") + "/"
            + "?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true";
        try (var connection = DriverManager.getConnection(url,
            setting(settings, "DB_USERNAME", "root"), setting(settings, "DB_PASSWORD", ""))) {
            for (String name : new String[] { "schema.sql", "data.sql" }) {
                String sql = Files.readString(Path.of("src/main/resources/db", name), StandardCharsets.UTF_8);
                String quotedDatabase = "`" + database.replace("`", "``") + "`";
                // 文件的默认库名用于手工执行，命令行工具沿用 .env 中的实际业务库。
                sql = sql.replace("CREATE DATABASE IF NOT EXISTS `mall_platform`;",
                        "CREATE DATABASE IF NOT EXISTS " + quotedDatabase + ";")
                    .replaceAll("(?m)^USE `(?:[^`]|``)+`;",
                        java.util.regex.Matcher.quoteReplacement("USE " + quotedDatabase + ";"));
                ScriptUtils.executeSqlScript(connection, new EncodedResource(
                    new ByteArrayResource(sql.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8));
            }
        }
        System.out.println("Unified database upgrade completed.");
    }

    private static String setting(Properties settings, String name, String fallback) {
        String value = System.getenv(name);
        return value == null ? settings.getProperty(name, fallback) : value;
    }
}
