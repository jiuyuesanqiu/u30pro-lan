package one.u30.voice;

/** Validate Android requests with the gateway parser. No radio or network access. */
public final class ServiceInterop {
    public static void check(String request, String id, String code) throws Exception {
        Ussd parsed=Ussd.parse(request);
        assert parsed.valid();
        assert parsed.id.equals(id);
        assert parsed.code.equals(code);
    }
}
