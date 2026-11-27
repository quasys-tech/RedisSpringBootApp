package com.quasys.redis.support;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A minimal RESP responder for offline client tests, not a Redis implementation.
 *
 * <p>It listens on the loopback interface and answers {@code PING} with {@code +PONG},
 * {@code GET} with a nil bulk string, and every other command with {@code +OK}. Tests that
 * use it should select RESP2 so the client sends no {@code HELLO}.
 */
public final class FakeRedisServer implements AutoCloseable {

    private static final byte[] PONG = "+PONG\r\n".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] NIL = "$-1\r\n".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] OK = "+OK\r\n".getBytes(StandardCharsets.US_ASCII);

    private final ServerSocket serverSocket;
    private final List<Socket> clients = new CopyOnWriteArrayList<>();
    private final List<String> commands = new CopyOnWriteArrayList<>();
    private volatile boolean closed;

    private FakeRedisServer(ServerSocket serverSocket) {
        this.serverSocket = serverSocket;
    }

    public static FakeRedisServer start() {
        try {
            ServerSocket socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            FakeRedisServer server = new FakeRedisServer(socket);
            Thread acceptor = new Thread(server::acceptLoop, "fake-redis-accept-" + socket.getLocalPort());
            acceptor.setDaemon(true);
            acceptor.start();
            return server;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public static int unusedPort() {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    public List<String> commands() {
        return new ArrayList<>(commands);
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        closeQuietly(serverSocket);
        for (Socket client : clients) {
            closeQuietly(client);
        }
    }

    private void acceptLoop() {
        while (!closed) {
            try {
                Socket client = serverSocket.accept();
                clients.add(client);
                if (closed) {
                    closeQuietly(client);
                    return;
                }
                Thread reader = new Thread(() -> serve(client), "fake-redis-client-" + client.getPort());
                reader.setDaemon(true);
                reader.start();
            } catch (IOException ex) {
                return;
            }
        }
    }

    private void serve(Socket client) {
        try (client) {
            InputStream in = new BufferedInputStream(client.getInputStream());
            OutputStream out = client.getOutputStream();
            while (!closed) {
                List<String> args = readCommand(in);
                if (args.isEmpty()) {
                    continue;
                }
                String name = args.get(0).toUpperCase(Locale.ROOT);
                commands.add(name);
                out.write(reply(name));
                out.flush();
            }
        } catch (EOFException | SocketException ex) {
            // client went away or the server was closed
        } catch (IOException ex) {
            if (!closed) {
                throw new UncheckedIOException(ex);
            }
        }
    }

    private static byte[] reply(String command) {
        return switch (command) {
            case "PING" -> PONG;
            case "GET" -> NIL;
            default -> OK;
        };
    }

    private static List<String> readCommand(InputStream in) throws IOException {
        String header = readLine(in);
        if (!header.startsWith("*")) {
            throw new IOException("Expected a RESP array, got: " + header);
        }
        int count = Integer.parseInt(header.substring(1));
        List<String> args = new ArrayList<>(Math.max(count, 0));
        for (int i = 0; i < count; i++) {
            String bulk = readLine(in);
            if (!bulk.startsWith("$")) {
                throw new IOException("Expected a RESP bulk string, got: " + bulk);
            }
            int length = Integer.parseInt(bulk.substring(1));
            byte[] data = in.readNBytes(length);
            if (data.length < length) {
                throw new EOFException();
            }
            readLine(in); // trailing CRLF
            args.add(new String(data, StandardCharsets.UTF_8));
        }
        return args;
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int previous = -1;
        while (true) {
            int next = in.read();
            if (next < 0) {
                throw new EOFException();
            }
            if (previous == '\r' && next == '\n') {
                byte[] bytes = line.toByteArray();
                return new String(bytes, 0, bytes.length - 1, StandardCharsets.US_ASCII);
            }
            line.write(next);
            previous = next;
        }
    }

    private static void closeQuietly(AutoCloseable closeable) {
        try {
            closeable.close();
        } catch (Exception ignored) {
            // best effort
        }
    }
}
