package com.example.api.configuration;

import org.apache.catalina.connector.Connector;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Keep a loopback HTTP/1.1 connector for Python when the main connector uses HTTPS/HTTP/2. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "server.ssl.enabled", havingValue = "true")
public class HttpProtocolConfiguration {
    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> internalHttpConnector(
        @Value("${app.http.internal-port:0}") int port,
        @Value("${server.port:8080}") int httpsPort
    ) {
        if (port < 0 || port > 65535 || port != 0 && port == httpsPort) {
            throw new IllegalArgumentException("Internal HTTP port must be 0 or a valid port different from the HTTPS port");
        }
        return factory -> {
            if (port == 0) return;
            Connector connector = new Connector("org.apache.coyote.http11.Http11NioProtocol");
            connector.setPort(port);
            connector.setProperty("address", "127.0.0.1");
            connector.setScheme("http");
            connector.setSecure(false);
            factory.addAdditionalConnectors(connector);
        };
    }
}
