package com.shiprule;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies real production JWT signature, issuer, audience, expiration, and scope enforcement
 * across both REST (/api/**) and real HTTP SOAP (/ws) endpoints.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "shiprule.outbox.enabled=false",
                "shiprule.admin.username=prod-admin",
                "shiprule.admin.password=ProdTestSecret!2026",
                "shiprule.clerk.username=prod-clerk",
                "shiprule.clerk.password=ClerkTestSecret!2026"
        }
)
@ActiveProfiles("prod")
@Testcontainers
class ProductionSecurityIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("apache/kafka-native:3.8.0"));

    private static RSAKey rsaKey;
    private static HttpServer oidcServer;
    private static String issuerUri;

    @DynamicPropertySource
    static void registerOidcProperties(DynamicPropertyRegistry registry) throws Exception {
        ensureOidcServerStarted();
        registry.add("OAUTH2_ISSUER_URI", () -> issuerUri);
        registry.add("OAUTH2_AUDIENCE", () -> "shiprule-engine");
    }

    private static synchronized void ensureOidcServerStarted() throws Exception {
        if (oidcServer != null) {
            return;
        }
        rsaKey = new RSAKeyGenerator(2048).keyID("shiprule-test-key").generate();
        oidcServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = oidcServer.getAddress().getPort();
        issuerUri = "http://127.0.0.1:" + port + "/issuer";
        String jwksUri = "http://127.0.0.1:" + port + "/jwks";

        String discoveryJson = """
                {
                  "issuer": "%s",
                  "jwks_uri": "%s"
                }
                """.formatted(issuerUri, jwksUri);
        String jwksJson = new JWKSet(rsaKey.toPublicJWK()).toString();

        oidcServer.createContext("/issuer/.well-known/openid-configuration", exchange -> {
            byte[] body = discoveryJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        oidcServer.createContext("/jwks", exchange -> {
            byte[] body = jwksJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        oidcServer.start();
    }

    @AfterAll
    static void stopOidcServer() throws IOException {
        if (oidcServer != null) {
            oidcServer.stop(0);
            oidcServer = null;
        }
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void enforcesRealJwtValidationAcrossRestAndSoapAndHidesHealthDetails() throws Exception {
        String quoteJson = """
                {
                  "serviceCode": "GROUND_ADVANTAGE",
                  "weightOz": 8,
                  "originZip": "10001",
                  "destinationZip": "90001"
                }
                """;
        String soapEnvelope = """
                <soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/"
                                  xmlns:rates="http://shiprule.com/ws/rates">
                    <soapenv:Header/>
                    <soapenv:Body>
                        <rates:GetRateQuoteRequest>
                            <rates:serviceCode>GROUND_ADVANTAGE</rates:serviceCode>
                            <rates:weightOz>8</rates:weightOz>
                            <rates:originZip>10001</rates:originZip>
                            <rates:destinationZip>90001</rates:destinationZip>
                        </rates:GetRateQuoteRequest>
                    </soapenv:Body>
                </soapenv:Envelope>
                """;

        // 1. Valid signed token with matching issuer, audience, and SCOPE_rates:read succeeds on REST and SOAP
        String validToken = signToken(issuerUri, List.of("shiprule-engine"), "rates:read", Instant.now().plusSeconds(300));
        ResponseEntity<String> restOk = restTemplate.postForEntity(
                "/api/v1/rates/quote", bearerJson(quoteJson, validToken), String.class
        );
        assertThat(restOk.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(restOk.getBody()).contains("\"serviceCode\":\"GROUND_ADVANTAGE\"");

        ResponseEntity<String> soapOk = restTemplate.postForEntity(
                "/ws", bearerXml(soapEnvelope, validToken), String.class
        );
        assertThat(soapOk.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(soapOk.getBody()).contains("GROUND_ADVANTAGE");

        // 2. Wrong issuer -> 401
        String wrongIssuer = signToken("http://evil-issuer.example", List.of("shiprule-engine"), "rates:read", Instant.now().plusSeconds(300));
        assertThat(restTemplate.postForEntity("/api/v1/rates/quote", bearerJson(quoteJson, wrongIssuer), String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        // 3. Wrong audience -> 401
        String wrongAudience = signToken(issuerUri, List.of("other-service"), "rates:read", Instant.now().plusSeconds(300));
        assertThat(restTemplate.postForEntity("/api/v1/rates/quote", bearerJson(quoteJson, wrongAudience), String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        // 4. Expired token -> 401
        String expired = signToken(issuerUri, List.of("shiprule-engine"), "rates:read", Instant.now().minusSeconds(120));
        assertThat(restTemplate.postForEntity("/api/v1/rates/quote", bearerJson(quoteJson, expired), String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        // 5. Valid signature/issuer/audience but wrong scope on SOAP -> 403
        String wrongScope = signToken(issuerUri, List.of("shiprule-engine"), "shipments:write", Instant.now().plusSeconds(300));
        assertThat(restTemplate.postForEntity("/ws", bearerXml(soapEnvelope, wrongScope), String.class).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);

        // 6. Token signed with an untrusted RSA key -> 401
        RSAKey untrustedKey = new RSAKeyGenerator(2048).keyID("untrusted-key").generate();
        String untrustedToken = signTokenWithKey(
                untrustedKey, issuerUri, List.of("shiprule-engine"), "rates:read", Instant.now().plusSeconds(300)
        );
        assertThat(restTemplate.postForEntity("/api/v1/rates/quote", bearerJson(quoteJson, untrustedToken), String.class).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);

        // 7. Actuator health is public with details hidden; unauthenticated metrics redirects to /login
        ResponseEntity<String> health = restTemplate.getForEntity("/actuator/health", String.class);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(health.getBody()).contains("\"status\":\"UP\"").doesNotContain("components");

        HttpClient noRedirectClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        URI metricsUri = URI.create(restTemplate.getRootUri() + "/actuator/metrics");
        HttpResponse<String> metricsResponse = noRedirectClient.send(
                HttpRequest.newBuilder(metricsUri).GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(metricsResponse.statusCode()).isEqualTo(302);
        assertThat(metricsResponse.headers().firstValue("Location")).isPresent()
                .get().asString().endsWith("/login");

        // 8. Anonymous GET /clerk redirects to /login in production; GET /css/shiprule.css is permitted, POST /css is denied
        URI clerkUri = URI.create(restTemplate.getRootUri() + "/clerk");
        HttpResponse<String> anonClerkResponse = noRedirectClient.send(
                HttpRequest.newBuilder(clerkUri).GET().build(),
                HttpResponse.BodyHandlers.ofString()
        );
        assertThat(anonClerkResponse.statusCode()).isEqualTo(302);
        assertThat(anonClerkResponse.headers().firstValue("Location")).isPresent()
                .get().asString().endsWith("/login");

        ResponseEntity<String> cssResponse = restTemplate.getForEntity("/css/shiprule.css", String.class);
        assertThat(cssResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(cssResponse.getBody()).contains("--primary:");

        ResponseEntity<String> cssPostResponse = restTemplate.postForEntity("/css/shiprule.css", "", String.class);
        assertThat(cssPostResponse.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // 9. GET /js/theme.js is permitted with strict headers; POST /js/theme.js is denied; /login enforces strict CSP
        ResponseEntity<String> jsResponse = restTemplate.getForEntity("/js/theme.js", String.class);
        assertThat(jsResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(jsResponse.getBody()).contains("shiprule-theme");

        ResponseEntity<String> jsPostResponse = restTemplate.postForEntity("/js/theme.js", "", String.class);
        assertThat(jsPostResponse.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<String> loginPage = restTemplate.getForEntity("/login", String.class);
        assertThat(loginPage.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(loginPage.getHeaders().getFirst("Content-Security-Policy"))
                .contains("script-src 'self'")
                .contains("style-src-attr 'none'")
                .doesNotContain("unsafe-inline");
        assertThat(loginPage.getHeaders().getFirst("Referrer-Policy")).isEqualTo("no-referrer");

        // 10. New /api/v1/rates/compare enforces SCOPE_rates:read
        String compareJson = "{\"originZip\":\"02108\",\"destinationZip\":\"90001\",\"weightOz\":32}";
        assertThat(restTemplate.postForEntity("/api/v1/rates/compare", bearerJson(compareJson, validToken), String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
        assertThat(restTemplate.postForEntity("/api/v1/rates/compare", bearerJson(compareJson, wrongScope), String.class).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    private HttpEntity<String> bearerJson(String body, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        return new HttpEntity<>(body, headers);
    }

    private HttpEntity<String> bearerXml(String body, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.TEXT_XML);
        headers.setBearerAuth(token);
        return new HttpEntity<>(body, headers);
    }

    private String signToken(String issuer, List<String> audiences, String scope, Instant expiresAt) throws Exception {
        return signTokenWithKey(rsaKey, issuer, audiences, scope, expiresAt);
    }

    private String signTokenWithKey(RSAKey signingKey, String issuer, List<String> audiences, String scope, Instant expiresAt) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject("usps-integration-client")
                .issuer(issuer)
                .audience(audiences)
                .claim("scope", scope)
                .issueTime(Date.from(Instant.now().minusSeconds(30)))
                .expirationTime(Date.from(expiresAt))
                .build();
        JWSHeader header = new JWSHeader.Builder(JWSAlgorithm.RS256)
                .keyID(signingKey.getKeyID())
                .type(JOSEObjectType.JWT)
                .build();
        SignedJWT jwt = new SignedJWT(header, claims);
        jwt.sign(new RSASSASigner(signingKey.toPrivateKey()));
        return jwt.serialize();
    }
}
