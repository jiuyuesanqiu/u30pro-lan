package org.u30lan.client;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.*;
import one.u30.voice.Enrolment;

public final class ProtocolTest {
    private static byte[] proof(Protocol.Pairing pairing, KeyPair key, byte[] nonce) throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        pairing.prove(new DataOutputStream(buffer), nonce, key);
        return buffer.toByteArray();
    }
    private static String field(DataInputStream in) throws IOException {
        byte[] bytes = new byte[in.readUnsignedShort()];
        in.readFully(bytes);
        return new String(bytes,StandardCharsets.UTF_8);
    }
    private static DataInputStream data(byte[] bytes) {
        return new DataInputStream(new ByteArrayInputStream(bytes));
    }
    private static void serviceCodes() throws Exception {
        UUID id=UUID.randomUUID();
        assert Protocol.pastedNumber(" 100-10 ").equals("10010");
        assert Protocol.pastedNumber("12*3#4").equals("12*3#4");
        assert Protocol.pastedNumber("  *#123# ").equals("*#123#");
        for (String invalid : new String[]{"*#12-3#", "10086,1", "10086p1", "* 123#", "*x10010#", "1234567890123456"})
            assert Protocol.pastedNumber(invalid).isEmpty();
        for (String code : new String[]{"*12#","#12#","*#06#","*123#","*#123456#"}) {
            assert Protocol.hasSymbols(code);
            assert !Protocol.canCall(code);
            assert Protocol.isServiceCode(code);
            assert Protocol.serviceRequest(id,code).equals("ussd:"+id+":"+code);
            one.u30.voice.ServiceInterop.check(Protocol.serviceRequest(id,code),id.toString(),code);
        }
        for (String code : new String[]{"*","#","*1#","**123#","10086#","#1234567#","*123*456#","*##06#","*123#\n"}) {
            assert Protocol.hasSymbols(code);
            assert !Protocol.canCall(code);
            assert !Protocol.isServiceCode(code);
            try { Protocol.serviceRequest(id,code); throw new AssertionError("invalid code accepted"); }
            catch (IllegalArgumentException expected) {}
        }
        assert !Protocol.isServiceCode("10086") && Protocol.canCall("10086");

        byte[] response=("{\"id\":\""+id+"\",\"status\":\"ok\",\"body\":\"已办理\"}").getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream packets=new ByteArrayOutputStream();
        DataOutputStream out=new DataOutputStream(packets);
        out.writeShort(0xfffd); out.writeInt(response.length); out.write(response); out.writeUTF("ping");
        DataInputStream input=data(packets.toByteArray());
        assert Arrays.equals(response,Protocol.read(input,input.readUnsignedShort()));
        assert input.readUTF().equals("ping");
        for (int size : new int[]{-1,0,4097,Integer.MAX_VALUE}) {
            byte[] length=java.nio.ByteBuffer.allocate(4).putInt(size).array();
            try { Protocol.read(data(length),Protocol.USSD); throw new AssertionError("invalid USSD frame size"); }
            catch (IOException expected) { assert !(expected instanceof EOFException); }
        }
        byte[] max=new byte[4100]; max[2]=16;
        assert Protocol.read(data(max),Protocol.USSD).length==4096;
        for (String status : new String[]{"ok","invalid","failed","timeout","unavailable","busy"}) {
            Protocol.ServiceReply reply=new Protocol.ServiceReply(id.toString(),status,"回执");
            assert reply.id.equals(id) && !reply.id.equals(UUID.randomUUID());
            assert reply.status.equals(status) && reply.body.equals("回执");
        }
        for (Object[] fields : new Object[][]{{"bad","ok",""}, {id.toString(),"new",""},
                {id.toString(),null,""}, {id.toString(),"ok",10}}) {
            try { new Protocol.ServiceReply(fields[0],fields[1],fields[2]); throw new AssertionError("invalid result"); }
            catch (IOException expected) {}
        }
        System.out.println("Android USSD: dial string preservation, one-shot format, framing and response validation passed");
    }
    public static void main(String[] args) throws Exception {
        DtmfTest.run();
        serviceCodes();
        Path dir=Paths.get(args[0]);
        KeyPairGenerator keys = KeyPairGenerator.getInstance("EC");
        keys.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair phone=keys.generateKeyPair();
        byte[] nonce=new byte[32], cert=new byte[32], token=new byte[32];
        SecureRandom random=new SecureRandom();
        random.nextBytes(nonce); random.nextBytes(cert); random.nextBytes(token);
        Base64.Encoder b64=Base64.getEncoder();
        String pin=b64.encodeToString(cert);
        String code="u30lan:1:"+pin+":"+b64.encodeToString(token);
        for (String bad : new String[]{"", "bad", code+"!", code+":", code.replace(":1:",":2:"),pin+":",pin.substring(1)}) {
            try { new Protocol.Pairing(bad); throw new AssertionError("invalid pair code"); }
            catch (IllegalArgumentException expected) {}
        }
        Protocol.Pairing pair = new Protocol.Pairing(code);
        assert pair.certText().equals(pin);
        Files.write(dir.resolve("pairing.sha256"), b64.encode(MessageDigest.getInstance("SHA-256").digest(token)));
        Enrolment.accept(dir,proof(pair,phone,nonce),nonce);
        assert Files.isRegularFile(dir.resolve("iphone.pin"));
        assert !Files.exists(dir.resolve("pairing.sha256"));
        random.nextBytes(nonce);
        Enrolment.accept(dir,proof(pair,phone,nonce),nonce);
        try {
            Enrolment.accept(dir,proof(pair,keys.generateKeyPair(),nonce),nonce);
            throw new AssertionError("one-time code must not replace trusted phone");
        } catch (IOException expected) {}
        pair.discardToken();
        byte[] resumed = proof(pair,phone,nonce);
        assert data(resumed).readUnsignedShort()==phone.getPublic().getEncoded().length;
        Enrolment.accept(dir,resumed,nonce);
        Enrolment.accept(dir,proof(new Protocol.Pairing(pin),phone,nonce),nonce);

        UUID id=UUID.randomUUID();
        String body="检查 UTF-8 短信 📱";
        DataInputStream in=data(Protocol.post(id,"10010",body));
        assert field(in).equals("post:"+id);
        assert field(in).equals("10010");
        assert field(in).equals(body);
        assert in.available()==0;
        assert !Protocol.validSMS("10010", "   ");
        assert !Protocol.validSMS("10010", new String(new char[671]).replace('\0','a'));
        assert !Protocol.validSMS("invalid","text");
        assert !Protocol.canCall("110");
        assert Protocol.canCall("10010");
        assert Protocol.read(data(new byte[640]),0).length==640;
        assert Protocol.read(data(new byte[]{0,0,0,2,91,93}), Protocol.CALLS).length==2;
        for (int type : new int[]{65, Protocol.CALLS, Protocol.SMS}) {
            try { Protocol.read(data(new byte[]{0,1,0,1}),type); throw new AssertionError("oversized"); }
            catch (IOException expected) { assert !(expected instanceof EOFException); }
        }
        System.out.println("Android codec: gateway registration, reconnect, SMS, call validation and frame bounds passed");
    }
}
