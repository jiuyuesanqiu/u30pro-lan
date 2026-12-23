package one.u30.lan.sender;

import android.app.Activity;
import android.content.*;

public final class Result extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent result) {
        String id = result.getStringExtra("id");
        int part = result.getIntExtra("part",-1), n = result.getIntExtra("count",0);
        SharedPreferences ledger = c.getSharedPreferences("operations", Context.MODE_PRIVATE);
        if (id == null || part < 0 || part >= n || n > 10 || !"unknown".equals(ledger.getString(id,null))) return;
        SharedPreferences.Editor edit = ledger.edit();
        int mask = ledger.getInt(id + ".parts",0) | (1 << part);
        if (getResultCode() != Activity.RESULT_OK) {
            edit.putString(id, n == 1 ? "failed" : "partial").remove(id + ".parts");
        } else if (mask == (1 << n)-1) {
            edit.putString(id, "sent").remove(id + ".parts");
        } else edit.putInt(id + ".parts",mask);
        edit.commit();
    }
}
