import java.lang.reflect.Proxy;
import java.util.concurrent.CompletableFuture;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.redisson.api.RedissonClient;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.*;
import org.springframework.cache.CacheManager;
import org.springframework.cache.support.NoOpCacheManager;
import com.example.api.ApiApplication;
import com.example.api.configuration.RocketMQConfiguration;
import com.example.api.configuration.RedissonConfiguration;
import com.example.api.configuration.CacheConfiguration;

/** Temporary local integration server: real controllers/JWT/MySQL, no scheduled work, MQ or cache. */
public class EvaluationServer {
    @SpringBootConfiguration @EnableAutoConfiguration @MapperScan("com.example.api.mapper")
    @ComponentScan(basePackages="com.example.api",excludeFilters=@ComponentScan.Filter(type=FilterType.ASSIGNABLE_TYPE,
        classes={ApiApplication.class,RocketMQConfiguration.class,RedissonConfiguration.class,CacheConfiguration.class}))
    static class Configuration {
        @Bean Producer evaluationProducer() {
            return (Producer)Proxy.newProxyInstance(Producer.class.getClassLoader(),new Class<?>[]{Producer.class},
                (proxy,method,args)->switch(method.getName()) {
                    case "sendAsync" -> CompletableFuture.completedFuture(null);
                    case "close" -> null;
                    case "toString" -> "EvaluationProducer";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy==args[0];
                    default -> throw new UnsupportedOperationException("No MQ in evaluation server");
                });
        }
        @Bean RedissonClient evaluationRedisson() {
            return (RedissonClient)Proxy.newProxyInstance(RedissonClient.class.getClassLoader(),new Class<?>[]{RedissonClient.class},
                (proxy,method,args)->switch(method.getName()) {
                    case "shutdown" -> null;
                    case "toString" -> "EvaluationRedisson";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy==args[0];
                    default -> throw new UnsupportedOperationException("Only chat/read APIs are supported");
                });
        }
        @Bean CacheManager evaluationCacheManager() { return new NoOpCacheManager(); }
    }
    public static void main(String[] args) {
        System.setProperty("spring.devtools.restart.enabled", "false");
        var application=new SpringApplication(Configuration.class);
        application.setDefaultProperties(java.util.Map.of("server.port","18080","debug","false","logging.level.root","WARN",
            "product-notification.delivery-enabled","false","seckill.expiry-enabled","false","seckill.executor.enabled","false",
            "alipay.enabled","false","payment.mock-enabled","true"));
        var context=application.run(args);
        System.out.println("EVALUATION_READY: pid="+ProcessHandle.current().pid()+" port="+context.getEnvironment().getProperty("local.server.port"));
    }
}
