import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.DriverManager;
import java.util.Properties;

public class UpgradeMemory {
    public static void main(String[] args) throws Exception {
        var settings=new Properties();
        try (var reader=Files.newBufferedReader(Path.of(".env"),StandardCharsets.UTF_8)) { settings.load(reader); }
        String url="jdbc:mysql://"+value(settings,"DB_HOST","localhost")+":"+value(settings,"DB_PORT","3306")
            +"/"+value(settings,"DB_NAME","mall_platform")+"?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true";
        String sql=Files.readString(Path.of("src/main/resources/db/upgrade-ai-memory.sql"),StandardCharsets.UTF_8);
        try (var connection=DriverManager.getConnection(url,value(settings,"DB_USERNAME","root"),value(settings,"DB_PASSWORD",""))) {
            for (String command:sql.split(";")) if (!command.isBlank()) try (var statement=connection.createStatement()) { statement.execute(command); }
        }
        System.out.println("Conversation schema is ready.");
    }
    private static String value(Properties settings,String name,String fallback) {
        String value=System.getenv(name); return value==null?settings.getProperty(name,fallback):value;
    }
}
