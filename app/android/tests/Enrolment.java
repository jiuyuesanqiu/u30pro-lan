package one.u30.voice;

import java.io.*;
import java.nio.file.Path;

/** Exercise the production gateway parser from the Android codec test. */
public final class Enrolment {
    public static void accept(Path directory, byte[] packet, byte[] nonce) throws Exception {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(packet));
        new Pairing(directory).authenticate(in,nonce);
        assert in.available()==0;
    }
}
