package one.u30.voice;

import java.io.PrintStream;
import java.lang.reflect.Method;

/** MU5358 Android 15. Only change the advanced calling preference on the paired line. */
public final class RestoreVoice {
    private static int defaultVoice() throws Exception {
        return (Integer) Class.forName("android.telephony.SubscriptionManager")
                .getMethod("getDefaultVoiceSubscriptionId").invoke(null);
    }

    public static void main(String[] args) throws Exception {
        try (PrintStream out = new PrintStream("ims.status")) {
            try {
                restore(out);
            } catch (Throwable error) {
                error.printStackTrace(out);
                System.exit(1);
            }
        }
    }

    private static void restore(PrintStream out) throws Exception {
        Class<?> manager = Class.forName("android.os.TelephonyServiceManager");
        Class.forName("android.telephony.TelephonyFrameworkInitializer")
                .getMethod("setTelephonyServiceManager", manager)
                .invoke(null, manager.getConstructor().newInstance());
        int sub = defaultVoice();
        if (sub != LanConfig.read().subscription) throw new IllegalStateException("voice subscription changed");
        Object binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, "phone");
        String type = "com.android.internal.telephony.ITelephony";
        Object phone = Class.forName(type + "$Stub")
                .getMethod("asInterface", Class.forName("android.os.IBinder")).invoke(null, binder);
        Class<?> api = Class.forName(type);
        Method enabled = api.getMethod("isAdvancedCallingSettingEnabled", int.class);
        if (Boolean.TRUE.equals(enabled.invoke(phone, sub))) {
            out.println("already-enabled");
            return;
        }
        if (defaultVoice() != sub || LanConfig.read().subscription != sub) throw new IllegalStateException("voice subscription changed");
        api.getMethod("setAdvancedCallingSettingEnabled", int.class, boolean.class)
                .invoke(phone, sub, true);
        if (!Boolean.TRUE.equals(enabled.invoke(phone, sub))) throw new IllegalStateException("still off");
        out.println("enabled");
    }
}
