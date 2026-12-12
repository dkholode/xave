package dev.xave.reader;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The sync code your devices share, and the sealed format of each device's snapshot in the sync folder. Whoever holds the
 * folder, such as a cloud drive, sees only sealed bytes. A snapshot is cut into chunks that are each sealed with AES-GCM
 * under a key of their own file, numbered, and marked when last, so a changed, reordered, or cut-off snapshot fails to open
 * instead of importing part of a library.
 */
final class SyncCrypto {
    static final int SECRET_BYTES = 16;
    // No I, O, 0, or 1, which read alike.
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int CODE_CHARS = 26;
    private static final byte[] MAGIC = "XAVESYN1".getBytes(StandardCharsets.US_ASCII);
    private static final int ID_BYTES = 8;
    private static final int SALT_BYTES = 16;
    private static final int HEADER = MAGIC.length + ID_BYTES + SALT_BYTES;
    private static final int CHUNK = 64 * 1024;
    private static final int TAG_BYTES = 16;
    private static final int LAST = 0x80000000;
    private static final SecureRandom random = new SecureRandom();

    /** The snapshot was sealed with another sync code. */
    static final class WrongKey extends IOException {
        WrongKey() { super("Sealed with another sync code"); }
    }

    /** The snapshot was changed, cut off, or is still being written. */
    static final class Damaged extends IOException {
        Damaged(String message) { super(message); }
    }

    /** The keys one sync code stands for. The id tells a snapshot sealed with another code apart without opening it. */
    static final class Key {
        final byte[] id;
        private final byte[] sealing;

        Key(byte[] secret) throws GeneralSecurityException {
            id = Arrays.copyOf(hmac(secret, "xave sync key id".getBytes(StandardCharsets.US_ASCII)), ID_BYTES);
            sealing = hmac(secret, "xave sync snapshot key".getBytes(StandardCharsets.US_ASCII));
        }
    }

    static byte[] newSecret() {
        byte[] secret = new byte[SECRET_BYTES];
        random.nextBytes(secret);
        return secret;
    }

    /** The code to type on another device: the secret in 26 letters and digits, then 2 that catch a typo, in groups of 4. */
    static String code(byte[] secret) throws GeneralSecurityException {
        StringBuilder text = new StringBuilder();
        int buffer = 0;
        int bits = 0;
        for (byte b : secret) {
            buffer = buffer << 8 | (b & 0xFF);
            bits += 8;
            while (bits >= 5) {
                text.append(ALPHABET.charAt(buffer >>> (bits - 5) & 31));
                bits -= 5;
            }
            buffer &= (1 << bits) - 1;
        }
        if (bits > 0) text.append(ALPHABET.charAt(buffer << (5 - bits) & 31));
        text.append(check(secret));
        StringBuilder grouped = new StringBuilder();
        for (int i = 0; i < text.length(); i += 4) {
            if (i > 0) grouped.append('-');
            grouped.append(text, i, Math.min(text.length(), i + 4));
        }
        return grouped.toString();
    }

    /** Reads a typed or pasted code, ignoring case, spaces, and dashes. Returns null for one that isn't a whole, valid code. */
    static byte[] secret(String code) throws GeneralSecurityException {
        String text = code.toUpperCase(Locale.ROOT).replaceAll("[\\s-]", "");
        if (text.length() != CODE_CHARS + 2) return null;
        byte[] secret = new byte[SECRET_BYTES];
        int buffer = 0;
        int bits = 0;
        int at = 0;
        for (int i = 0; i < CODE_CHARS; i++) {
            int value = ALPHABET.indexOf(text.charAt(i));
            if (value < 0) return null;
            buffer = buffer << 5 | value;
            bits += 5;
            if (bits >= 8) {
                secret[at++] = (byte)(buffer >>> (bits - 8));
                bits -= 8;
                buffer &= (1 << bits) - 1;
            }
        }
        if (at != SECRET_BYTES || buffer != 0) return null;
        return text.substring(CODE_CHARS).equals(check(secret)) ? secret : null;
    }

    private static String check(byte[] secret) throws GeneralSecurityException {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(secret);
        int value = (digest[0] & 0xFF) << 2 | (digest[1] & 0xFF) >>> 6;
        return "" + ALPHABET.charAt(value >>> 5) + ALPHABET.charAt(value & 31);
    }

    /** Wraps out so what's written to it is sealed. Closing the stream writes the last chunk, which marks the snapshot whole. */
    static OutputStream seal(OutputStream out, Key key) throws IOException {
        byte[] header = new byte[HEADER];
        System.arraycopy(MAGIC, 0, header, 0, MAGIC.length);
        System.arraycopy(key.id, 0, header, MAGIC.length, ID_BYTES);
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        System.arraycopy(salt, 0, header, MAGIC.length + ID_BYTES, SALT_BYTES);
        out.write(header);
        return new Sealing(out, new Chunks(key, header));
    }

    /**
     * Opens a sealed snapshot. Throws WrongKey at once for one sealed with another code, and Damaged as soon as a chunk
     * fails to open. Reading to the end is what proves the snapshot whole.
     */
    static InputStream open(InputStream in, Key key) throws IOException {
        return new Opening(in, new Chunks(key, header(in, key)));
    }

    /** Whether a snapshot was sealed with key's code, reading only its header. */
    static boolean matches(InputStream in, Key key) throws IOException {
        try {
            header(in, key);
            return true;
        } catch (WrongKey other) {
            return false;
        }
    }

    static byte[] header(InputStream in, Key key) throws IOException {
        byte[] header = new byte[HEADER];
        try { new DataInputStream(in).readFully(header); } catch (EOFException e) { throw new Damaged("Not a sync snapshot"); }
        if (!Arrays.equals(Arrays.copyOf(header, MAGIC.length), MAGIC)) throw new Damaged("Not a sync snapshot");
        if (!MessageDigest.isEqual(Arrays.copyOfRange(header, MAGIC.length, MAGIC.length + ID_BYTES), key.id)) throw new WrongKey();
        return header;
    }

    private static byte[] hmac(byte[] key, byte[] message) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(message);
    }

    /** Seals and opens one snapshot's chunks. Each snapshot has a key of its own, so chunk numbers never repeat a nonce. */
    private static final class Chunks {
        private final SecretKeySpec key;
        private final byte[] header;
        private final Cipher cipher;
        private long number;

        Chunks(Key sync, byte[] header) throws IOException {
            try {
                byte[] salt = Arrays.copyOfRange(header, MAGIC.length + ID_BYTES, HEADER);
                key = new SecretKeySpec(hmac(sync.sealing, salt), "AES");
                cipher = Cipher.getInstance("AES/GCM/NoPadding");
            } catch (GeneralSecurityException e) {
                throw new IOException(e);
            }
            this.header = header;
        }

        byte[] run(int mode, byte[] bytes, int length, boolean last) throws IOException {
            byte[] nonce = ByteBuffer.allocate(12).putLong(number++).putInt(last ? 1 : 0).array();
            try {
                cipher.init(mode, key, new GCMParameterSpec(TAG_BYTES * 8, nonce));
                cipher.updateAAD(header);
                return cipher.doFinal(bytes, 0, length);
            } catch (AEADBadTagException e) {
                throw new Damaged("Snapshot was changed");
            } catch (GeneralSecurityException e) {
                throw new IOException(e);
            }
        }
    }

    private static final class Sealing extends OutputStream {
        private final OutputStream out;
        private final Chunks chunks;
        private final byte[] buffer = new byte[CHUNK];
        private int filled;
        private boolean closed;

        Sealing(OutputStream out, Chunks chunks) {
            this.out = out;
            this.chunks = chunks;
        }

        @Override public void write(int b) throws IOException {
            write(new byte[]{(byte)b}, 0, 1);
        }

        @Override public void write(byte[] bytes, int offset, int length) throws IOException {
            if (closed) throw new IOException("Snapshot is closed");
            while (length > 0) {
                // A full chunk waits for more bytes, since only then is it known not to be the last.
                if (filled == CHUNK) emit(false);
                int n = Math.min(length, CHUNK - filled);
                System.arraycopy(bytes, offset, buffer, filled, n);
                filled += n;
                offset += n;
                length -= n;
            }
        }

        private void emit(boolean last) throws IOException {
            byte[] sealed = chunks.run(Cipher.ENCRYPT_MODE, buffer, filled, last);
            out.write(ByteBuffer.allocate(4).putInt(sealed.length | (last ? LAST : 0)).array());
            out.write(sealed);
            filled = 0;
        }

        @Override public void close() throws IOException {
            if (closed) return;
            closed = true;
            try { emit(true); } finally { out.close(); }
        }
    }

    private static final class Opening extends InputStream {
        private final DataInputStream in;
        private final Chunks chunks;
        private byte[] chunk = new byte[0];
        private int at;
        private boolean ended;

        Opening(InputStream in, Chunks chunks) {
            this.in = new DataInputStream(in);
            this.chunks = chunks;
        }

        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) == -1 ? -1 : one[0] & 0xFF;
        }

        @Override public int read(byte[] bytes, int offset, int length) throws IOException {
            if (length == 0) return 0;
            while (at == chunk.length) {
                if (ended) return -1;
                next();
            }
            int n = Math.min(length, chunk.length - at);
            System.arraycopy(chunk, at, bytes, offset, n);
            at += n;
            return n;
        }

        private void next() throws IOException {
            int size;
            try { size = in.readInt(); } catch (EOFException e) { throw new Damaged("Snapshot is incomplete"); }
            boolean last = (size & LAST) != 0;
            size &= ~LAST;
            if (size < TAG_BYTES || size > CHUNK + TAG_BYTES) throw new Damaged("Snapshot is malformed");
            byte[] sealed = new byte[size];
            try { in.readFully(sealed); } catch (EOFException e) { throw new Damaged("Snapshot is incomplete"); }
            chunk = chunks.run(Cipher.DECRYPT_MODE, sealed, size, last);
            at = 0;
            if (last) {
                ended = true;
                if (in.read() != -1) throw new Damaged("Snapshot has bytes past its end");
            }
        }

        @Override public void close() throws IOException {
            in.close();
        }
    }
}
