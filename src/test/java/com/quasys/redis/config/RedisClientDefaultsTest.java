package com.quasys.redis.config;

import io.lettuce.core.protocol.ProtocolVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.data.redis.autoconfigure.DataRedisConnectionDetails;
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AC8, AC9: RESP3 by default, and single-endpoint (proxy) mode when no cluster nodes are set.
 */
@ExtendWith(OutputCaptureExtension.class)
class RedisClientDefaultsTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ConfigurationPropertiesAutoConfiguration.class,
                    SslAutoConfiguration.class,
                    DataRedisAutoConfiguration.class))
            .withUserConfiguration(RedisConfigurationProperties.class, RedisConfiguration.class)
            .withPropertyValues(
                    "spring.data.redis.host=redis.test.example",
                    "spring.data.redis.ssl.enabled=false",
                    "spring.data.redis.ssl.bundle=redis",
                    "spring.ssl.bundle.pem.redis.truststore.certificate=");

    @Test
    void protocolPropertyDefaultsToResp3() {
        assertThat(new RedisConfigurationProperties().getProtocol()).isEqualTo("RESP3");
    }

    @Test
    void clientUsesResp3ByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(LettuceConnectionFactory.class).getClientConfiguration()
                    .getClientOptions().orElseThrow().getConfiguredProtocolVersion())
                    .isEqualTo(ProtocolVersion.RESP3);
        });
    }

    @Test
    void noClusterNodesMeansSingleEndpointMode(CapturedOutput output) {
        runner.withPropertyValues("spring.data.redis.cluster.nodes=").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(DataRedisConnectionDetails.class).getCluster()).isNull();
            assertThat(context.getBean(LettuceConnectionFactory.class).isClusterAware()).isFalse();
            assertThat(output).contains("Single endpoint / Standalone proxy mode is configured.");
        });
    }
}
