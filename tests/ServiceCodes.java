package one.u30.voice;

import java.io.IOException;
import java.nio.file.*;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class ServiceCodes {
    static Ussd request(String code) throws IOException {
        return Ussd.parse("ussd:" + UUID.randomUUID() + ":" + code);
    }
    public static void main(String[] args) throws Exception {
        Path ledger = Paths.get("ussd.ids");
        for (String code : new String[]{"*123#", "#21#", "*#21#", "*123456#"}) assert request(code).valid();
        try { Ussd.parse("ussd:bad:*123#"); throw new AssertionError(); } catch (IOException expected) {}
        AtomicInteger count = new AtomicInteger();
        Ussd.Radio radio = (code, reply) -> {
            count.incrementAndGet();
            assert code.equals("*123#");
            reply.complete(new Ussd.Reply("ok", "余额 20 元"));
            reply.complete(new Ussd.Reply("failed"));
        };
        for (String bad : new String[]{"*", "#", "*1#", "123", "10086#", "**21*10086#", "*1234567#",
                                      "*123##", "*123# ", "*#*#06#*#*", "*１２３#", "*123#;10086"}) {
            assert request(bad).execute(ledger, () -> true, radio, 100).status.equals("invalid");
        }
        Ussd r = request("*123#");
        assert r.execute(ledger, () -> false, radio, 100).status.equals("busy");
        assert count.get() == 0;
        Ussd.Reply result = r.execute(ledger, () -> true, radio, 100);
        assert result.status.equals("ok") && result.body.equals("余额 20 元");
        assert Files.readAllLines(ledger).equals(java.util.Collections.singletonList(r.id));
        assert Ussd.parse("ussd:"+r.id+":*123#").execute(ledger, () -> true, radio, 100).status.equals("timeout");
        assert count.get() == 1;
        AtomicInteger polls = new AtomicInteger();
        assert request("*123#").execute(ledger, () -> polls.incrementAndGet() == 1, radio, 50).status.equals("busy");
        assert count.get() == 1;
        AtomicReference<CompletableFuture<Ussd.Reply>> pending = new AtomicReference<>();
        Ussd.Reply timeout = request("*123#").execute(ledger, () -> true, (code, reply) -> pending.set(reply), 10);
        pending.get().complete(new Ussd.Reply("ok", "late"));
        assert timeout.status.equals("timeout") && timeout.body.isEmpty();
        assert request("*123#").execute(ledger, () -> true, (code, reply) -> {
            throw new SecurityException();
        }, 100).status.equals("unavailable");
        String longText = String.join("", java.util.Collections.nCopies(639, "A")) + "🙂text";
        Ussd.Reply clipped = new Ussd.Reply("ok", longText);
        assert clipped.body.length() == 640 && clipped.body.endsWith("…");
    }
}
