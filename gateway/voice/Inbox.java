package one.u30.voice;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Read-only snapshot from the Android SMS provider. No message data in argv or logs. */
final class Inbox {
    static final int LIMIT = 24;
    static final int MAX_BYTES = 65536;
    static final Pattern ROW = Pattern.compile(
        "Row: [0-9]+ _id=([0-9]+), date=([0-9]+), hex[(]address[)]=([0-9A-F]*), hex[(]body[)]=([0-9A-F]*), type=([125])");

    static String decode(String hex) throws IOException {
        if ((hex.length() & 1) != 0) throw new IOException();
        byte[] data = new byte[hex.length()/2];
        for (int i=0; i<data.length; i++) {
            data[i] = (byte) Integer.parseInt(hex.substring(i*2, i*2+2), 16);
        }
        return new String(data, StandardCharsets.UTF_8);
    }

    static byte[] page(int subscription, long after, boolean history) throws Exception {
        Process p = new ProcessBuilder("/system/bin/timeout", "4", "/system/bin/content",
                "query", "--uri", history ? "content://sms" : "content://sms/inbox", "--projection", "_id:date:hex(address):hex(body):type",
                "--where", "sub_id=" + subscription + " AND type IN (1,2,5) AND _id>" + after, "--sort", "_id ASC LIMIT " + LIMIT)
                .redirectErrorStream(true).start();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            JSONArray rows = new JSONArray();
            int bytes = 2;
            String line;
            boolean full = false;
            while ((line = reader.readLine()) != null) {
                if (line.equals("No result found.") || full) continue;
                Matcher m = ROW.matcher(line);
                if (!m.matches()) throw new IOException("provider response");
                long id = Long.parseLong(m.group(1));
                if (id <= after) throw new IOException("cursor");
                after = id;
                JSONObject row = new JSONObject().put("id", id).put("at", Long.parseLong(m.group(2)))
                        .put("type", Integer.parseInt(m.group(5))).put("peer", decode(m.group(3))).put("body", decode(m.group(4)));
                int size = row.toString().getBytes(StandardCharsets.UTF_8).length + 1;
                if (bytes + size > MAX_BYTES) {
                    if (rows.length()==0) throw new IOException("oversize");
                    full = true;
                    continue;
                }
                rows.put(row);
                bytes += size;
            }
            if (p.waitFor()!=0) throw new IOException("provider unavailable");
            return rows.toString().getBytes(StandardCharsets.UTF_8);
        } finally { p.destroy(); }
    }
}
