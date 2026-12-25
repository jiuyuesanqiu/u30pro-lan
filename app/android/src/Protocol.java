package org.u30lan.client;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.Base64;
import java.util.UUID;

/** No Android dependencies: the same codec is exercised by the host tests. */
final class Protocol {
    static final int AUDIO = 640, SMS = 65535, CALLS = 65534, USSD = 65533;

    static final class Pairing {
        final byte[] cert;
        private byte[] token;
        Pairing(String code) {
            String[] fields = code.trim().split(":", -1);
            if (fields.length == 1) cert = digest(fields[0]);
            else if (fields.length == 4 && "u30lan".equals(fields[0]) && "1".equals(fields[1])) {
                cert = digest(fields[2]);
                token = digest(fields[3]);
            } else throw new IllegalArgumentException();
        }
        private static byte[] digest(String input) {
            byte[] b = Base64.getDecoder().decode(input);
            if (b.length != 32 || !Base64.getEncoder().encodeToString(b).equals(input))
                throw new IllegalArgumentException();
            return b;
        }
        synchronized void discardToken() {
            if (token != null) java.util.Arrays.fill(token, (byte) 0);
            token = null;
        }
        String certText() { return Base64.getEncoder().encodeToString(cert); }
        synchronized void prove(DataOutputStream out, byte[] nonce, KeyPair pair) throws Exception {
            Signature signature = Signature.getInstance("SHA256withECDSA");
            signature.initSign(pair.getPrivate());
            signature.update(nonce);
            if (token != null) {
                out.writeShort(0);
                field(out, token);
            }
            field(out, pair.getPublic().getEncoded());
            field(out, signature.sign());
            out.flush();
        }
    }

    static void field(DataOutputStream out, byte[] bytes) throws IOException {
        out.writeShort(bytes.length);
        out.write(bytes);
    }

    static String pastedNumber(String text) {
        String n = text.trim();
        // Never transform service strings into ordinary calls, or repair malformed service codes.
        if (!hasSymbols(n)) n = n.replaceAll("[ ()-]","").replaceFirst("^[+]86(?=1[3-9][0-9]{9}$)","");
        return n.matches("[0-9*#]{1,15}") ? n : "";
    }

    static boolean hasSymbols(String n) {
        return n.indexOf('*') >= 0 || n.indexOf('#') >= 0;
    }

    static boolean isServiceCode(String n) {
        return n.matches("(?:[*#]|[*]#)[0-9]{2,6}#");
    }

    static String serviceRequest(UUID id, String code) {
        if (!isServiceCode(code)) throw new IllegalArgumentException();
        return "ussd:" + id + ":" + code;
    }

    static final class ServiceReply {
        final UUID id;
        final String status, body;

        ServiceReply(Object id, Object status, Object body) throws IOException {
            if (!(id instanceof String) || !(status instanceof String) || !(body instanceof String)
                    || !((String)id).matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
                    || !((String)status).matches("ok|busy|invalid|failed|timeout|unavailable"))
                throw new IOException("invalid USSD reply");
            this.id = UUID.fromString((String)id);
            this.status = (String)status;
            this.body = (String)body;
        }
    }

    static boolean canCall(String n) {
        return n.matches("1[3-9][0-9]{9}|10000|10001|10086|10010|0[1-9][0-9]{8,10}|400[0-9]{7}");
    }

    static boolean validSMS(String peer, String body) {
        return peer.matches("[+]?[0-9]{3,20}") && !body.trim().isEmpty() && body.length() <= 670;
    }

    static byte[] post(UUID id, String peer, String body) throws IOException {
        if (!validSMS(peer, body)) throw new IllegalArgumentException();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(buffer);
        field(out, ("post:" + id).getBytes(StandardCharsets.US_ASCII));
        field(out, peer.getBytes(StandardCharsets.UTF_8));
        field(out, body.getBytes(StandardCharsets.UTF_8));
        return buffer.toByteArray();
    }

    static byte[] read(DataInputStream in, int size) throws IOException {
        if (size == USSD) {
            size = in.readInt();
            if (size < 1 || size > 4096) throw new IOException("USSD length");
        } else if (size == SMS || size == CALLS) {
            size = in.readInt();
            if (size < 2 || size > 65536) throw new IOException("page");
        } else if (size == 0) size = AUDIO;
        else if (size > 64) throw new IOException("control");
        byte[] b = new byte[size];
        in.readFully(b);
        return b;
    }
}
