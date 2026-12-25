package one.u30.voice;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.concurrent.*;

final class PairingChecks {
    private static final Path directory = Paths.get(".");
    private static final Path hash = directory.resolve("pairing.sha256");
    private static final Path pin = directory.resolve("iphone.pin");
    private static long now = 1800000000000L;
    private static final byte[] token = random();
    private static final byte[] nonce = random();

    static byte[] random() {
        byte[] value = new byte[32];
        new SecureRandom().nextBytes(value);
        return value;
    }
    static byte[] digest(byte[] bytes) throws Exception {
        return (Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))
                + "\n").getBytes(StandardCharsets.US_ASCII);
    }
    static KeyPair client() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }
    static void field(DataOutputStream out, byte[] value) throws IOException {
        out.writeShort(value.length);
        out.write(value);
    }
    static byte[] proof(KeyPair key, byte[] code) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        if (code != null) {
            out.writeShort(0);
            field(out, code);
        }
        field(out, key.getPublic().getEncoded());
        Signature sig = Signature.getInstance("SHA256withECDSA");
        sig.initSign(key.getPrivate());
        sig.update(nonce);
        field(out, sig.sign());
        return bytes.toByteArray();
    }
    static boolean accepted(Pairing pairing, byte[] message, byte[] challenge) throws Exception {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(message));
        try {
            pairing.authenticate(in, challenge);
            assert in.available() == 0;
            return true;
        } catch (IOException | GeneralSecurityException expected) {
            return false;
        }
    }
    static Pairing start() throws IOException {
        return new Pairing(directory, () -> now);
    }
    public static void main(String[] args) throws Exception {
        KeyPair phone = client(), other = client();
        byte[] a = proof(phone, token), b = proof(other, token);
        Files.write(hash, digest(token));
        Pairing pairing = start();
        switch (args[0]) {
            case "enroll":
                assert accepted(pairing, a, nonce);
                assert !Files.exists(hash);
                assert MessageDigest.isEqual(Files.readAllBytes(pin), digest(phone.getPublic().getEncoded()));
                assert accepted(pairing, proof(phone, null), nonce);
                now += 86400000;
                assert accepted(start(), a, nonce);
                assert accepted(start(), proof(phone, null), nonce);
                assert !accepted(start(), b, nonce);
                Files.write(hash, digest(token)); // Crash after pin publication, before cleanup.
                assert !accepted(start(), b, nonce);
                break;
            case "reject":
                assert !accepted(pairing, a, random()); // Previously signed nonce.
                assert !accepted(pairing, proof(phone, null), nonce);
                assert !accepted(pairing, proof(phone, random()), nonce);
                assert !accepted(pairing, proof(phone, new byte[31]), nonce);
                assert !accepted(pairing, new byte[]{0, 0, -1, -1}, nonce);
                assert !accepted(pairing, new byte[]{2, 1}, nonce);
                byte[] corrupt = a.clone();
                corrupt[corrupt.length-1] ^= 1;
                assert !accepted(pairing, corrupt, nonce);
                assert !Files.exists(pin);
                assert accepted(pairing, b, nonce);
                assert !accepted(pairing, b, random());
                assert !accepted(pairing, a, nonce);
                break;
            case "deadline":
                now -= 1;
                assert !accepted(start(), a, nonce);
                now += 15 * 60000 + 1;
                assert !accepted(pairing, a, nonce);
                assert !accepted(start(), a, nonce);
                assert !Files.exists(pin);
                Files.write(hash, "broken".getBytes(StandardCharsets.US_ASCII));
                try { start(); throw new AssertionError(); } catch (IOException expected) {}
                Files.write(hash, digest(token)); // Explicit local renewal.
                Pairing renewed = start();
                now += 15 * 60000 - 1;
                assert accepted(renewed, a, nonce);
                break;
            case "race":
                CyclicBarrier barrier = new CyclicBarrier(2);
                ExecutorService pool = Executors.newFixedThreadPool(2);
                try {
                    Future<Boolean> one = pool.submit(() -> {barrier.await();return accepted(pairing,a,nonce);});
                    Future<Boolean> two = pool.submit(() -> {barrier.await();return accepted(pairing,b,nonce);});
                    assert one.get() ^ two.get();
                    assert accepted(start(), proof(phone, null), nonce) == one.get();
                    assert accepted(start(), proof(other, null), nonce) == two.get();
                } finally {
                    pool.shutdownNow();
                }
                break;
            default: throw new AssertionError();
        }
    }
}
