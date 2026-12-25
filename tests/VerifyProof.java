package one.u30.voice;

import java.io.*;
import java.nio.file.*;

public final class VerifyProof {
    public static void main(String[] args) throws Exception {
        try (DataInputStream in = new DataInputStream(Files.newInputStream(Paths.get("proofs")))) {
            for (int i = 0; i < 2; ++i) {
                byte[] nonce = new byte[32];
                in.readFully(nonce);
                new Pairing(Paths.get(".")).authenticate(in, nonce);
            }
            if (in.read() != -1 || Files.exists(Paths.get("pairing.sha256")) ||
                !Files.exists(Paths.get("iphone.pin"))) throw new AssertionError();
        }
    }
}
