package hacklet.nirvana.computer;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** A single HTTP/1.1 exchange. No proxy, cookie jar, cache, authentication callbacks or redirects. */
final class PublicHttps {
    static final class Refused extends IOException {}
    static final class TooLarge extends IOException {}
    private Socket connection;
    private boolean closed;
    int status;
    String type;
    long length = -1;

    synchronized void close() {
        closed = true;
        if (connection == null) return;
        try { connection.close(); } catch (IOException ignored) { }
    }

    // Cancellation or the caller's deadline must also prevent a later address attempt.
    private synchronized Socket nextSocket() throws IOException {
        if (closed) throw new IOException();
        connection = new Socket(Proxy.NO_PROXY);
        return connection;
    }

    private Socket connect(InetAddress[] addresses, int port) throws IOException {
        for (int i = 0; i < addresses.length; i++) {
            Socket socket = nextSocket();
            try {
                socket.connect(new InetSocketAddress(addresses[i], port), 30_000);
                return socket;
            } catch (IOException failure) {
                socket.close();
                if (i == addresses.length - 1) throw failure;
            }
        }
        throw new Refused();
    }

    private static boolean isPublic(InetAddress address) throws UnknownHostException {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) return false;
        byte[] ip = address.getAddress();
        int a = ip[0] & 255, b = ip[1] & 255, c = ip[2] & 255;
        if (ip.length == 4) {
            return a != 0 && a < 224 && !(a == 100 && b >= 64 && b <= 127)
                && !(a == 192 && ((b == 0 && (c == 0 || c == 2)) || (b == 88 && c == 99)))
                && !(a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100)))
                && !(a == 203 && b == 0 && c == 113);
        }
        // DNS64 well-known prefix 64:ff9b::/96. Apply every IPv4 check to its target.
        if (a == 0 && b == 0x64 && c == 0xff && ip[3] == (byte) 0x9b) {
            for (int i = 4; i < 12; i++) if (ip[i] != 0) return false;
            return isPublic(InetAddress.getByAddress(Arrays.copyOfRange(ip, 12, 16)));
        }
        // Global unicast only. Exclude special-use, documentation and 6to4 transition space.
        return (a & 0xe0) == 0x20 && !(a == 0x20 && (b == 2 || (b == 1 && (c < 2 || (c == 13 && ip[3] == (byte) 184)))))
            && !(a == 0x3f && b == 0xff && c < 16);
    }

    InputStream open(URI origin, String method, String path, Map<String,String> headers, byte[] body, long cap) throws Exception {
        String host = origin.getHost();
        if (!"https".equals(origin.getScheme()) || host == null || origin.getUserInfo() != null
                || host.contains("%") || host.endsWith(".") || !path.startsWith("/") || path.contains("\r") || path.contains("\n")) throw new Refused();
        InetAddress[] addresses = InetAddress.getAllByName(host);
        for (InetAddress ip : addresses) if (!isPublic(ip)) throw new Refused();
        int port = origin.getPort() < 0 ? 443 : origin.getPort();
        Socket socket = connect(addresses, port);
        SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket tls = (SSLSocket) factory.createSocket(socket, host, port, true);
        tls.setSoTimeout(60_000);
        SSLParameters params = tls.getSSLParameters();
        params.setEndpointIdentificationAlgorithm("HTTPS");
        tls.setSSLParameters(params);
        tls.startHandshake();

        StringBuilder head = new StringBuilder(method).append(' ').append(path).append(" HTTP/1.1\r\nHost: ")
            .append(origin.getRawAuthority()).append("\r\nConnection: close\r\nAccept-Encoding: identity\r\n");
        for (Map.Entry<String,String> field : headers.entrySet()) {
            if (!field.getKey().matches("[a-zA-Z][a-zA-Z0-9-]*") || field.getValue().chars().anyMatch(Character::isISOControl)) throw new Refused();
            head.append(field.getKey()).append(": ").append(field.getValue()).append("\r\n");
        }
        if (body != null) head.append("Content-Length: ").append(body.length).append("\r\n");
        OutputStream out = tls.getOutputStream();
        out.write(head.append("\r\n").toString().getBytes(StandardCharsets.UTF_8));
        if (body != null) out.write(body);
        out.flush();

        BufferedInputStream input = new BufferedInputStream(tls.getInputStream());
        String first = line(input);
        if (!first.matches("HTTP/1\\.[01] [1-5][0-9]{2}( .*)?")) throw new IOException();
        status = Integer.parseInt(first.substring(9, 12));
        if (status < 200 || status >= 300) return null;
        Map<String,String> fields = new HashMap<>();
        for (int count = 0; ; count++) {
            String line = line(input);
            if (line.isEmpty()) break;
            int colon = line.indexOf(':');
            if (colon <= 0 || count >= 128) throw new IOException();
            String name = line.substring(0, colon).toLowerCase(Locale.ROOT);
            if (!name.equals(name.trim())) throw new IOException();
            if (fields.put(name, line.substring(colon + 1).trim()) != null
                    && (name.equals("content-length") || name.equals("transfer-encoding") || name.equals("content-type") || name.equals("content-encoding"))) throw new IOException();
        }
        type = fields.getOrDefault("content-type", "").split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if (!fields.getOrDefault("content-encoding", "identity").equalsIgnoreCase("identity")) throw new IOException();
        boolean chunks = fields.containsKey("transfer-encoding");
        if (chunks && (!"chunked".equalsIgnoreCase(fields.get("transfer-encoding")) || fields.containsKey("content-length"))) throw new IOException();
        if (fields.containsKey("content-length")) {
            length = Long.parseLong(fields.get("content-length"));
            if (length < 0 || length > cap) throw new TooLarge();
        }
        return new Body(input, chunks, status == 204 ? 0 : length, cap);
    }

    private static String line(InputStream input) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        while (bytes.size() <= 8192) {
            int b = input.read();
            if (b == '\r' && input.read() == '\n') return bytes.toString("ISO-8859-1");
            if (b < 0 || b == '\r' || b == '\n') throw new IOException();
            bytes.write(b);
        }
        throw new IOException();
    }

    private static final class Body extends InputStream {
        final InputStream input;
        final boolean chunks;
        long remaining, budget;
        boolean end;
        Body(InputStream input, boolean chunks, long length, long cap) {
            this.input = input;
            this.chunks = chunks;
            remaining = chunks ? 0 : length;
            budget = cap;
        }
        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
        }
        @Override public int read(byte[] buffer, int offset, int count) throws IOException {
            if (count == 0) return 0;
            if (end) return -1;
            if (chunks && remaining == 0) {
                String hex = line(input).split(";", 2)[0];
                if (!hex.matches("[0-9a-fA-F]{1,15}")) throw new IOException();
                remaining = Long.parseLong(hex, 16);
                if (remaining > budget) throw new TooLarge();
                if (remaining == 0) end = true;
            }
            if (remaining == 0) return -1;
            int n = input.read(buffer, offset, remaining < 0 ? count : (int) Math.min(count, remaining));
            if (n < 0) {
                if (remaining > 0) throw new EOFException();
                return -1;
            }
            if ((budget -= n) < 0) throw new TooLarge();
            if (remaining > 0) remaining -= n;
            if (chunks && remaining == 0 && !line(input).isEmpty()) throw new IOException();
            return n;
        }
    }
}
