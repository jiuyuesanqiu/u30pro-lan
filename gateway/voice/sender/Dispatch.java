package one.u30.lan.sender;

import android.app.PendingIntent;
import android.content.*;
import android.net.*;
import android.telephony.*;
import java.io.*;
import java.util.ArrayList;

public final class Dispatch extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String channel = intent.getStringExtra("channel");
        if (channel == null || !channel.matches("u30lan-[a-f0-9-]{36}")) return;
        PendingResult pending = goAsync();
        new Thread(() -> {
            try (LocalSocket socket = new LocalSocket()) {
                socket.connect(new LocalSocketAddress(channel));
                socket.setSoTimeout(5000);
                if (socket.getPeerCredentials().getUid() != 0) return;
                DataInputStream in = new DataInputStream(socket.getInputStream());
                DataOutputStream out = new DataOutputStream(socket.getOutputStream());
                String id = in.readUTF(), peer = in.readUTF(), text = in.readUTF();
                boolean probe = in.readBoolean();
                int subscription = in.readInt();
                String operator = in.readUTF();
                out.writeUTF(submit(context, id, peer, text, probe, subscription, operator));
                out.flush();
            } catch (Exception ignored) {
                // A lost channel must never trigger another submission.
            } finally { pending.finish(); }
        }).start();
    }

    private static String submit(Context c, String id, String peer, String text, boolean probe, int subscription, String operator) throws Exception {
        if (!id.matches("[a-f0-9-]{36}")) return "invalid";
        SharedPreferences ledger = c.getSharedPreferences("operations", Context.MODE_PRIVATE);
        if (probe && peer.isEmpty()) return ledger.getString(id,"unknown");
        if (!peer.matches("[+]?[0-9]{3,20}") ||
                text.trim().isEmpty() || text.length() > 670) return "invalid";
        if (subscription < 0 || !operator.matches("[0-9]{5,6}") ||
                SubscriptionManager.getDefaultVoiceSubscriptionId() != subscription ||
                SubscriptionManager.getSubscriptionId(0) != subscription ||
                !operator.equals(c.getSystemService(TelephonyManager.class)
                .createForSubscriptionId(subscription).getSimOperator())) return "nosim";
        SmsManager manager = c.getSystemService(SmsManager.class).createForSubscriptionId(subscription);
        if (manager.getSubscriptionId() != subscription) return "nosim";
        ArrayList<String> parts = manager.divideMessage(text);
        if (parts.isEmpty() || parts.size() > 10) return "invalid";
        if (probe) return "ready";
        synchronized (Dispatch.class) {
            if (ledger.contains(id)) return ledger.getString(id, "unknown");
            ArrayList<PendingIntent> callbacks = new ArrayList<>();
            for (int i=0; i<parts.size(); i++) {
                Intent result = new Intent(c, Result.class).setAction(id + "." + i)
                        .putExtra("id",id).putExtra("part",i).putExtra("count",parts.size());
                callbacks.add(PendingIntent.getBroadcast(c, 0, result,
                        PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE));
            }
            // Commit before handing anything to the radio, including across process restarts.
            if (!ledger.edit().putString(id,"unknown").commit()) return "unavailable";
            if (parts.size() == 1) manager.sendTextMessage(peer, null, text, callbacks.get(0), null);
            else manager.sendMultipartTextMessage(peer, null, parts, callbacks, null);
        }
        // Return immediately so Android can dispatch the queued sent callbacks.
        return "pending";
    }
}
