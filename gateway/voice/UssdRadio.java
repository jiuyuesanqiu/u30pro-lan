package one.u30.voice;

import android.os.Handler;
import android.os.HandlerThread;
import android.telephony.TelephonyManager;
import java.util.concurrent.CompletableFuture;

final class UssdRadio implements Ussd.Radio {
    private final TelephonyManager phone;
    private final Handler callbacks;

    UssdRadio(TelephonyManager phone) {
        this.phone = phone;
        // The gateway main thread runs the TLS listener, not a Looper.
        HandlerThread thread = new HandlerThread("ussd-results");
        thread.start();
        callbacks = new Handler(thread.getLooper());
    }

    @Override public void submit(String code, CompletableFuture<Ussd.Reply> result) {
        phone.sendUssdRequest(code, new TelephonyManager.UssdResponseCallback() {
            @Override public void onReceiveUssdResponse(TelephonyManager manager, String request, CharSequence response) {
                if (code.equals(request) && response != null) {
                    result.complete(new Ussd.Reply("ok", response.toString()));
                } else result.complete(new Ussd.Reply("failed"));
            }
            @Override public void onReceiveUssdResponseFailed(TelephonyManager manager, String request, int failure) {
                result.complete(new Ussd.Reply(failure == TelephonyManager.USSD_ERROR_SERVICE_UNAVAIL
                    ? "unavailable" : "failed"));
            }
        }, callbacks);
    }
}
