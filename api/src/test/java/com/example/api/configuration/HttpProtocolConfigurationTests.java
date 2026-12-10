package com.example.api.configuration;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(classes = HttpProtocolConfigurationTests.ProbeApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"logging.level.root=WARN", "spring.main.banner-mode=off"})
@ActiveProfiles("https")
@DirtiesContext
class HttpProtocolConfigurationTests {
    private static final String PASSWORD = "http2-test-password";
    private static Path certificateDirectory;
    private static Path keyStorePath;
    private static int internalPort;
    @LocalServerPort int httpsPort;

    @DynamicPropertySource
    static void certificateProperties(DynamicPropertyRegistry registry) throws Exception {
        certificateDirectory = Files.createTempDirectory("mall-http2-test-");
        keyStorePath = certificateDirectory.resolve("localhost.p12");
        String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        Process process = new ProcessBuilder(keytool, "-genkeypair", "-alias", "mall-local",
            "-keyalg", "RSA", "-keysize", "2048", "-validity", "1", "-dname", "CN=localhost",
            "-ext", "SAN=dns:localhost,ip:127.0.0.1", "-ext", "EKU=serverAuth",
            "-storetype", "PKCS12", "-keystore", keyStorePath.toString(), "-storepass", PASSWORD, "-noprompt")
            .redirectErrorStream(true).start();
        assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Test certificate generation timed out");
        assertEquals(0, process.exitValue(), () -> "Test certificate generation failed");
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            internalPort = socket.getLocalPort();
        }
        registry.add("server.ssl.key-store", () -> keyStorePath.toUri().toString());
        registry.add("server.ssl.key-store-password", () -> PASSWORD);
        registry.add("app.http.internal-port", () -> internalPort);
    }

    @AfterAll
    static void removeTestCertificate() throws Exception {
        if (keyStorePath != null) Files.deleteIfExists(keyStorePath);
        if (certificateDirectory != null) Files.deleteIfExists(certificateDirectory);
    }

    private HttpClient httpsClient(HttpClient.Version version) throws Exception {
        KeyStore trustStore = KeyStore.getInstance("PKCS12");
        try (InputStream input = Files.newInputStream(keyStorePath)) {
            trustStore.load(input, PASSWORD.toCharArray());
        }
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(trustStore);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, trust.getTrustManagers(), null);
        return HttpClient.newBuilder().sslContext(context).version(version)
            .connectTimeout(Duration.ofSeconds(5)).build();
    }

    @Test
    void httpsNegotiatesHttp2AndStillAcceptsHttp11Clients() throws Exception {
        for (HttpClient.Version version : HttpClient.Version.values()) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("https://localhost:" + httpsPort + "/protocol-probe"))
                .timeout(Duration.ofSeconds(5)).GET().build();
            HttpResponse<String> response = httpsClient(version).send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode());
            assertEquals(version, response.version());
            assertEquals("protocol-ok", response.body());
        }
    }

    @Test
    void pythonCanContinueUsingTheLoopbackHttp11Connector() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + internalPort + "/protocol-probe"))
            .timeout(Duration.ofSeconds(5)).GET().build();
        HttpResponse<String> response = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
            .send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        assertEquals(HttpClient.Version.HTTP_1_1, response.version());
        assertEquals("protocol-ok", response.body());
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class, SslAutoConfiguration.class,
        PropertyPlaceholderAutoConfiguration.class})
    @Import(HttpProtocolConfiguration.class)
    static class ProbeApplication {
        @Bean
        ServletContextInitializer probeServlet() {
            return context -> context.addServlet("protocol-probe", new HttpServlet() {
                @Override
                protected void doGet(HttpServletRequest request, HttpServletResponse response) throws java.io.IOException {
                    response.setContentType("text/plain");
                    response.getWriter().write("protocol-ok");
                }
            }).addMapping("/protocol-probe");
        }
    }
}
