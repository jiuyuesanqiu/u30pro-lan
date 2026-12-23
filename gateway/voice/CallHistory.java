package one.u30.voice;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Restricted to this gateway's own telephony subscription. No contact names or cached labels. */
final class CallHistory {
    static final int LIMIT = 24;
    private static final Pattern ROW = Pattern.compile(
        "Row: [0-9]+ _id=([0-9]+), date=([0-9]+), duration=([0-9]+), type=([123567]), presentation=(-?[0-9]+), last_modified=([0-9]+), number=(.*)");

    static final class Entry {
        final long id, at, seconds, modified;
        final int type;
        final String peer;
        Entry(String line, long after) throws IOException {
            Matcher m = ROW.matcher(line);
            if (!m.matches()) throw new IOException("call provider response");
            id = Long.parseLong(m.group(1));
            at = Long.parseLong(m.group(2));
            seconds = Long.parseLong(m.group(3));
            type = Integer.parseInt(m.group(4));
            modified = Long.parseLong(m.group(6));
            if (id <= after) throw new IOException("call cursor");
            String number = m.group(7).replaceAll("[ ()-]", "");
            peer = "1".equals(m.group(5)) && number.matches("[+]?[0-9]{3,20}") ? number : "";
        }
    }

    static byte[] page(int subscription, long after) throws Exception {
        Process p = new ProcessBuilder("/system/bin/timeout", "4", "/system/bin/content", "query",
            "--uri", "content://call_log/calls?limit=" + LIMIT, "--user", "0",
            "--projection", "_id:date:duration:type:presentation:last_modified:number",
            "--where", "subscription_id=" + subscription + " AND type IN (1,2,3,5,6,7) AND _id>" + after, "--sort", "_id ASC")
            .redirectErrorStream(true).start();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            JSONArray rows = new JSONArray();
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.equals("No result found.")) continue;
                if (rows.length() >= LIMIT) throw new IOException("oversize");
                Entry e = new Entry(line, after);
                after = e.id;
                rows.put(new JSONObject().put("id", e.id).put("at", e.at).put("seconds", e.seconds)
                    .put("type", e.type).put("modified", e.modified).put("peer", e.peer));
            }
            if (p.waitFor() != 0) throw new IOException("call provider unavailable");
            return rows.toString().getBytes(StandardCharsets.UTF_8);
        } finally { p.destroy(); }
    }
}
