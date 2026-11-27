package com.quasys.redis.config;

import io.netty.handler.ssl.util.InsecureTrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import java.io.InputStream;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

import static com.quasys.redis.config.TlsLoopback.handshake;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * AC5-AC7: TLS verification defaults, the PEM CA bundle, chain-only mode and disabled verification.
 * Handshakes run against a loopback server with test-only certificates; no Redis is contacted.
 */
@ExtendWith(OutputCaptureExtension.class)
class RedisTlsConfigurationTest {

    private static final String TEST_CA = "spring.ssl.bundle.pem.redis.truststore.certificate=classpath:tls/test-ca.crt";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ConfigurationPropertiesAutoConfiguration.class,
                    SslAutoConfiguration.class,
                    DataRedisAutoConfiguration.class))
            .withUserConfiguration(RedisConfigurationProperties.class, RedisConfiguration.class)
            .withPropertyValues(
                    "spring.data.redis.host=redis.test.example",
                    "spring.data.redis.ssl.enabled=true",
                    "spring.data.redis.ssl.bundle=redis",
                    "spring.ssl.bundle.pem.redis.truststore.certificate=");

    @Test
    void defaultsVerifyPeerAndHostname(CapturedOutput output) {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(verifyPeer(context)).isTrue();
            RedisTlsSettings settings = context.getBean(RedisTlsSettings.class);
            assertThat(settings.mode()).isEqualTo(RedisTlsMode.FULL);
            assertThat(settings.trustManagerFactory())
                    .isNotNull()
                    .isNotInstanceOf(ChainOnlyTrustManagerFactory.class)
                    .isNotSameAs(InsecureTrustManagerFactory.INSTANCE);
            assertThat(output).contains("Redis TLS verification mode: FULL").contains("JVM default trust store");
        });
    }

    @Test
    void pemCaFileTrustsOnlyThatCa(CapturedOutput output) {
        runner.withPropertyValues(TEST_CA).run(context -> {
            assertThat(context).hasNotFailed();
            TrustManagerFactory factory = context.getBean(RedisTlsSettings.class).trustManagerFactory();

            assertThatCode(() -> handshake(factory, "redis.test.example")).doesNotThrowAnyException();

            X509TrustManager trustManager = firstX509(factory);
            X509Certificate testCa = loadCertificate("tls/test-ca.crt");
            assertThat(trustManager.getAcceptedIssuers()).hasSize(1);
            assertThat(trustManager.getAcceptedIssuers()[0].getSubjectX500Principal())
                    .isEqualTo(testCa.getSubjectX500Principal());
            X509Certificate otherCa = loadCertificate("tls/other-ca.crt");
            assertThatThrownBy(() -> trustManager.checkServerTrusted(new X509Certificate[] { otherCa }, "RSA"))
                    .isInstanceOf(CertificateException.class);
            assertThat(output).contains("PEM CA from SSL bundle 'redis'");
        });
    }

    @Test
    void fullModeRejectsWrongHostname() {
        runner.withPropertyValues(TEST_CA).run(context -> {
            TrustManagerFactory factory = context.getBean(RedisTlsSettings.class).trustManagerFactory();
            assertThatThrownBy(() -> handshake(factory, "wrong.test.example"))
                    .isInstanceOf(SSLHandshakeException.class);
        });
    }

    @Test
    void chainOnlySkipsHostnameAndLogsMode(CapturedOutput output) {
        runner.withPropertyValues(TEST_CA, "spring.data.redis.ssl.verify-hostname=false").run(context -> {
            assertThat(context).hasNotFailed();
            RedisTlsSettings settings = context.getBean(RedisTlsSettings.class);
            assertThat(settings.mode()).isEqualTo(RedisTlsMode.CHAIN_ONLY);
            assertThat(verifyPeer(context)).isTrue();
            assertThatCode(() -> handshake(settings.trustManagerFactory(), "wrong.test.example"))
                    .doesNotThrowAnyException();
            assertThat(output).contains("Redis TLS verification mode: CHAIN_ONLY");
        });
    }

    @Test
    void disabledVerificationLogsWarn(CapturedOutput output) {
        runner.withPropertyValues("spring.data.redis.ssl.disable-peer-verification=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(verifyPeer(context)).isFalse();
            RedisTlsSettings settings = context.getBean(RedisTlsSettings.class);
            assertThat(settings.mode()).isEqualTo(RedisTlsMode.NONE);
            assertThat(settings.trustManagerFactory()).isNull();
            assertThat(output).contains("Redis TLS peer verification is DISABLED: the connection is unverified.");
        });
    }

    @Test
    void noTrustAllManagerWhileVerificationOn() {
        for (String verifyHostname : new String[] { "true", "false" }) {
            runner.withPropertyValues("spring.data.redis.ssl.verify-hostname=" + verifyHostname).run(context -> {
                assertThat(context).hasNotFailed();
                TrustManagerFactory factory = context.getBean(RedisTlsSettings.class).trustManagerFactory();
                assertThat(factory).isNotNull().isNotSameAs(InsecureTrustManagerFactory.INSTANCE);
                X509Certificate otherCa = loadCertificate("tls/other-ca.crt");
                assertThatThrownBy(() -> firstX509(factory).checkServerTrusted(new X509Certificate[] { otherCa }, "RSA"))
                        .isInstanceOf(CertificateException.class);
            });
        }
    }

    private static boolean verifyPeer(AssertableApplicationContext context) {
        return context.getBean(LettuceConnectionFactory.class).getClientConfiguration().getVerifyMode() != io.lettuce.core.SslVerifyMode.NONE;
    }

    private static X509TrustManager firstX509(TrustManagerFactory factory) {
        for (TrustManager trustManager : factory.getTrustManagers()) {
            if (trustManager instanceof X509TrustManager x509TrustManager) {
                return x509TrustManager;
            }
        }
        throw new AssertionError("No X509TrustManager in " + factory);
    }

    private static X509Certificate loadCertificate(String classpathLocation) throws Exception {
        try (InputStream in = new ClassPathResource(classpathLocation).getInputStream()) {
            return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
        }
    }
}
