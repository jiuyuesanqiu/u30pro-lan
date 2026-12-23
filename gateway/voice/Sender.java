package one.u30.voice;
import android.net.*;
import java.io.*;
import java.nio.file.*;
import java.util.UUID;
import java.util.concurrent.*;

final class Sender {
    static String submit(LanConfig config, String id, String peer, String body, boolean probe) throws Exception {
        String result = request(config,id, peer, body, probe);
        if (!result.equals("pending")) return result;
        for (int i=0; i<7; i++) {
            Thread.sleep(i==0 ? 750 : 1600);
            result = request(config,id, "", "", true);
            if (!result.equals("unknown")) return result;
        }
        return "unknown";
    }

    private static String request(LanConfig config, String id, String peer, String body, boolean probe) throws Exception {
        int expected = Integer.parseInt(new String(Files.readAllBytes(Paths.get("sender.uid")), "US-ASCII").trim());
        if (expected < 10000) throw new IOException();
        String channel = "u30lan-" + UUID.randomUUID();
        try (LocalServerSocket listener = new LocalServerSocket(channel)) {
            Process p = new ProcessBuilder("/system/bin/timeout", "32", "/system/bin/am",
                "broadcast","--user","0","--include-stopped-packages","-n","one.u30.lan.sender/.Dispatch",
                "--es","channel",channel).redirectErrorStream(true).start();
            FutureTask<LocalSocket> wait = new FutureTask<>(listener::accept);
            Thread accept = new Thread(wait);
            accept.setDaemon(true);
            accept.start();
            try (LocalSocket socket = wait.get(6, TimeUnit.SECONDS)) {
                if (socket.getPeerCredentials().getUid() != expected) throw new IOException();
                socket.setSoTimeout(25000);
                DataOutputStream out = new DataOutputStream(socket.getOutputStream());
                out.writeUTF(id); out.writeUTF(peer); out.writeUTF(body); out.writeBoolean(probe); out.writeInt(config.subscription); out.writeUTF(config.operator);
                out.flush();
                return new DataInputStream(socket.getInputStream()).readUTF();
            } finally { p.getInputStream().close(); }
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1) System.out.println(submit(LanConfig.read(), args[0],"","",true));
        else System.out.println(submit(LanConfig.read(), UUID.randomUUID().toString(),"10001","fixture",true));
    }
}
