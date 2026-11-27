package com.quasys.redis;

import com.quasys.redis.config.RedisConfiguration;
import com.quasys.redis.config.RedisConfigurationProperties;
import io.lettuce.core.protocol.ProtocolVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.autoconfigure.ssl.SslAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Checks the files this repo ships for people to copy: the OpenShift manifests and the README.
 * Paths are relative to the project root, which is Surefire's working directory.
 */
@ExtendWith(OutputCaptureExtension.class)
class ShippedConfigTest {

    @Test
    void configMapStartsInProxyModeWithResp3(CapturedOutput output) throws IOException {
        Map<String, Object> data = section(loadSingle("ocp/02-configmap.yaml"), "data");
        assertThat(data.get("REDIS_CLUSTER_NODES")).isEqualTo("");
        assertThat(data.get("REDIS_PROTOCOL")).isEqualTo("RESP3");

        String[] systemProperties = data.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .toArray(String[]::new);

        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(
                        ConfigurationPropertiesAutoConfiguration.class,
                        SslAutoConfiguration.class,
                        RedisAutoConfiguration.class))
                .withUserConfiguration(RedisConfigurationProperties.class, RedisConfiguration.class)
                .withSystemProperties(systemProperties)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    LettuceConnectionFactory factory = context.getBean(LettuceConnectionFactory.class);
                    assertThat(factory.isClusterAware()).isFalse();
                    assertThat(factory.getClientConfiguration().getClientOptions().orElseThrow()
                            .getConfiguredProtocolVersion()).isEqualTo(ProtocolVersion.RESP3);
                    assertThat(output).contains("Single endpoint / Standalone proxy mode is configured.");
                });
    }

    @Test
    void configMapDisablesPoolingByDefault() throws IOException {
        Map<String, Object> data = section(loadSingle("ocp/02-configmap.yaml"), "data");
        assertThat(data.get("REDIS_POOL_ENABLED")).isEqualTo("false");
    }

    @Test
    void secretsHoldPlaceholdersOnly() throws IOException {
        List<Map<String, Object>> secrets = loadAll("ocp/01-secret.yaml");

        Map<String, Object> credentials = findByName(secrets, "redis-demo-secret");
        assertThat(section(credentials, "stringData").get("REDIS_PASSWORD")).isEqualTo("CHANGE_ME");

        Map<String, Object> ca = findByName(secrets, "redis-demo-ca");
        assertThat(String.valueOf(section(ca, "stringData").get("ca.crt")))
                .contains("REPLACE_WITH_YOUR_REDIS_CA_CERTIFICATE");
    }

    @Test
    @SuppressWarnings("unchecked")
    void deploymentMountsOptionalCaSecret() throws IOException {
        Map<String, Object> podSpec = section(section(section(loadSingle("ocp/03-deployment.yaml"), "spec"),
                "template"), "spec");

        Map<String, Object> volume = ((List<Map<String, Object>>) podSpec.get("volumes")).stream()
                .filter(v -> "redis-ca".equals(v.get("name")))
                .findFirst().orElseThrow(() -> new AssertionError("No volume redis-ca"));
        Map<String, Object> secret = section(volume, "secret");
        assertThat(secret.get("secretName")).isEqualTo("redis-demo-ca");
        assertThat(secret.get("optional")).isEqualTo(true);

        Map<String, Object> container = ((List<Map<String, Object>>) podSpec.get("containers")).get(0);
        Map<String, Object> mount = ((List<Map<String, Object>>) container.get("volumeMounts")).stream()
                .filter(m -> "redis-ca".equals(m.get("name")))
                .findFirst().orElseThrow(() -> new AssertionError("No volumeMount redis-ca"));
        assertThat(mount.get("mountPath")).isEqualTo("/etc/redis-tls");
        assertThat(mount.get("readOnly")).isEqualTo(true);
    }

    @Test
    void readmeNamesBuildJavaVersion() throws IOException {
        Matcher matcher = Pattern.compile("<java\\.version>\\s*([^<\\s]+)\\s*</java\\.version>")
                .matcher(Files.readString(Path.of("pom.xml"), StandardCharsets.UTF_8));
        assertThat(matcher.find()).as("<java.version> in pom.xml").isTrue();

        String readme = readme();
        assertThat(readme).contains("Java " + matcher.group(1)).doesNotContain("Java 21");
    }

    @Test
    void readmeHasNoLocalFileLinks() throws IOException {
        assertThat(readme()).doesNotContain("file://");
    }

    @Test
    void readmeDocumentsResp3Default() throws IOException {
        String readme = readme();
        String protocolRow = readme.lines()
                .filter(line -> line.startsWith("| `REDIS_PROTOCOL`"))
                .findFirst().orElseThrow(() -> new AssertionError("No REDIS_PROTOCOL row in README"));
        assertThat(protocolRow.strip()).endsWith("`RESP3` |");
        assertThat(readme).contains("+hello").contains("+client|setinfo").doesNotContain("RESP2 önerilir");
    }

    @Test
    void readmeUsesPlaceholdersForConnectionValues() throws IOException {
        // Checks the placeholders without naming any real value, so this file stays clean for leak scans.
        String readme = readme();
        assertThat(Pattern.compile("[a-z0-9-]+\\.apps\\.[a-z0-9.-]+").matcher(readme).find())
                .as("README must not name an OpenShift route hostname").isFalse();
        assertThat(readme)
                .contains("\"host\": \"redis.example.com\"")
                .contains("\"username\": \"<redis-username>\"");
        String usernameRow = readme.lines()
                .filter(line -> line.startsWith("| `REDIS_USERNAME`"))
                .findFirst().orElseThrow(() -> new AssertionError("No REDIS_USERNAME row in README"));
        assertThat(usernameRow.strip()).endsWith("| Boş |");
    }

    private static String readme() throws IOException {
        return Files.readString(Path.of("README.md"), StandardCharsets.UTF_8);
    }

    private static Map<String, Object> loadSingle(String path) throws IOException {
        try (Reader reader = Files.newBufferedReader(Path.of(path), StandardCharsets.UTF_8)) {
            return new Yaml().load(reader);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> loadAll(String path) throws IOException {
        List<Map<String, Object>> documents = new ArrayList<>();
        try (Reader reader = Files.newBufferedReader(Path.of(path), StandardCharsets.UTF_8)) {
            for (Object document : new Yaml().loadAll(reader)) {
                if (document != null) {
                    documents.add((Map<String, Object>) document);
                }
            }
        }
        return documents;
    }

    private static Map<String, Object> findByName(List<Map<String, Object>> documents, String name) {
        return documents.stream()
                .filter(document -> name.equals(section(document, "metadata").get("name")))
                .findFirst().orElseThrow(() -> new AssertionError("No document named " + name));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> section(Map<String, Object> parent, String key) {
        Object value = parent.get(key);
        assertThat(value).as("YAML section '%s'", key).isInstanceOf(Map.class);
        return (Map<String, Object>) value;
    }
}
