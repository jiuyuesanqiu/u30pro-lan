package one.u30.voice;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import java.util.regex.*;

/** A one-shot operation, independent of telephony call state. Never retry it. */
final class Ussd {
    static final int MAX_REPLY = 4096;
    private static final Pattern REQUEST = Pattern.compile(
        "ussd:([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}):(.*)");
    final String id;
    final String code;

    private Ussd(String id, String code) { this.id = id; this.code = code; }

    static Ussd parse(String message) throws IOException {
        Matcher m = REQUEST.matcher(message);
        if (!m.matches()) throw new IOException("USSD frame");
        return new Ussd(m.group(1), m.group(2));
    }

    boolean valid() { return code.matches("(?:[*#]|[*]#)[0-9]{2,6}#"); }

    static final class Reply {
        final String status, body;
        Reply(String status) { this(status, ""); }
        Reply(String status, String body) {
            this.status = status;
            // Even fully JSON-escaped text and the envelope must fit into one frame.
            int n = Math.min(body.length(), 640);
            if (n > 0 && Character.isHighSurrogate(body.charAt(n-1))) n--;
            this.body = n == body.length() ? body : body.substring(0, n) + "…";
        }
    }

    interface Radio { void submit(String code, CompletableFuture<Reply> result); }

    // The gateway owns a single line. Remember only recent transaction IDs, never
    // the codes or carrier responses. A reconnect cannot resubmit the same request.
    private synchronized static boolean claim(Path file, String id) throws IOException {
        List<String> ids = Files.exists(file) ? Files.readAllLines(file, StandardCharsets.US_ASCII) : new ArrayList<>();
        if (ids.contains(id)) return false;
        ids.add(id);
        Path next = file.resolveSibling("ussd.ids.tmp");
        Files.write(next, ids.subList(Math.max(0, ids.size()-64), ids.size()), StandardCharsets.US_ASCII,
            StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE, StandardOpenOption.SYNC);
        Files.move(next, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        return true;
    }

    Reply execute(Path ledger, BooleanSupplier available, Radio radio, long timeoutMs) {
        if (!valid()) return new Reply("invalid");
        try {
            if (!available.getAsBoolean()) return new Reply("busy");
            if (!claim(ledger, id)) return new Reply("timeout");
            if (!available.getAsBoolean()) return new Reply("busy");
            CompletableFuture<Reply> result = new CompletableFuture<>();
            radio.submit(code, result);
            return result.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return new Reply("timeout");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Reply("timeout");
        } catch (IOException | ExecutionException | RuntimeException e) {
            return new Reply("unavailable");
        }
    }
}
