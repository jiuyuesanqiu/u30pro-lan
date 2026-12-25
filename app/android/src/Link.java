package org.u30lan.client;

import android.content.Context;
import android.net.*;
import android.os.*;
import android.security.keystore.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.*;
import java.security.spec.ECGenParameterSpec;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;

/** A Link owns exactly one TLS socket. Queued actions never cross a reconnect. */
final class Link extends Thread {
    interface Events {
        void state(Link link, String event);
        void page(Link link, boolean calls, String json);
        void serviceReply(Link link, Protocol.ServiceReply reply);
        void lost(Link link, String reason);
    }
    private static final String HOST = "192.168.0.1";
    private static final String ALIAS = "u30lan.client";
    private final Context context;
    private final Protocol.Pairing pairing;
    private final Events events;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService commands = Executors.newSingleThreadExecutor();
    private volatile Socket socket;
    private volatile boolean closed;
    private DataOutputStream out;
    volatile Duplex audio;
    private final long[] sync = new long[2];
    final long[] cursors;

    Link(Context context, Protocol.Pairing pairing, Events events, long[] cursors) {
        this.context = context.getApplicationContext();
        this.pairing = pairing;
        this.events = events;
        this.cursors = cursors.clone();
    }

    static synchronized KeyPair key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) {
            return new KeyPair(store.getCertificate(ALIAS).getPublicKey(), (PrivateKey)store.getKey(ALIAS, null));
        }
        KeyPairGenerator gen = KeyPairGenerator.getInstance("EC", "AndroidKeyStore");
        gen.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256).build());
        return gen.generateKeyPair();
    }

    static String fingerprint() throws Exception {
        return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256")
            .digest(key().getPublic().getEncoded()));
    }

    // A hotspot can have no Internet capability, and cellular can still be the default.
    private Socket wifi() throws IOException {
        ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
        for (Network net : cm.getAllNetworks()) {
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))
                return net.getSocketFactory().createSocket();
        }
        throw new UnknownHostException();
    }

    private SSLSocket tls(Socket transport) throws Exception {
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(null, new TrustManager[]{ new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            public void checkClientTrusted(X509Certificate[] chain, String auth) throws CertificateException {
                throw new CertificateException();
            }
            public void checkServerTrusted(X509Certificate[] chain, String auth) throws CertificateException {
                try {
                    if (chain == null || chain.length == 0 || !MessageDigest.isEqual(pairing.cert,
                            MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded())))
                        throw new CertificateException("pin");
                } catch (NoSuchAlgorithmException e) { throw new CertificateException(e); }
            }
        }}, null);
        SSLSocket s = (SSLSocket) tls.getSocketFactory().createSocket(transport, HOST, 29482, true);
        s.setSoTimeout(6200);
        s.startHandshake();
        return s;
    }

    @Override public void run() {
        String reason = "无法使用本机密钥，请检查系统安全设置";
        try {
            KeyPair pair = key();
            reason = "请先连接 U30 Pro 热点";
            try (Socket transport = wifi()) {
                socket = transport;
                if (closed) return;
                reason = "无法连接，请检查热点和网关服务";
                transport.setTcpNoDelay(true);
                transport.connect(new InetSocketAddress(HOST, 29482), 3600);
                reason = "网关验证失败，请核对配对码";
                try (SSLSocket s = tls(transport)) {
                    if (closed) return;
                    reason = "配对失败，请核对配对码或本机指纹";
                    DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
                    out = new DataOutputStream(s.getOutputStream());
                    byte[] nonce = new byte[32];
                    in.readFully(nonce);
                    pairing.prove(out, nonce, pair);
                    boolean authenticated = false;
                    while (!closed) {
                        int type = in.readUnsignedShort();
                        byte[] data = Protocol.read(in, type);
                        if (type == 0) {
                            Duplex d = audio;
                            if (d != null) d.play(data);
                        } else if (type == Protocol.USSD) {
                            if (!authenticated) throw new IOException();
                            String raw = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data)).toString();
                            org.json.JSONObject json = new org.json.JSONObject(raw);
                            Protocol.ServiceReply reply = new Protocol.ServiceReply(
                                json.get("id"), json.get("status"), json.get("body"));
                            main.post(() -> events.serviceReply(this, reply));
                        } else if (type == Protocol.SMS || type == Protocol.CALLS) {
                            if (!authenticated) throw new IOException();
                            main.post(() -> events.page(this, type == Protocol.CALLS, new String(data, StandardCharsets.UTF_8)));
                        } else {
                            String msg = new String(data, StandardCharsets.US_ASCII);
                            if ("ping".equals(msg)) { send("pong"); continue; }
                            if (!authenticated) {
                                if (!msg.matches("idle|ring|nosim|busy")) throw new IOException();
                                authenticated = true;
                                pairing.discardToken();
                                reason = "连接已断开，请检查热点";
                                send("sim?");
                            }
                            main.post(() -> events.state(this, msg));
                        }
                    }
                }
            }
        } catch (Exception failed) {
            String error = reason;
            main.post(() -> events.lost(this, error));
        } finally { closeLink(); }
    }

    void closeLink() {
        closed = true;
        commands.shutdownNow();
        Socket s = socket;
        if (s != null) {
            socket = null;
            new Thread(() -> { try { s.close(); } catch (IOException ignored) {} }).start();
        }
    }
    // Re-check ownership under the writer lock: a late audio thread must not write into a new call.
    synchronized void writeAudio(Duplex source, byte[] packet) throws IOException {
        if (source == audio) write(packet);
    }
    private synchronized void write(byte[] packet) throws IOException {
        if (closed) throw new IOException();
        out.write(packet);
    }
    void enqueue(byte[] packet) {
        try { commands.execute(() -> {
            try { write(packet); } catch (IOException e) { closeLink(); }
        }); } catch (RejectedExecutionException ignored) { /* already disconnected */ }
    }
    void send(String control) {
        byte[] data = control.getBytes(StandardCharsets.US_ASCII);
        byte[] packet = new byte[data.length+2];
        packet[1] = (byte)data.length;
        System.arraycopy(data,0,packet,2,data.length);
        enqueue(packet);
    }
    void sync(int i, boolean force) {
        long now = SystemClock.elapsedRealtime();
        if (force || now >= sync[i]) {
            send((i == 0 ? "history:" : "calls:") + cursors[i]);
            sync[i] = now + (i == 0 ? 5000 : 16000);
        }
    }
}
