package org.u30lan.client;

import com.google.zxing.qrcode.decoder.Decoder;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.List;

/** Decode the installer QR with the app's decoder, then use its real enrollment codec. */
public final class ClientProof {
    public static void main(String[] args) throws Exception {
        List<String> rows = Files.readAllLines(Paths.get("pixels"));
        int n = rows.size();
        boolean[][] modules = new boolean[n][n];
        for (int y = 0; y < n; ++y)
            for (int x = 0; x < n; ++x) modules[y][x] = rows.get(y).charAt(x) == '1';
        String code = new Decoder().decode(modules).getText();
        if (!code.equals(Files.readAllLines(Paths.get("code")).get(0))) throw new AssertionError();
        Protocol.Pairing pairing = new Protocol.Pairing(code);
        KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair keys = gen.generateKeyPair();
        try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(Paths.get("proofs")))) {
            for (int i = 0; i < 2; ++i) {
                byte[] nonce = new byte[32];
                new SecureRandom().nextBytes(nonce);
                out.write(nonce);
                pairing.prove(out, nonce, keys);
                pairing.discardToken();
            }
        }
    }
}
