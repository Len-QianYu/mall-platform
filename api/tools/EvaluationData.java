import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.math.BigDecimal;
import java.security.MessageDigest;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import tools.jackson.databind.json.JsonMapper;

/** Owned evaluation fixtures only; credentials stay in ignored target files. No payment or MQ calls. */
@SuppressWarnings("unchecked")
public class EvaluationData {
    static final Path RECORD=Path.of("target/evaluation-fixtures.json");
    static final JsonMapper JSON=JsonMapper.builder().build();

    public static void main(String[] args) throws Exception {
        if (args.length!=1 || !Set.of("seed","publish","reset","cleanup").contains(args[0])) throw new IllegalArgumentException("seed|publish|reset|cleanup");
        var settings=new Properties();
        try(var reader=Files.newBufferedReader(Path.of(".env"),StandardCharsets.UTF_8)) { settings.load(reader); }
        String url="jdbc:mysql://"+value(settings,"DB_HOST","localhost")+":"+value(settings,"DB_PORT","3306")+"/"+value(settings,"DB_NAME","mall_platform")
            +"?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true";
        try(var connection=DriverManager.getConnection(url,value(settings,"DB_USERNAME","root"),value(settings,"DB_PASSWORD",""))) {
            connection.setAutoCommit(false);
            if(args[0].equals("seed")) {
                if(Files.exists(RECORD)) throw new IllegalStateException("Existing fixture record; cleanup first");
                var data=(Map<String,Object>)JSON.readValue(Files.readString(Path.of("../ai-project/eval/datasets/fixtures.v1.json")),Map.class);
                String run=UUID.randomUUID().toString().replace("-","");
                data.put("fixture_run_id",run); data.put("marker","EVAL-"+run.substring(0,12)+"-");
                String marker=(String)data.get("marker");
                var actors=new LinkedHashMap<String,Object>();
                for(String alias:List.of("owner","other")) {
                    String name="evt"+run.substring(0,10)+(alias.equals("owner")?"o":"t"), password=UUID.randomUUID().toString().replace("-","");
                    long id=insert(connection,"INSERT INTO user(username,password,role,status,registered_at,email_verified,auth_version) VALUES(?,?,'user',1,NOW(),0,0)",
                        name,new BCryptPasswordEncoder().encode(password));
                    actors.put(alias,Map.of("id",id,"username",name,"password",password));
                }
                data.put("actors",actors);
                long owner=((Number)((Map<?,?>)actors.get("owner")).get("id")).longValue();
                var products=(Map<String,Map<String,Object>>)data.get("products");
                for(var product:products.values()) {
                    product.put("name",marker+product.get("name"));
                    long id=insert(connection,"INSERT INTO product(name,category,price,stock,sales,description,status) VALUES(?,?,?,?,?,?,?)",
                        product.get("name"),product.get("category"),new BigDecimal(product.get("price").toString()),product.get("stock"),product.get("sales"),product.get("description"),product.get("status"));
                    product.put("id",id);
                }
                var orders=(Map<String,Map<String,Object>>)data.get("orders");
                var item=products.get("gpt_hug");
                for(var entry:orders.entrySet()) {
                    var order=entry.getValue(); String number="EV"+run.substring(0,8)+entry.getKey().toUpperCase(Locale.ROOT);
                    long id=insert(connection,"INSERT INTO orders(user_id,order_no,total_amount,status,receiver_name,receiver_phone,receiver_address,paid_at,refund_reason,refund_requested_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
                        owner,number,order.get("totalAmount"),order.get("status"),"测试账户","13900000000","评测专用地址",
                        order.get("status").equals("PENDING_PAYMENT")?null:Timestamp.from(java.time.Instant.now()),order.get("refundReason"),order.get("refundRequestedAt"));
                    insert(connection,"INSERT INTO order_item(order_id,product_id,product_name,unit_price,quantity) VALUES(?,?,?,?,1)",id,item.get("id"),item.get("name"),item.get("price"));
                    order.put("id",id); order.put("userId",owner); order.put("orderNo",number);
                }
                var knowledge=(Map<String,Map<String,Object>>)data.get("knowledge");
                for(var entry:knowledge.entrySet()) {
                    String text=(String)entry.getValue().get("text"), title=marker+entry.getKey();
                    long document=insert(connection,"INSERT INTO mall_ai.knowledge_document(created_by) VALUES(?)",owner);
                    insert(connection,"INSERT INTO mall_ai.knowledge_version(document_id,version,title,source,file_name,file_type,file_size,content_hash,original_text,chunk_count,parse_status,index_status,status,created_by) VALUES(?,1,?,?,?,?,?,?,?,1,'READY','NOT_INDEXED','DRAFT',?)",
                        document,title,"评测固定业务规则",entry.getKey()+".txt","TEXT",text.getBytes(StandardCharsets.UTF_8).length,
                        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8))),text,owner);
                    insert(connection,"INSERT INTO mall_ai.knowledge_chunk(id,document_id,version,chunk_index,text,char_start,char_end) VALUES(?,?,1,1,?,0,?)",
                        "doc-"+document+"-v1-c1",document,text,text.length());
                    entry.getValue().put("documentId",document); entry.getValue().put("title",title);
                }
                data.put("corpus_dir",Path.of("../ai-project/eval/results/corpus-"+run).toAbsolutePath().normalize().toString());
                data.put("collection_name","eval_"+run);
                Files.createDirectories(RECORD.getParent()); Files.writeString(RECORD,JSON.writeValueAsString(data),StandardCharsets.UTF_8);
                connection.commit(); System.out.println("Owned evaluation fixtures prepared; credentials stored in target only.");
            } else {
                var data=(Map<String,Object>)JSON.readValue(Files.readString(RECORD),Map.class);
                var actors=(Map<String,Map<String,Object>>)data.get("actors");
                for(var actor:actors.values()) {
                    try(var statement=connection.prepareStatement("SELECT password FROM user WHERE id=? AND username=?")) {
                        statement.setObject(1,actor.get("id")); statement.setObject(2,actor.get("username"));
                        try(var rows=statement.executeQuery()) {
                            if(!rows.next() || !actor.get("username").toString().matches("evt[a-f0-9]{10}[ot]")
                                || !new BCryptPasswordEncoder().matches(actor.get("password").toString(),rows.getString(1)))
                                throw new IllegalStateException("Fixture ownership check failed");
                        }
                    }
                }
                long owner=((Number)actors.get("owner").get("id")).longValue();
                var orders=(Map<String,Map<String,Object>>)data.get("orders");
                for(var order:orders.values()) {
                    try(var statement=connection.prepareStatement("SELECT user_id,order_no FROM orders WHERE id=? FOR UPDATE")) {
                        statement.setObject(1,order.get("id"));
                        try(var rows=statement.executeQuery()) {
                            if(!rows.next() || rows.getLong(1)!=owner || !rows.getString(2).equals(order.get("orderNo")))
                                throw new IllegalStateException("Order fixture ownership check failed");
                        }
                    }
                }
                var knowledge=(Map<String,Map<String,Object>>)data.get("knowledge");
                for(var document:knowledge.values()) {
                    try(var statement=connection.prepareStatement("SELECT title,created_by FROM mall_ai.knowledge_version WHERE document_id=? AND version=1")) {
                        statement.setObject(1,document.get("documentId"));
                        try(var rows=statement.executeQuery()) {
                            if(!rows.next() || rows.getLong(2)!=owner || !rows.getString(1).startsWith(data.get("marker").toString()))
                                throw new IllegalStateException("Knowledge fixture ownership check failed");
                        }
                    }
                }
                if(args[0].equals("reset")) {
                    // A case begins from its frozen snapshot. Reset happens outside measured requests.
                    for(var order:orders.values()) execute(connection,
                        "UPDATE orders SET status=?,refund_reason=?,refund_requested_at=? WHERE id=? AND user_id=? AND order_no=?",
                        order.get("status"),order.get("refundReason"),order.get("refundRequestedAt"),order.get("id"),owner,order.get("orderNo"));
                    connection.commit(); System.out.println("Owned evaluation order state reset.");
                } else if(args[0].equals("publish")) {
                    if(!Boolean.TRUE.equals(data.get("knowledge_indexed"))) throw new IllegalStateException("Index owned corpus before publication");
                    for(var document:knowledge.values()) {
                        execute(connection,"UPDATE mall_ai.knowledge_version SET index_status='READY',status='PUBLISHED',effective_at=NOW(),published_at=NOW() WHERE document_id=? AND version=1 AND created_by=?",document.get("documentId"),owner);
                        execute(connection,"UPDATE mall_ai.knowledge_document SET published_version=1 WHERE id=? AND created_by=?",document.get("documentId"),owner);
                    }
                    connection.commit(); System.out.println("Owned indexed knowledge fixtures published for the test run.");
                } else {
                    var products=(Map<String,Map<String,Object>>)data.get("products");
                    for(var product:products.values()) {
                        try(var statement=connection.prepareStatement("SELECT name FROM product WHERE id=?")) {
                            statement.setObject(1,product.get("id"));
                            try(var rows=statement.executeQuery()) { if(!rows.next() || !rows.getString(1).startsWith(data.get("marker").toString())) throw new IllegalStateException("Product ownership check failed"); }
                        }
                        try(var statement=connection.prepareStatement("SELECT COUNT(*) FROM order_item i JOIN orders o ON o.id=i.order_id WHERE i.product_id=? AND o.user_id<>?")) {
                            statement.setObject(1,product.get("id")); statement.setObject(2,owner);
                            try(var rows=statement.executeQuery()) { rows.next(); if(rows.getLong(1)!=0) throw new IllegalStateException("Foreign order references evaluation product; cleanup refused"); }
                        }
                        try(var statement=connection.prepareStatement("SELECT COUNT(*) FROM product_favorite WHERE product_id=? AND user_id NOT IN (?,?)")) {
                            statement.setObject(1,product.get("id")); statement.setObject(2,owner); statement.setObject(3,actors.get("other").get("id"));
                            try(var rows=statement.executeQuery()) { rows.next(); if(rows.getLong(1)!=0) throw new IllegalStateException("Foreign favorite references evaluation product; cleanup refused"); }
                        }
                    }
                    for(var actor:actors.values()) {
                        Object id=actor.get("id");
                        execute(connection,"DELETE FROM mall_ai.conversation_refund WHERE user_id=?",id);
                        execute(connection,"DELETE FROM mall_ai.conversation_turn WHERE conversation_id IN (SELECT id FROM mall_ai.conversation WHERE user_id=?)",id);
                        execute(connection,"DELETE FROM mall_ai.conversation WHERE user_id=?",id);
                    }
                    for(var order:orders.values()) {
                        execute(connection,"DELETE FROM order_item WHERE order_id=?",order.get("id"));
                        execute(connection,"DELETE FROM orders WHERE id=? AND user_id=? AND order_no=?",order.get("id"),owner,order.get("orderNo"));
                    }
                    for(var document:knowledge.values()) {
                        execute(connection,"DELETE FROM mall_ai.knowledge_chunk WHERE document_id=?",document.get("documentId"));
                        execute(connection,"DELETE FROM mall_ai.knowledge_version WHERE document_id=? AND created_by=?",document.get("documentId"),owner);
                        execute(connection,"DELETE FROM mall_ai.knowledge_document WHERE id=? AND created_by=?",document.get("documentId"),owner);
                    }
                    for(var product:products.values()) execute(connection,"DELETE FROM product WHERE id=? AND name=?",product.get("id"),product.get("name"));
                    for(var actor:actors.values()) execute(connection,"DELETE FROM user WHERE id=? AND username=?",actor.get("id"),actor.get("username"));
                    connection.commit(); Files.delete(RECORD); System.out.println("Owned evaluation fixtures removed.");
                }
            }
        }
    }
    static long insert(Connection connection,String sql,Object... args) throws SQLException {
        try(var statement=connection.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS)) {
            for(int i=0;i<args.length;i++) statement.setObject(i+1,args[i]); statement.executeUpdate();
            try(var keys=statement.getGeneratedKeys()) { return keys.next()?keys.getLong(1):0; }
        }
    }
    static void execute(Connection connection,String sql,Object... args) throws SQLException {
        try(var statement=connection.prepareStatement(sql)) { for(int i=0;i<args.length;i++) statement.setObject(i+1,args[i]); statement.executeUpdate(); }
    }
    static String value(Properties settings,String name,String fallback) { return System.getenv(name)==null?settings.getProperty(name,fallback):System.getenv(name); }
}
