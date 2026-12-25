package one.u30.voice;

import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

final class Interop {
    public static void main(String[] args) throws Exception {
        Path dir = Paths.get(args[0]);
        try (DataInputStream in = new DataInputStream(Files.newInputStream(dir.resolve("service")))) {
            Ussd request = Ussd.parse(in.readUTF());
            if (!request.valid() || !request.code.equals("*123#") || in.read() != -1) {
                throw new AssertionError("Swift USSD frame");
            }
            System.out.println("Swift to gateway USSD request passed");
        }
        byte[] challenge = new byte[32];
        Arrays.fill(challenge, (byte) 0x21);
        // A lost reply permits a same-key retry. Later reconnects omit the token.
        for (String step : new String[] {"enroll", "enroll", "reconnect"}) {
            try (DataInputStream in = new DataInputStream(Files.newInputStream(dir.resolve(step)))) {
                new Pairing(dir).authenticate(in, challenge);
                if (in.read() != -1) throw new AssertionError("trailing data");
            }
            System.out.println("Swift to gateway " + step + " passed");
        }
    }
}
