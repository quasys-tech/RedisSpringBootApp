package com.quasys.redis.config;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.cluster.ClusterClientOptions;
import io.lettuce.core.cluster.ClusterTopologyRefreshOptions;
import io.lettuce.core.SslOptions;
import io.lettuce.core.metrics.MicrometerCommandLatencyRecorder;
import io.lettuce.core.metrics.MicrometerOptions;
import io.lettuce.core.resource.EpollProvider;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientConfigurationBuilderCustomizer;
import org.springframework.boot.data.redis.autoconfigure.DataRedisConnectionDetails;
import org.springframework.boot.data.redis.autoconfigure.DataRedisProperties;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import org.springframework.util.StringUtils;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SNIServerName;
import javax.net.ssl.SSLParameters;
import java.util.Collections;
import java.util.List;

/**
 * Enterprise Redis Configuration using Lettuce Client.
 *
 * Best practices demonstrated:
 * 1. Low-level TCP Socket tuning (TCP Keep-Alive, TCP No-Delay, connect timeout)
 * 2. TLS/SSL & SNI (Server Name Indication) for secure Redis Enterprise / OpenShift routes
 * 3. Adaptive & periodic Cluster Topology Refresh (essential for Redis Enterprise cluster environments)
 * 4. Auto-reconnection & connection validation (ping before activate)
 * 5. Production-grade JSON serialization with Java 8/modern date/time support
 */
import io.lettuce.core.resource.Delay;
import org.springframework.boot.data.redis.autoconfigure.ClientResourcesBuilderCustomizer;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

@Configuration
public class RedisConfiguration {

    private static final Logger log = LoggerFactory.getLogger(RedisConfiguration.class);

    private final RedisConfigurationProperties properties;

    public RedisConfiguration(RedisConfigurationProperties properties) {
        this.properties = properties;
    }

    /**
     * Configures the reconnect delay strategy on Lettuce ClientResources.
     * Uses exponential backoff (starting at 100ms) with a configurable upper ceiling (reconnectDelayMax).
     */
    @Bean
    public ClientResourcesBuilderCustomizer clientResourcesBuilderCustomizer() {
        return clientResourcesBuilder -> {
            Duration maxDelay = properties.getReconnectDelayMax();
            log.info("Configuring Lettuce reconnect delay strategy (exponential backoff up to {})...", maxDelay);
            clientResourcesBuilder.reconnectDelay(
                    Delay.exponential(Duration.ofMillis(100), maxDelay, 2, TimeUnit.MILLISECONDS)
            );
        };
    }

    /**
     * Records Lettuce command latencies in Micrometer.
     * Boot 4 no longer auto-configures Lettuce command latency metrics; it only adds the observation
     * timer {@code lettuce}. This keeps the {@code lettuce.command.completion} and
     * {@code lettuce.command.firstresponse} metrics. Without a {@link MeterRegistry} (plain context
     * tests) it does nothing.
     */
    @Bean
    public ClientResourcesBuilderCustomizer lettuceCommandLatencyRecorderCustomizer(ObjectProvider<MeterRegistry> meterRegistry) {
        return builder -> meterRegistry.ifAvailable(registry ->
                builder.commandLatencyRecorder(new MicrometerCommandLatencyRecorder(registry, MicrometerOptions.create())));
    }

    /**
     * Dynamic Redis Connection Details supporting seamless switching between Cluster and Standalone modes.
     * When cluster nodes are configured (e.g. from Kubernetes/OpenShift ConfigMap via REDIS_CLUSTER_NODES),
     * Cluster connection details are provided.
     * When cluster nodes are not configured or empty (e.g. local environment using DMC proxy),
     * it falls back to Standalone connection details (host and port) gracefully without error.
     */
    @Bean
    public DataRedisConnectionDetails redisConnectionDetails(DataRedisProperties redisProperties) {
        // Fail at startup, not on first use, when no Redis endpoint is configured.
        requireRedisHost(redisProperties.getHost());
        return new DataRedisConnectionDetails() {
            @Override
            public String getUsername() {
                return redisProperties.getUsername();
            }

            @Override
            public String getPassword() {
                return redisProperties.getPassword();
            }

            @Override
            public Standalone getStandalone() {
                return Standalone.of(requireRedisHost(redisProperties.getHost()), redisProperties.getPort(),
                        redisProperties.getDatabase());
            }

            @Override
            public Cluster getCluster() {
                if (redisProperties.getCluster() == null || redisProperties.getCluster().getNodes() == null) {
                    return null;
                }
                List<Node> nodes = redisProperties.getCluster().getNodes().stream()
                        .filter(StringUtils::hasText)
                        .flatMap(entry -> java.util.Arrays.stream(entry.split(",")))
                        .map(String::trim)
                        .filter(StringUtils::hasText)
                        .map(node -> {
                            String[] parts = node.split(":");
                            String host = parts[0].trim();
                            int port = parts.length > 1 ? Integer.parseInt(parts[1].trim()) : 6379;
                            return new Node(host, port);
                        })
                        .toList();
                return nodes.isEmpty() ? null : () -> nodes;
            }
        };
    }

    /**
     * Returns the configured Redis host, or throws when it is missing or blank.
     * There is deliberately no default endpoint: every deployment must name its own database.
     */
    static String requireRedisHost(String host) {
        if (!StringUtils.hasText(host)) {
            throw new IllegalStateException("REDIS_HOST is not set: set the REDIS_HOST environment variable "
                    + "(property spring.data.redis.host) to your Redis endpoint.");
        }
        return host;
    }

    /**
     * Builds the socket options: connect timeout, TCP_NODELAY, keepalive idle/interval/count, and
     * TCP_USER_TIMEOUT. Lettuce can apply TCP_USER_TIMEOUT only on native epoll (and logs a WARN on
     * every connect otherwise), so it is enabled only when {@code nativeEpoll} is true.
     */
    static SocketOptions buildSocketOptions(RedisConfigurationProperties.SocketProperties socket, boolean nativeEpoll) {
        return SocketOptions.builder()
                .connectTimeout(socket.getConnectTimeout())
                .tcpNoDelay(socket.isTcpNoDelay())
                .keepAlive(SocketOptions.KeepAliveOptions.builder()
                        .enable(socket.isKeepAlive())
                        .idle(socket.getKeepAliveIdle())
                        .interval(socket.getKeepAliveInterval())
                        .count(socket.getKeepAliveCount())
                        .build())
                .tcpUserTimeout(SocketOptions.TcpUserTimeoutOptions.builder()
                        .enable(nativeEpoll)
                        .tcpUserTimeout(socket.getTcpUserTimeout())
                        .build())
                .build();
    }

    /**
     * Resolves how the Redis server's TLS certificate is verified and logs the active mode once.
     * The CA comes from the SSL bundle named by {@code spring.data.redis.ssl.bundle} when that bundle
     * has a trust store (a PEM CA file), otherwise from the JVM default trust store.
     */
    @Bean
    public RedisTlsSettings redisTlsSettings(DataRedisProperties redisProperties, ObjectProvider<SslBundles> sslBundles) {
        String bundleName = redisProperties.getSsl().getBundle();
        SslBundle trustBundle = StringUtils.hasText(bundleName) ? sslBundles.getObject().getBundle(bundleName) : null;
        RedisTlsSettings settings = RedisTlsSettings.resolve(properties.getSsl(), trustBundle, bundleName);

        if (!isSslEnabled(redisProperties)) {
            log.info("Redis TLS is disabled; the connection is plaintext.");
        } else if (settings.mode() == RedisTlsMode.NONE) {
            log.warn("Redis TLS peer verification is DISABLED: the connection is unverified.");
        } else if (settings.mode() == RedisTlsMode.FULL) {
            log.info("Redis TLS verification mode: FULL (certificate chain and hostname), trust: {}",
                    settings.trustSource());
        } else {
            log.info("Redis TLS verification mode: CHAIN_ONLY (certificate chain only, hostname not checked), "
                    + "trust: {}", settings.trustSource());
        }
        return settings;
    }

    private boolean isSslEnabled(DataRedisProperties redisProperties) {
        return properties.getSsl().isEnabled()
                || (redisProperties.getSsl() != null && redisProperties.getSsl().isEnabled());
    }

    /**
     * Customizes Lettuce client configuration with production best practices:
     * - Socket keep-alive to avoid connection drops across firewalls/proxies.
     * - TLS/SSL & SNI (Server Name Indication) configuration for OpenShift/Ingress routes.
     * - Cluster topology refresh (adaptive triggers and periodic refresh) for seamless failover.
     * - Auto-reconnect and ping-before-activate to ensure healthy connections.
     * - While disconnected, commands fail at once instead of piling up in memory; the cache falls back to source.
     */
    @Bean
    public LettuceClientConfigurationBuilderCustomizer lettuceClientConfigurationBuilderCustomizer(
            DataRedisProperties redisProperties, RedisTlsSettings tlsSettings) {
        return clientConfigurationBuilder -> {
            log.info("Configuring Lettuce client with production best practices...");

            // Determine SSL requirement from spring.data.redis.ssl
            boolean isSsl = isSslEnabled(redisProperties);

            if (isSsl) {
                log.info("Enabling SSL/TLS for Redis connection.");
                var sslBuilder = clientConfigurationBuilder.useSsl();
                if (tlsSettings.mode() == RedisTlsMode.NONE) {
                    sslBuilder.disablePeerVerification();
                }
            }

            // Socket tuning: keepalive probes, and TCP_USER_TIMEOUT only where native epoll can apply it
            boolean nativeEpoll = EpollProvider.isAvailable();
            SocketOptions socketOptions = buildSocketOptions(properties.getSocket(), nativeEpoll);
            if (nativeEpoll) {
                log.info("Redis client transport: native epoll; TCP_USER_TIMEOUT {} is active.",
                        properties.getSocket().getTcpUserTimeout());
            } else {
                log.warn("Redis client transport: NIO (native epoll not available); TCP_USER_TIMEOUT is inactive.");
            }

            // SSL & SNI configuration
            SslOptions sslOptions = null;
            if (isSsl) {
                SslOptions.Builder sslOptionsBuilder = SslOptions.builder().jdkSslProvider();

                if (properties.getSsl().isUseSni()) {
                    String sniHost = StringUtils.hasText(properties.getSsl().getSniServerName())
                            ? properties.getSsl().getSniServerName()
                            : redisProperties.getHost();

                    if (StringUtils.hasText(sniHost)) {
                        log.info("Configuring TLS SNI (Server Name Indication) for hostname: {}", sniHost);
                        List<SNIServerName> serverNames = Collections.singletonList(new SNIHostName(sniHost));
                        sslOptionsBuilder.sslParameters(() -> {
                            SSLParameters parameters = new SSLParameters();
                            parameters.setServerNames(serverNames);
                            return parameters;
                        });
                    }
                }

                // Bundle CA or JVM trust store, wrapped for chain-only mode. Boot applies
                // spring.data.redis.ssl.bundle to ClientOptions, but this customizer replaces them.
                if (tlsSettings.trustManagerFactory() != null) {
                    sslOptionsBuilder.trustManager(tlsSettings.trustManagerFactory());
                }

                sslOptions = sslOptionsBuilder.build();
            }

            io.lettuce.core.protocol.ProtocolVersion protocolVersion =
                    "RESP3".equalsIgnoreCase(properties.getProtocol())
                            ? io.lettuce.core.protocol.ProtocolVersion.RESP3
                            : io.lettuce.core.protocol.ProtocolVersion.RESP2;
            log.info("Configuring Lettuce protocol version: {}", protocolVersion);

            boolean isCluster = redisProperties.getCluster() != null
                    && redisProperties.getCluster().getNodes() != null
                    && redisProperties.getCluster().getNodes().stream().anyMatch(StringUtils::hasText);

            if (isCluster) {
                log.info("Cluster nodes configured. Applying ClusterTopologyRefreshOptions.");
                ClusterTopologyRefreshOptions topologyRefreshOptions = ClusterTopologyRefreshOptions.builder()
                        .enableAllAdaptiveRefreshTriggers() // Refreshes on MOVED, ASK, PERSISTENT_RECONNECTS, UNCOVERED_SLOT
                        .enablePeriodicRefresh(properties.getTopologyRefresh().getPeriodicRefreshInterval())
                        .dynamicRefreshSources(properties.getTopologyRefresh().isDynamicRefreshSources())
                        .build();

                ClusterClientOptions.Builder clusterClientOptionsBuilder = ClusterClientOptions.builder()
                        .protocolVersion(protocolVersion)
                        .socketOptions(socketOptions)
                        .autoReconnect(properties.isAutoReconnect())
                        .pingBeforeActivateConnection(properties.isPingBeforeActivate())
                        .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                        .topologyRefreshOptions(topologyRefreshOptions);

                if (sslOptions != null) {
                    clusterClientOptionsBuilder.sslOptions(sslOptions);
                }

                clientConfigurationBuilder.clientOptions(clusterClientOptionsBuilder.build());
            } else {
                log.info("Single endpoint / Standalone proxy mode is configured.");
                ClientOptions.Builder clientOptionsBuilder = ClientOptions.builder()
                        .protocolVersion(protocolVersion)
                        .socketOptions(socketOptions)
                        .autoReconnect(properties.isAutoReconnect())
                        .pingBeforeActivateConnection(properties.isPingBeforeActivate())
                        .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);

                if (sslOptions != null) {
                    clientOptionsBuilder.sslOptions(sslOptions);
                }

                clientConfigurationBuilder.clientOptions(clientOptionsBuilder.build());
            }
        };
    }

    /**
     * Best practice RedisTemplate configuration:
     * - Keys: UTF-8 String serializer
     * - Values: shared JSON serializer (JavaTimeModule, only com.quasys types deserialized)
     * - Hash Keys: UTF-8 String serializer
     * - Hash Values: Generic Jackson 2 JSON serializer
     */
    @Bean
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory connectionFactory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);

        // JSON values with java.time support; only com.quasys types may be created when reading
        GenericJackson2JsonRedisSerializer jsonSerializer = RedisJsonSerialization.jsonSerializer();
        PrefixStringRedisSerializer prefixKeySerializer = new PrefixStringRedisSerializer(properties.getNormalizedKeyPrefix());
        StringRedisSerializer standardStringSerializer = new StringRedisSerializer();

        // Key serializers (transparent prefix applied for Redis Enterprise ACL multi-tenancy)
        template.setKeySerializer(prefixKeySerializer);
        template.setStringSerializer(prefixKeySerializer);
        // Hash key fields do not use prefix (standard Redis convention)
        template.setHashKeySerializer(standardStringSerializer);

        // Value serializers
        template.setValueSerializer(jsonSerializer);
        template.setHashValueSerializer(jsonSerializer);

        template.afterPropertiesSet();
        return template;
    }
}
