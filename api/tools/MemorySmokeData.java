import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import tools.jackson.databind.json.JsonMapper;

// 仅准备/清理本工具创建的临时账号；凭据保存在被忽略的 target 目录，不输出到日志。
public class MemorySmokeData {
    private static final Path RECORD=Path.of("target/memory-smoke.json");
    public static void main(String[] args) throws Exception {
        var settings=new Properties(); var json=JsonMapper.builder().build();
        try (var reader=Files.newBufferedReader(Path.of(".env"),StandardCharsets.UTF_8)) { settings.load(reader); }
        String url="jdbc:mysql://"+value(settings,"DB_HOST","localhost")+":"+value(settings,"DB_PORT","3306")
            +"/"+value(settings,"DB_NAME","mall_platform")+"?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true";
        try (var c=DriverManager.getConnection(url,value(settings,"DB_USERNAME","root"),value(settings,"DB_PASSWORD",""))) {
            c.setAutoCommit(false);
            if (Files.exists(RECORD)) {
                var old=json.readTree(Files.readString(RECORD)); int id=old.path("id").asInt(); String name=old.path("username").asText();
                boolean owned=false;
                try (var s=c.prepareStatement("SELECT password FROM user WHERE id=? AND username=?")) {
                    s.setInt(1,id); s.setString(2,name);
                    try (var r=s.executeQuery()) { owned=r.next() && name.matches("memtest[a-f0-9]{9}") && new BCryptPasswordEncoder().matches(old.path("password").asText(),r.getString(1)); }
                }
                if (owned) {
                    for (String sql:List.of("DELETE FROM mall_ai.conversation_turn WHERE conversation_id IN (SELECT id FROM mall_ai.conversation WHERE user_id=?)",
                        "DELETE FROM mall_ai.conversation WHERE user_id=?", "DELETE FROM user WHERE id=?"))
                        try (var s=c.prepareStatement(sql)) { s.setInt(1,id); s.executeUpdate(); }
                }
                c.commit(); Files.deleteIfExists(RECORD);
            }
            if (args.length>0 && args[0].equals("seed")) {
                String name="memtest"+UUID.randomUUID().toString().replace("-","").substring(0,9);
                String password=UUID.randomUUID().toString().replace("-",""); int id;
                try (var s=c.prepareStatement("INSERT INTO user(username,password,role,status,registered_at,email_verified,auth_version) VALUES(?,?,'user',1,NOW(),0,0)",Statement.RETURN_GENERATED_KEYS)) {
                    s.setString(1,name); s.setString(2,new BCryptPasswordEncoder().encode(password)); s.executeUpdate();
                    try (var keys=s.getGeneratedKeys()) { keys.next(); id=keys.getInt(1); }
                }
                Files.writeString(RECORD,json.writeValueAsString(Map.of("id",id,"username",name,"password",password)),StandardCharsets.UTF_8);
                c.commit(); System.out.println("Temporary memory test account prepared.");
            } else System.out.println("Temporary memory test data removed.");
        }
    }
    private static String value(Properties p,String name,String fallback) { String v=System.getenv(name); return v==null?p.getProperty(name,fallback):v; }
}
