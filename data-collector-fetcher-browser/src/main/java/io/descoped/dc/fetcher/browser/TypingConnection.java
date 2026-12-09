package io.descoped.dc.fetcher.browser;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.fetch.FetchFailedException;
import io.descoped.dc.api.fetch.SecretInput;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * The connection a session types a secret over: a second, short connection of its own to the browser, a WebSocket
 * (RFC 6455) written by hand over a blocking {@link SocketChannel}, so that the one message that carries the secret is
 * built in the secret's guarded workspace and written from there, in place. The JDK's WebSocket, which the session's
 * other commands go over, copies a text into buffers of the heap that it reuses and never wipes, and encodes it on a
 * thread of its own, after a callback has returned.
 * <p>
 * The connection is to the page's own WebSocket ({@code /devtools/page/<target>}), not to the browser's: attaching to
 * the page from the browser's ({@code Target.attachToTarget}) is answered with the page's title and URL
 * ({@code Target.attachedToTarget}), which a script of the page may have filled with what was typed before. It sends
 * the one command {@code Input.insertText} with the secret as its text, which the browser types into the element that
 * has the focus, reads its answer, and closes. The message is a text frame, masked as a client masks it, whose payload
 * is the command with the secret written into it as a JSON string byte by byte; it is built in the workspace, written
 * from it, and the workspace is wiped. The browser's answers are small and carry no secret: what it is asked to type
 * it does not send back. Nothing of the connection is logged, and no message of it is put in a failure's.
 */
final class TypingConnection implements AutoCloseable {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ACCEPT_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final SecureRandom RANDOM = new SecureRandom();
    // the most of a message of the browser and of its answer to the handshake: its answers here are small
    private static final int MOST_MESSAGE = 1 << 20;
    private static final int MOST_HEADER = 16 << 10;
    private static final long INSERT = 1;
    private static final String PAGE_PATH = "/devtools/page/";
    private static final int TEXT = 0x1;
    private static final int CONTINUATION = 0x0;
    private static final int CLOSE = 0x8;
    private static final int PING = 0x9;
    private static final int PONG = 0xA;
    // a frame's header: two bytes, at most eight of length, and four of the mask
    private static final int MOST_FRAME_HEADER = 14;
    // a byte of the secret takes at most six in a JSON string: backslash, u, and four hex digits
    private static final int MOST_ESCAPED = 6;
    private static final byte[] HEX = "0123456789abcdef".getBytes(StandardCharsets.US_ASCII);

    private final SocketChannel channel;
    private final InputStream in;
    private final Consumer<String> heard;
    private final byte[] prefix;
    private final byte[] suffix;

    private TypingConnection(SocketChannel channel, InputStream in, Consumer<String> heard) {
        this.channel = channel;
        this.in = in;
        this.heard = heard;
        String written = JSON.createObjectNode().put("id", INSERT).put("method", "Input.insertText").toString();
        // the command's last brace is the parameters' place: {"id":1,"method":"...","params":{"text":"<secret>"}}
        this.prefix = (written.substring(0, written.length() - 1) + ",\"params\":{\"text\":\"")
                .getBytes(StandardCharsets.UTF_8);
        this.suffix = "\"}}".getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Connects to the page's WebSocket.
     *
     * @param webSocket the browser's WebSocket, at an address: the page's is at the same address
     * @param target    the page, as the browser names it
     * @param deadline  the deadline, in {@link System#nanoTime()}
     * @param heard     given every message of the browser, for a test; nothing else keeps it
     * @return the connection
     * @throws IOException          when the browser cannot be reached, refuses the connection, or does not answer in
     *                              time
     * @throws InterruptedException when the thread is interrupted
     */
    static TypingConnection open(URI webSocket, String target, long deadline, Consumer<String> heard)
            throws IOException, InterruptedException {
        if (!target.matches("[A-Za-z0-9_-]+")) {
            throw new FetchFailedException("The browser named its page with what is not a name");
        }
        URI page = URI.create("ws://" + webSocket.getRawAuthority() + PAGE_PATH + target);
        String host = webSocket.getHost();
        if (host == null || webSocket.getPort() < 0) {
            throw new FetchFailedException("The browser named a WebSocket without a host and a port");
        }
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        SocketChannel channel = SocketChannel.open();
        try {
            channel.socket().connect(new InetSocketAddress(host, webSocket.getPort()), millis(deadline));
            channel.socket().setTcpNoDelay(true);
            InputStream in = new BufferedInputStream(channel.socket().getInputStream());
            handshake(channel, in, page, deadline);
            return new TypingConnection(channel, in, heard);
        } catch (FetchFailedException | RuntimeException e) {
            channel.close();
            throw e;
        } catch (IOException e) {
            channel.close();
            interrupted();
            throw failed(e);
        }
    }

    // a failure of the connection, named by its class: a timeout, or what ended it
    private static FetchFailedException failed(IOException e) {
        return new FetchFailedException(e instanceof SocketTimeoutException
                ? "The browser did not answer on the typing connection within the time of a step"
                : "The typing connection to the browser failed: " + e.getClass().getName());
    }

    /**
     * Types a secret into the element of the page that has the focus: the command is built in the secret's workspace
     * and written from it.
     *
     * @param secret   the secret
     * @param deadline the deadline, in {@link System#nanoTime()}
     * @throws IOException          when the browser does not take it, or the connection fails
     * @throws InterruptedException when the thread is interrupted
     */
    void type(SecretInput secret, long deadline) throws IOException, InterruptedException {
        long length = secret.length();
        long workspace = MOST_FRAME_HEADER + prefix.length + MOST_ESCAPED * length + suffix.length;
        try {
            secret.withSegment(workspace, (bytes, space) -> {
                try {
                    write(space, frame(bytes, space));
                } finally {
                    space.fill((byte) 0);
                }
                return null;
            });
            if (answer(in, channel, INSERT, deadline, heard).has("error")) {
                throw new FetchFailedException("The browser did not type the secret");
            }
        } catch (FetchFailedException e) {
            throw e;
        } catch (IOException e) {
            interrupted();
            throw failed(e);
        }
    }

    // the frame of the command with the secret, masked, in the workspace: its length
    private long frame(MemorySegment secret, MemorySegment space) {
        long escaped = 0;
        for (long i = 0; i < secret.byteSize(); i++) {
            escaped += escapedLength(secret.get(ValueLayout.JAVA_BYTE, i));
        }
        long payload = prefix.length + escaped + suffix.length;
        long at = 0;
        space.set(ValueLayout.JAVA_BYTE, at++, (byte) (0x80 | TEXT));
        if (payload < 126) {
            space.set(ValueLayout.JAVA_BYTE, at++, (byte) (0x80 | payload));
        } else if (payload <= 0xFFFF) {
            space.set(ValueLayout.JAVA_BYTE, at++, (byte) (0x80 | 126));
            space.set(ValueLayout.JAVA_BYTE, at++, (byte) (payload >>> 8));
            space.set(ValueLayout.JAVA_BYTE, at++, (byte) payload);
        } else {
            space.set(ValueLayout.JAVA_BYTE, at++, (byte) (0x80 | 127));
            for (int shift = 56; shift >= 0; shift -= 8) {
                space.set(ValueLayout.JAVA_BYTE, at++, (byte) (payload >>> shift));
            }
        }
        byte[] mask = new byte[4];
        RANDOM.nextBytes(mask);
        for (byte b : mask) {
            space.set(ValueLayout.JAVA_BYTE, at++, b);
        }
        long start = at;
        for (byte b : prefix) {
            at = masked(space, at, start, mask, b);
        }
        for (long i = 0; i < secret.byteSize(); i++) {
            byte b = secret.get(ValueLayout.JAVA_BYTE, i);
            int unsigned = b & 0xFF;
            if (b == '"' || b == '\\') {
                at = masked(space, at, start, mask, (byte) '\\');
                at = masked(space, at, start, mask, b);
            } else if (unsigned < 0x20) {
                at = masked(space, at, start, mask, (byte) '\\');
                at = masked(space, at, start, mask, (byte) 'u');
                at = masked(space, at, start, mask, (byte) '0');
                at = masked(space, at, start, mask, (byte) '0');
                at = masked(space, at, start, mask, HEX[unsigned >>> 4]);
                at = masked(space, at, start, mask, HEX[unsigned & 0xF]);
            } else {
                at = masked(space, at, start, mask, b);
            }
        }
        for (byte b : suffix) {
            at = masked(space, at, start, mask, b);
        }
        return at;
    }

    private static long masked(MemorySegment space, long at, long start, byte[] mask, byte b) {
        space.set(ValueLayout.JAVA_BYTE, at, (byte) (b ^ mask[(int) ((at - start) & 3)]));
        return at + 1;
    }

    private static int escapedLength(byte b) {
        if (b == '"' || b == '\\') {
            return 2;
        }
        return (b & 0xFF) < 0x20 ? MOST_ESCAPED : 1;
    }

    // the frame written from the workspace, a direct buffer the channel writes in place
    private void write(MemorySegment space, long length) throws IOException {
        ByteBuffer out = space.asSlice(0, length).asByteBuffer();
        while (out.hasRemaining()) {
            channel.write(out);
        }
    }

    /**
     * Closes the connection, telling the browser first.
     */
    @Override
    public void close() {
        try {
            if (channel.isOpen()) {
                send(channel, CLOSE, new byte[]{0x03, (byte) 0xE8});
            }
        } catch (IOException _) {
            // the connection has ended already
        } finally {
            try {
                channel.close();
            } catch (IOException _) {
                // closed
            }
        }
    }

    // the opening handshake of a WebSocket, without an Origin: the browser takes a connection that names none
    private static void handshake(SocketChannel channel, InputStream in, URI webSocket, long deadline)
            throws IOException {
        byte[] nonce = new byte[16];
        RANDOM.nextBytes(nonce);
        String key = Base64.getEncoder().encodeToString(nonce);
        String request = "GET " + webSocket.getRawPath() + " HTTP/1.1\r\n"
                + "Host: " + webSocket.getRawAuthority() + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n\r\n";
        ByteBuffer out = ByteBuffer.wrap(request.getBytes(StandardCharsets.US_ASCII));
        while (out.hasRemaining()) {
            channel.write(out);
        }
        String[] lines = head(channel, in, deadline).split("\r\n");
        String[] status = lines[0].split(" ", 3);
        if (status.length < 2 || !status[0].startsWith("HTTP/1.1") || !"101".equals(status[1])) {
            throw new FetchFailedException("The browser answered the typing connection with "
                    + (status.length < 2 ? "no status" : status[1].replaceAll("\\D", "")));
        }
        if (!expected(key).equals(accept(lines))) {
            throw new FetchFailedException("The browser's answer to the typing connection is not one of a WebSocket");
        }
    }

    // the head of the browser's answer to the handshake, up to the blank line that ends it
    private static String head(SocketChannel channel, InputStream in, long deadline) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        while (true) {
            channel.socket().setSoTimeout(millis(deadline));
            int b = in.read();
            if (b < 0) {
                throw new FetchFailedException("The browser ended the typing connection before it was opened");
            }
            head.write(b);
            if (head.size() > MOST_HEADER) {
                throw new FetchFailedException("The browser's answer to the typing connection is too long");
            }
            byte[] read = head.toByteArray();
            int n = read.length;
            if (n >= 4 && read[n - 4] == '\r' && read[n - 3] == '\n' && read[n - 2] == '\r' && read[n - 1] == '\n') {
                return head.toString(StandardCharsets.ISO_8859_1);
            }
        }
    }

    // the last Sec-WebSocket-Accept among the lines of the head after its status, or null
    private static String accept(String[] lines) {
        String accept = null;
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon > 0 && lines[i].substring(0, colon).strip().toLowerCase(Locale.ROOT)
                    .equals("sec-websocket-accept")) {
                accept = lines[i].substring(colon + 1).strip();
            }
        }
        return accept;
    }

    // the Sec-WebSocket-Accept of RFC 6455 (4.2.2): the SHA-1 of the key and the protocol's GUID, as the protocol
    // fixes it; it shows the answer is a WebSocket's and protects nothing
    private static String expected(String key) {
        try {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                    .digest((key + ACCEPT_GUID).getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The JDK has no SHA-1", e);
        }
    }

    // a frame of the client's, masked, from the heap: what it carries is no secret
    private static void send(SocketChannel channel, int opcode, byte[] payload) throws IOException {
        int length = payload.length;
        ByteBuffer frame = ByteBuffer.allocate(MOST_FRAME_HEADER + length);
        frame.put((byte) (0x80 | opcode));
        if (length < 126) {
            frame.put((byte) (0x80 | length));
        } else if (length <= 0xFFFF) {
            frame.put((byte) (0x80 | 126)).putShort((short) length);
        } else {
            frame.put((byte) (0x80 | 127)).putLong(length);
        }
        byte[] mask = new byte[4];
        RANDOM.nextBytes(mask);
        frame.put(mask);
        for (int i = 0; i < length; i++) {
            frame.put((byte) (payload[i] ^ mask[i & 3]));
        }
        frame.flip();
        while (frame.hasRemaining()) {
            channel.write(frame);
        }
    }

    // the browser's answer to a command, by its id; a ping is answered, and any other message dropped as it comes
    private static JsonNode answer(InputStream in, SocketChannel channel, long id, long deadline,
                                   Consumer<String> heard) throws IOException {
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        while (true) {
            int first = read(in, channel, deadline);
            int second = read(in, channel, deadline);
            boolean fin = (first & 0x80) != 0;
            int opcode = first & 0x0F;
            if ((second & 0x80) != 0) {
                throw new FetchFailedException("The browser masked a frame of the typing connection");
            }
            byte[] payload = payload(in, channel, deadline, second & 0x7F, message.size());
            switch (opcode) {
                case PING -> send(channel, PONG, payload);
                case PONG -> {
                    // not asked for
                }
                case CLOSE -> throw new FetchFailedException("The browser closed the typing connection");
                case TEXT, CONTINUATION -> {
                    message.write(payload);
                    if (fin) {
                        String text = message.toString(StandardCharsets.UTF_8);
                        message.reset();
                        heard.accept(text);
                        JsonNode read = JSON.readTree(text);
                        if (read.path("id").asLong(-1) == id) {
                            return read;
                        }
                    }
                }
                default -> throw new FetchFailedException("The browser sent a frame the typing connection does not"
                        + " read");
            }
        }
    }

    // the payload of a frame, its length the seven bits of its header and the two or eight bytes they call for; the
    // message, with what it holds already, is at most MOST_MESSAGE
    private static byte[] payload(InputStream in, SocketChannel channel, long deadline, long seven, int held)
            throws IOException {
        long length = seven;
        if (length == 126) {
            length = (read(in, channel, deadline) << 8) | read(in, channel, deadline);
        } else if (length == 127) {
            length = 0;
            for (int i = 0; i < 8; i++) {
                length = (length << 8) | read(in, channel, deadline);
            }
        }
        if (length < 0 || length + held > MOST_MESSAGE) {
            throw new FetchFailedException("A message of the browser on the typing connection is too long");
        }
        byte[] payload = new byte[(int) length];
        for (int i = 0; i < payload.length; i++) {
            payload[i] = (byte) read(in, channel, deadline);
        }
        return payload;
    }

    private static int read(InputStream in, SocketChannel channel, long deadline) throws IOException {
        channel.socket().setSoTimeout(millis(deadline));
        int b = in.read();
        if (b < 0) {
            throw new FetchFailedException("The browser ended the typing connection");
        }
        return b;
    }

    // the time left until the deadline, at least a millisecond: a timeout of zero waits for ever
    private static int millis(long deadline) throws SocketTimeoutException {
        long left = deadline - System.nanoTime();
        if (left <= 0) {
            throw new SocketTimeoutException();
        }
        return Math.clamp(TimeUnit.NANOSECONDS.toMillis(left), 1, Integer.MAX_VALUE);
    }

    // a channel closed by an interrupt fails as the interrupt
    private static void interrupted() throws InterruptedException {
        if (Thread.interrupted()) {
            throw new InterruptedException("The typing was interrupted");
        }
    }
}
