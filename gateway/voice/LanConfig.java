package one.u30.voice;

import java.io.*;
import java.util.Properties;

/** Explicit configuration; do not guess a SIM or fall back to another line. */
final class LanConfig {
    final int subscription;
    final String operator;
    private LanConfig(int subscription, String operator) {
        this.subscription = subscription;
        this.operator = operator;
    }
    static LanConfig read() throws Exception {
        Properties p = new Properties();
        try (InputStream in = new FileInputStream("gateway.properties")) { p.load(in); }
        int subscription = Integer.parseInt(p.getProperty("subscriptionId", ""));
        String operator = p.getProperty("operator", "");
        if (subscription < 0 || !operator.matches("[0-9]{5,6}"))
            throw new IOException("Configure subscriptionId and operator before starting");
        return new LanConfig(subscription, operator);
    }
}
