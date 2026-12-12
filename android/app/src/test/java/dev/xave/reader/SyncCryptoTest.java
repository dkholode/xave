package dev.xave.reader;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Random;
import org.junit.Test;

public final class SyncCryptoTest {
    private static final int HEADER = 32;
    private static final int SEALED_CHUNK = 4 + 64 * 1024 + 16;

    private static byte[] bytes(int size) {
        byte[] bytes = new byte[size];
        new Random(size).nextBytes(bytes);
        return bytes;
    }

    private static byte[] seal(byte[] plain, SyncCrypto.Key key) throws Exception {
        ByteArrayOutputStream sealed = new ByteArrayOutputStream();
        try (OutputStream out = SyncCrypto.seal(sealed, key)) { out.write(plain); }
        return sealed.toByteArray();
    }

    private static byte[] open(byte[] sealed, SyncCrypto.Key key) throws Exception {
        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        try (InputStream in = SyncCrypto.open(new ByteArrayInputStream(sealed), key)) {
            byte[] buffer = new byte[5000];
            for (int n = in.read(buffer); n != -1; n = in.read(buffer)) plain.write(buffer, 0, n);
        }
        return plain.toByteArray();
    }

    private static void assertDamaged(byte[] sealed, SyncCrypto.Key key) throws Exception {
        try {
            open(sealed, key);
            fail("Opened a damaged snapshot");
        } catch (SyncCrypto.Damaged expected) { }
    }

    private static SyncCrypto.Key key(int seed) throws Exception {
        byte[] secret = new byte[SyncCrypto.SECRET_BYTES];
        Arrays.fill(secret, (byte)seed);
        return new SyncCrypto.Key(secret);
    }

    @Test public void aSnapshotOpensWithItsCodeWhateverItsSize() throws Exception {
        for (int size : new int[]{0, 1, 64 * 1024, 64 * 1024 + 1, 200_000}) {
            byte[] plain = bytes(size);
            assertArrayEquals("size " + size, plain, open(seal(plain, key(1)), key(1)));
        }
    }

    @Test public void anotherCodeCannotOpenASnapshot() throws Exception {
        byte[] sealed = seal(bytes(1000), key(1));
        try {
            open(sealed, key(2));
            fail("Opened with another code");
        } catch (SyncCrypto.WrongKey expected) { }
        assertFalse(SyncCrypto.matches(new ByteArrayInputStream(sealed), key(2)));
        assertTrue(SyncCrypto.matches(new ByteArrayInputStream(sealed), key(1)));
    }

    @Test public void aChangedByteAnywhereStopsTheSnapshotOpening() throws Exception {
        byte[] sealed = seal(bytes(200_000), key(1));
        // The salt, the first chunk's length, inside the first chunk, inside the last chunk, and its tag.
        for (int at : new int[]{20, HEADER + 1, HEADER + 100, sealed.length - 40, sealed.length - 1}) {
            byte[] changed = sealed.clone();
            changed[at] ^= 1;
            try {
                open(changed, key(1));
                fail("Opened with byte " + at + " changed");
            } catch (SyncCrypto.Damaged expected) { }
        }
    }

    @Test public void aSnapshotMissingItsLastChunkOrWithChunksSwappedDoesNotOpen() throws Exception {
        byte[] sealed = seal(bytes(200_000), key(1));
        assertDamaged(Arrays.copyOf(sealed, HEADER + 3 * SEALED_CHUNK), key(1));
        assertDamaged(Arrays.copyOf(sealed, sealed.length - 10), key(1));
        byte[] swapped = sealed.clone();
        System.arraycopy(sealed, HEADER + SEALED_CHUNK, swapped, HEADER, SEALED_CHUNK);
        System.arraycopy(sealed, HEADER, swapped, HEADER + SEALED_CHUNK, SEALED_CHUNK);
        assertDamaged(swapped, key(1));
        byte[] extended = Arrays.copyOf(sealed, sealed.length + 1);
        assertDamaged(extended, key(1));
    }

    @Test public void aFileThatIsNotASnapshotIsDamagedNotAnotherCode() throws Exception {
        assertDamaged("Notes about the sync folder".getBytes("UTF-8"), key(1));
    }

    @Test public void theCodeSpellsTheSecretInGroupsThatTypeBack() throws Exception {
        byte[] zeros = new byte[SyncCrypto.SECRET_BYTES];
        // 26 A's for the zero bits, then the check: the first 10 bits of SHA-256 of 16 zero bytes, 0x3747…, are 6 and 29.
        assertEquals("AAAA-AAAA-AAAA-AAAA-AAAA-AAAA-AAG7", SyncCrypto.code(zeros));
        byte[] secret = SyncCrypto.newSecret();
        String code = SyncCrypto.code(secret);
        assertArrayEquals(secret, SyncCrypto.secret(code));
        assertArrayEquals(secret, SyncCrypto.secret(" " + code.toLowerCase().replace("-", " ") + "\n"));
    }

    @Test public void aMistypedOrShortCodeIsRefused() throws Exception {
        String code = SyncCrypto.code(new byte[SyncCrypto.SECRET_BYTES]);
        assertNull(SyncCrypto.secret(code.replaceFirst("A", "B")));
        assertNull(SyncCrypto.secret(code.substring(0, code.length() - 1)));
        assertNull(SyncCrypto.secret(code.replaceFirst("A", "0")));
        assertNull(SyncCrypto.secret(""));
    }
}
