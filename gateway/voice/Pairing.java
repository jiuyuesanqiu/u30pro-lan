package one.u30.voice;

import java.io.DataInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Exactly one client per gateway. The process holds the installation's flock. */
final class Pairing {
    private static final long WINDOW_MS = TimeUnit.MINUTES.toMillis(15);
    private final Path pin, pending;
    private final LongSupplier clock;
    private long expires, started;
    private byte[] trusted, expected;

    Pairing(Path directory) throws IOException {
        this(directory, System::currentTimeMillis);
    }

    Pairing(Path directory, LongSupplier clock) throws IOException {
        pin = directory.resolve("iphone.pin"); // Keep existing installations working.
        pending = directory.resolve("pairing.sha256");
        this.clock = clock;
        if (!Files.notExists(pin, LinkOption.NOFOLLOW_LINKS)) {
            trusted = decode(read(pin, 1).get(0));
            return;
        }
        List<String> state = read(pending, 2);
        expected = decode(state.get(0));
        started = System.nanoTime();
        if (state.size() == 1) {
            expires = clock.getAsLong() + WINDOW_MS;
            // Never reopen the enrollment window when the gateway restarts.
            publish(pending, state.get(0) + "\n" + expires + "\n", false);
        } else {
            if (!state.get(1).matches("[0-9]{13}")) throw new IOException("invalid pairing deadline");
            expires = Long.parseLong(state.get(1));
        }
    }

    private static List<String> read(Path path, int maxLines) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 128)
            throw new IOException("missing or invalid pairing file");
        List<String> lines = Files.readAllLines(path, StandardCharsets.US_ASCII);
        if (lines.isEmpty() || lines.size() > maxLines) throw new IOException("invalid pairing state");
        return lines;
    }

    private static byte[] decode(String value) throws IOException {
        if (!value.matches("[A-Za-z0-9+/]{43}=?")) throw new IOException("invalid pairing digest");
        return Base64.getDecoder().decode(value);
    }

    private static void publish(Path target, String text, boolean newPin) throws IOException {
        Path temp = Files.createTempFile(target.getParent(), ".pair-", ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temp.toFile())) {
                out.write(text.getBytes(StandardCharsets.US_ASCII));
                out.getFD().sync();
            }
            if (newPin) {
                // Atomic create-if-absent. Never overwrite an existing authorized key.
                Files.createLink(target, temp);
            } else {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static byte[] field(DataInputStream in, int length) throws IOException {
        if (length <= 0 || length > 512) throw new IOException("invalid field length");
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return bytes;
    }

    void authenticate(DataInputStream in, byte[] nonce) throws Exception {
        int n = in.readUnsignedShort();
        byte[] token = null;
        if (n == 0) {
            if (in.readUnsignedShort() != 32) throw new IOException("invalid pairing code");
            token = field(in, 32);
            n = in.readUnsignedShort();
        }
        ECPublicKey key = (ECPublicKey) KeyFactory.getInstance("EC")
                .generatePublic(new X509EncodedKeySpec(field(in, n)));
        AlgorithmParameters p = AlgorithmParameters.getInstance("EC");
        p.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec curve = p.getParameterSpec(ECParameterSpec.class);
        if (!curve.getCurve().equals(key.getParams().getCurve()) ||
            !curve.getGenerator().equals(key.getParams().getGenerator()) ||
            !curve.getOrder().equals(key.getParams().getOrder())) throw new IOException("P-256 required");
        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(key);
        verifier.update(nonce);
        if (!verifier.verify(field(in, in.readUnsignedShort()))) throw new IOException("invalid signature");

        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        authorize(sha.digest(key.getEncoded()), token == null ? null : sha.digest(token));
    }

    private synchronized void authorize(byte[] presented, byte[] supplied) throws IOException {
        if (trusted != null) {
            // A lost first reply may cause the same key to retry with its original code.
            if (!MessageDigest.isEqual(trusted, presented)) throw new IOException("unpaired");
            return;
        }
        long now = clock.getAsLong();
        if (supplied == null || !MessageDigest.isEqual(expected, supplied) ||
            now >= expires || now < expires - WINDOW_MS ||
            System.nanoTime() - started >= TimeUnit.MILLISECONDS.toNanos(WINDOW_MS)) {
            throw new IOException("unpaired");
        }
        publish(pin, Base64.getEncoder().encodeToString(presented) + "\n", true);
        trusted = presented;
        expected = null;
        // A crash before cleanup still leaves the pin authoritative on restart.
        Files.deleteIfExists(pending);
    }
}
