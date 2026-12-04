import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Properties;

import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

// 在 api/ 下运行，从 .env 读取连接信息，只执行统一升级文件，不输出凭据。
public class UpgradeDatabase {
    public static void main(String[] args) throws Exception {
        Properties settings = new Properties();
        try (var reader = Files.newBufferedReader(Path.of(".env"), StandardCharsets.UTF_8)) {
            settings.load(reader);
        }
        String url = "jdbc:mysql://" + setting(settings, "DB_HOST", "localhost") + ":"
            + setting(settings, "DB_PORT", "3306") + "/" + setting(settings, "DB_NAME", "mall_platform")
            + "?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true";
        byte[] sql = Files.readAllBytes(Path.of("src/main/resources/db/upgrade-latest.sql"));
        try (var connection = DriverManager.getConnection(url,
            setting(settings, "DB_USERNAME", "root"), setting(settings, "DB_PASSWORD", ""))) {
            // 按 SQL 语法处理字符串与注释中的分号，保留 PREPARE/EXECUTE 的会话状态。
            ScriptUtils.executeSqlScript(connection,
                new EncodedResource(new ByteArrayResource(sql), StandardCharsets.UTF_8));
        }
        System.out.println("Unified database upgrade completed.");
    }

    private static String setting(Properties settings, String name, String fallback) {
        String value = System.getenv(name);
        return value == null ? settings.getProperty(name, fallback) : value;
    }
}
