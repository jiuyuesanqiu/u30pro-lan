package one.u30.voice;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.FutureTask;
import java.util.regex.*;

/** Per authenticated session. Only the monitor thread updates this state. */
final class SimNumber {
    static final int ABSENT = -1, UNAVAILABLE = -2;
    private static final String COLUMNS = "_id:sim_id:number:phone_number_source_carrier:phone_number_source_ims";
    private static final Pattern ROW = Pattern.compile(
        "Row: [0-9]+ _id=([0-9]+), sim_id=0, number=([^,]*), phone_number_source_carrier=([^,]*), phone_number_source_ims=([^,]*)");
    interface Source { String read(int subscription) throws Exception; }
    private final Source source;
    SimNumber() { this(SimNumber::read); }
    SimNumber(Source source) { this.source = source; }

    private int current = Integer.MIN_VALUE;
    private FutureTask<String> pending;
    private long next;

    static String parse(String row, int subscription) {
        Matcher m = ROW.matcher(row);
        if (!m.matches() || !m.group(1).equals(Integer.toString(subscription))) return "unknown";
        // Prefer operator provisioning, then SIM, then IMS. Never infer a number from an identifier.
        for (int field : new int[]{3, 2, 4}) {
            String value = m.group(field).replaceAll("[ ()-]", "");
            if (value.matches("[+]?[0-9]{7,15}") && !value.matches("[+]?0+")) return value;
        }
        return "unknown";
    }

    private static String read(int subscription) throws Exception {
        Process p = new ProcessBuilder("/system/bin/timeout", "4", "/system/bin/content", "query",
            "--uri", "content://telephony/siminfo", "--projection", COLUMNS, "--where", "sim_id=0")
            .redirectErrorStream(true).start();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String row = in.readLine();
            if (row == null || in.readLine() != null || p.waitFor() != 0) return "unknown";
            return parse(row, subscription);
        } finally { p.destroy(); }
    }

    // Drop a previous card's in-flight result even if that card is later reinserted.
    String poll(int subscription, long now) {
        boolean changed = current != subscription;
        if (changed) {
            current = subscription;
            pending = null;
            next = now;
        }
        if (subscription < 0) return changed ? (subscription == ABSENT ? "absent" : "unavailable") : null;
        if (pending != null && pending.isDone()) {
            String result;
            try { result = pending.get(); } catch (Exception e) { result = "unknown"; }
            pending = null;
            next = now + ("unknown".equals(result) ? 15000 : 120000);
            return result;
        }
        if (pending == null && now >= next) {
            pending = new FutureTask<>(() -> source.read(subscription));
            new Thread(pending, "sim-number").start();
        }
        return changed ? "unknown" : null;
    }
}
