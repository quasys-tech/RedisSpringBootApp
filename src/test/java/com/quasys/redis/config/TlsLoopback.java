package com.quasys.redis.config;

import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.pem.PemSslStoreBundle;
import org.springframework.boot.ssl.pem.PemSslStoreDetails;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.util.List;

/**
 * Real TLS handshakes on the loopback interface, against a server that presents the test-only
 * certificate for {@code redis.test.example} (see {@code src/test/resources/tls/README.md}).
 * No Redis and no outside network are involved.
 */
final class TlsLoopback {

    private static final int TIMEOUT_MILLIS = 5000;

    private TlsLoopback() {
    }

    /**
     * Connects to a one-shot loopback TLS server and completes the handshake, verifying the server
     * with {@code clientTrust} and checking {@code hostName} the way Lettuce does in FULL mode
     * (endpoint identification {@code HTTPS} plus SNI). A rejected server surfaces as
     * {@link javax.net.ssl.SSLHandshakeException}.
     */
    static void handshake(TrustManagerFactory clientTrust, String hostName) throws IOException {
        SSLContext serverContext = SslBundle.of(new PemSslStoreBundle(
                PemSslStoreDetails.forCertificate("classpath:tls/server.crt").withPrivateKey("classpath:tls/server.key"),
                null)).createSslContext();
        SSLContext clientContext;
        try {
            clientContext = SSLContext.getInstance("TLS");
            clientContext.init(null, clientTrust.getTrustManagers(), null);
        }
        catch (GeneralSecurityException ex) {
            throw new IOException("Could not create the client TLS context", ex);
        }

        InetAddress loopback = InetAddress.getLoopbackAddress();
        try (SSLServerSocket server = (SSLServerSocket) serverContext.getServerSocketFactory()
                .createServerSocket(0, 1, loopback)) {
            server.setSoTimeout(TIMEOUT_MILLIS);
            Thread acceptor = new Thread(() -> {
                try (SSLSocket accepted = (SSLSocket) server.accept()) {
                    accepted.setSoTimeout(TIMEOUT_MILLIS);
                    accepted.startHandshake();
                }
                catch (IOException ignored) {
                    // The client side reports the outcome; a rejected handshake also fails here.
                }
            }, "tls-loopback-server");
            acceptor.setDaemon(true);
            acceptor.start();

            int port = server.getLocalPort();
            try (Socket raw = new Socket()) {
                raw.connect(new InetSocketAddress(loopback, port), TIMEOUT_MILLIS);
                try (SSLSocket client = (SSLSocket) clientContext.getSocketFactory()
                        .createSocket(raw, hostName, port, true)) {
                    SSLParameters parameters = client.getSSLParameters();
                    parameters.setEndpointIdentificationAlgorithm("HTTPS");
                    parameters.setServerNames(List.of(new SNIHostName(hostName)));
                    client.setSSLParameters(parameters);
                    client.setSoTimeout(TIMEOUT_MILLIS);
                    client.startHandshake();
                }
            }
        }
    }

    /** A trust manager factory that trusts only the PEM certificate(s) at {@code classpathPem}. */
    static TrustManagerFactory trustOnly(String classpathPem) {
        return SslBundle.of(new PemSslStoreBundle(null, PemSslStoreDetails.forCertificate(classpathPem)))
                .getManagers().getTrustManagerFactory();
    }
}
