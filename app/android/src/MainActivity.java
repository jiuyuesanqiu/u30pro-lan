package org.u30lan.client;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.text.SimpleDateFormat;
import org.json.*;

public final class MainActivity extends Screen implements Link.Events {
    private static final String[] TABS = {"通话记录","拨号","短信"};
    private static final String[] ICONS = {"history","dial","sms"};
    private static final int CAMERA = 12, MIC = 13, SCAN = 14;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs() { return getSharedPreferences("pairing", MODE_PRIVATE); }
    private Protocol.Pairing pairing;
    private Link link;
    private boolean foreground, paired, demo, manual, speaker, requesting, micAnswer;
    private Link micLink;
    private String state = "", error = "", sim = "", number = "", dialed = "", thread;
    private int tab=1;
    private Dialog panel;
    private boolean missedOnly, tonePad;
    private UUID serviceId;
    private String serviceMessage;
    private AlertDialog serviceDialog;
    private final Runnable serviceTimeout = () -> finishService("timeout", "");
    private View backspace;
    private TextView digits, duration;
    private EditText recipient, body;
    private String draftPeer = "", draft = "", pending, smsNotice="", noticePeer="";
    private final Map<String,String> drafts = new HashMap<>();
    private LinearLayout conversation;
    private long started;
    private final long[] cursor = new long[2];
    private final List<Row> sms = new ArrayList<>(), calls = new ArrayList<>();
    private final String[] errors = {"",""};
    private final Runnable reconnect = this::connect;
    private final Runnable sendTimeout = () -> finishSMS("unknown");

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        String pin = prefs().getString("pin",null);
        if (pin != null) {
            try { pairing = new Protocol.Pairing(pin); paired = true; }
            catch (IllegalArgumentException invalid) { prefs().edit().remove("pin").apply(); }
        }
        show();
    }
    @Override public void onStart() {
        super.onStart();
        foreground=true;
        if (paired) show();
        connect();
    }
    @Override public void onStop() {
        foreground=false;
        hideServiceResult();
        dismissConfirmation();
        if (inCall()) toast("已离开前台，连接中断，请核对通话状态");
        disconnect();
        super.onStop();
    }
    @Override public void onDestroy() {
        dismissPanel();
        dismissConfirmation();
        handler.removeCallbacksAndMessages(null);
        if (pairing != null) pairing.discardToken();
        super.onDestroy();
    }
    private void connect() {
        if (!foreground || demo || pairing == null || link != null) return;
        handler.removeCallbacks(reconnect);
        link = new Link(this,pairing,this,cursor);
        link.start();
        handler.postDelayed(sync,1200);
    }
    private final Runnable sync = new Runnable() {
        @Override public void run() {
            if (link == null) return;
            if (idle()) { link.sync(0,false); link.sync(1,false); }
            handler.postDelayed(this,1200);
        }
    };
    private void stopAudio() {
        tonePad=false;
        if (link != null && link.audio != null) {
            Duplex old=link.audio;
            link.audio=null;
            old.stop();
        }
        speaker = false;
        started = 0;
        handler.removeCallbacks(clock);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private void disconnect() {
        handler.removeCallbacks(reconnect);
        handler.removeCallbacks(sync);
        stopAudio();
        if (link != null) { link.closeLink(); link=null; }
        if (pending != null) finishSMS("unknown");
        state=""; sim=""; dialed=""; requesting=false; micLink=null;
        if (serviceId!=null) finishService("timeout","");
    }
    @Override public void lost(Link source, String message) {
        if (source != link) return;
        disconnect();
        error = message;
        show();
        handler.postDelayed(reconnect,3500);
    }
    private boolean idle() { return serviceId==null && !requesting && "idle".equals(state) && link != null; }
    private boolean inCall() { return state.matches("dialing|connecting|active|ring"); }
    @Override public void state(Link source,String next) {
        if (source != link) return;
        if (next.startsWith("sim:")) {
            String value = next.substring(4);
            sim = value.matches("[+]?[0-9]{7,15}") ? value : "";
            if (panel!=null && !inCall()) updatePanel();
            return;
        }
        if (next.startsWith("sms:")) {
            String[] parts = next.split(":");
            if (parts.length==3 && parts[1].equals(pending)) finishSMS(parts[2]);
            return;
        }
        if (next.equals("calls-error") || next.equals("inbox-error")) {
            int index = next.equals("calls-error") ? 1 : 0;
            errors[index] = "同步失败，稍后自动重试";
            if (thread==null && tab==(index==1?0:2) && !inCall()) show();
            return;
        }
        if (!next.matches("idle|ring|busy|nosim|dialing|connecting|active|invalid|ended")) return;
        if (!paired) {
            prefs().edit().putString("pin",pairing.certText()).apply();
            paired=true;
            dismissPanel();
        }
        error="";
        if (next.equals("invalid")) {
            if (serviceId!=null) { finishService("legacy",""); return; }
            toast("网关拒绝了此操作，请检查号码与线路");
            requesting=false;
            return;
        }
        if (next.equals("busy") && requesting) {
            lost(source,"线路忙，请稍后再试");
            return;
        }
        state=next;
        requesting=false;
        if (next.equals("active") && source.audio==null) {
            try {
                Duplex current=new Duplex(this,source);
                source.audio=current;
                current.start(() -> handler.post(() -> {
                    if (link == source && source.audio == current) lost(source,"通话音频不可用，已断开");
                }));
                started=SystemClock.elapsedRealtime();
                handler.post(clock);
            } catch (RuntimeException e) { lost(source,"请检查麦克风权限"); return; }
        } else if (!next.equals("active")) {
            stopAudio();
            if (!inCall() || next.equals("ring")) dialed="";
            if (idle()) { source.sync(0,true); source.sync(1,true); }
        }
        show();
    }
    private static final class Row {
        final String peer,body;
        final long at,seconds;
        final int type;
        Row(String peer,String body,long at,long seconds,int type) {
            this.peer=peer; this.body=body; this.at=at; this.seconds=seconds; this.type=type;
        }
    }
    @Override public void page(Link source,boolean isCall,String json) {
        if (source != link) return;
        int i = isCall?1:0;
        List<Row> target = isCall?calls:sms;
        try {
            JSONArray array = new JSONArray(json);
            boolean changed = !errors[i].isEmpty();
            errors[i]="";
            for (int n=0;n<array.length();n++) {
                JSONObject o = array.getJSONObject(n);
                long id = o.getLong("id");
                if (id <= cursor[i]) continue;
                target.add(new Row(o.getString("peer"),o.optString("body"),o.getLong("at"),
                    o.optLong("seconds"),o.getInt("type")));
                if (target.size()>1000) target.remove(0);
                cursor[i]=source.cursors[i]=id;
                changed=true;
            }
            if (array.length()>0 && idle()) source.sync(i,true);
            if (changed && tab==(i==1?0:2) && !inCall()) {
                if (thread!=null) bubbles(); else show();
            }
        } catch (JSONException e) { lost(source,"网关返回的记录格式错误"); }
    }

    private void reset() {
        dismissPanel();
        disconnect();
        if (pairing!=null) pairing.discardToken();
        pairing=null;
        paired=manual=demo=false;
        missedOnly=false;
        tab=1;
        thread=null;
        body=recipient=null;
        number=error=draft=draftPeer=smsNotice=errors[0]=errors[1]="";
        calls.clear(); sms.clear(); drafts.clear(); cursor[0]=cursor[1]=0;
        prefs().edit().remove("pin").apply();
        show();
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        palette();
        show();
    }
    private String statusText() {
        if (demo) return "离线体验";
        if (serviceId!=null) return "正在等待运营商回复";
        if (pairing==null) return "连接 U30 Pro";
        if (state.isEmpty()) return error.isEmpty()?"正在连接":"重连";
        if (state.equals("nosim")) return "请检查 SIM 卡";
        if (state.equals("busy")) return "线路忙";
        return "U30 Pro";
    }
    private void show() {
        if (body!=null) {
            draft=body.getText().toString();
            draftPeer=recipient.getText().toString();
            if (draft.isEmpty()) drafts.remove(draftPeer); else drafts.put(draftPeer,draft);
        }
        body=recipient=null;
        root.removeAllViews();
        backdrop(inCall());
        if (inCall()) { hideServiceResult(); dismissConfirmation(); dismissPanel(); callScreen(); return; }
        showServiceResult();
        if (panel!=null && !manual) updatePanel();
        if (tab==2 && thread!=null) { compose(); return; }
        if (tab==1) keypad();
        else records();
        navigation();
    }
    private void navigation() {
        LinearLayout bar = row();
        android.graphics.drawable.GradientDrawable glass=shape(BAR,38);
        glass.setStroke(1,dark?0x49ffffff:0x18000000);
        bar.setBackground(glass);
        bar.setElevation(dp(7));
        bar.setOutlineAmbientShadowColor(0xbb000000);
        bar.setOutlineSpotShadowColor(0xbb000000);
        pad(bar,6,6);
        for (int i=0;i<3;i++) {
            int index=i, color = tab==i?BLUE:INK;
            LinearLayout item = column();
            pad(item,0,5);
            item.addView(new Symbol(this,ICONS[i],color),fit(26,26));
            space(item,2);
            item.addView(bold(label(TABS[i],11,color)));
            click(item,tab==i?(dark?0xff3a3a3d:0xffefeff1):CLEAR,30,()->go(index));
            item.setSelected(tab==i);
            flex(bar,item);
        }
        LinearLayout.LayoutParams lp=fit(FULL,WRAP);
        lp.setMargins(dp(18),dp(8),dp(18),dp(12));
        root.addView(bar,lp);
    }
    private void go(int i) { hideIM(); tab=i; thread=null; show(); }
    @Override public void onBackPressed() {
        if (tonePad) { tonePad=false; show(); return; }
        if (inCall()) { toast("请先结束通话"); return; }
        if (thread!=null) go(2);
        else if (tab!=1) go(1);
        else if (demo) reset();
        else super.onBackPressed();
    }

    private void dismissPanel() {
        if (panel!=null) panel.dismiss();
        panel=null;
        manual=false;
    }
    private void manage() {
        if (serviceId!=null) { toast("正在等待运营商回复"); return; }
        if (panel==null) {
            hideIM();
            panel=new Dialog(this,android.R.style.Theme_Material_Dialog_NoActionBar);
            Dialog current=panel;
            current.setOnDismissListener(d -> {
                if (panel==current) { panel=null; manual=false; }
            });
            current.setCanceledOnTouchOutside(true);
            Window window=current.getWindow();
            window.setGravity(Gravity.BOTTOM);
            window.setDimAmount(.29f);
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.setWindowAnimations(android.R.style.Animation_InputMethod);
            current.show();
        }
        updatePanel();
    }
    private void updatePanel() {
        if (panel==null) return;
        ScrollView viewport = new ScrollView(this);
        LinearLayout box=column();
        viewport.addView(box);
        panel.setContentView(viewport);
        panel.getWindow().setLayout(Math.min(dp(540),getResources().getDisplayMetrics().widthPixels), WRAP);
        android.graphics.drawable.GradientDrawable surface=shape(dark?0xff1c1c1e:BG,0);
        float r=dp(32);
        surface.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});
        box.setBackground(surface);
        box.setPadding(dp(24),dp(18),dp(24),dp(24));
        LinearLayout title=row();
        String heading=demo?"离线体验":paired?"U30 Pro":pairing!=null?"正在配对":manual?"手动配对":"连接 U30 Pro";
        flex(title,bold(left(heading,23,INK)));
        title.addView(actionIcon("close","关闭",GREY,LIGHT,38,this::dismissPanel),fit(38,38));
        box.addView(title,fit(FULL,WRAP)); space(box,18);
        if (demo) {
            box.addView(left("仅显示示例记录，无法拨号或发送短信。",16,GREY),fit(FULL,WRAP));
            space(box,20);
            box.addView(button("退出体验",WHITE,BLUE,this::reset),fit(FULL,WRAP));
        } else if (paired) {
            String label=error.isEmpty()?(idle()?"已连接":statusText()):error;
            box.addView(left(sim.isEmpty()?label:label+"   "+sim,16,GREY),fit(FULL,WRAP));
            space(box,18);
            box.addView(button("重新连接",WHITE,BLUE,()-> {
                disconnect(); error=""; dismissPanel(); show(); connect();
            }),fit(FULL,WRAP));
            box.addView(button("复制本机公钥指纹",BLUE,CLEAR,this::copyPin));
            box.addView(button("忘记网关",RED,CLEAR,() -> confirm("忘记网关？",
                "将清除本机保存的网关指纹和临时记录。此操作不会撤销网关端的授权。","忘记",this::reset)));
        } else if (pairing!=null) {
            box.addView(label(error.isEmpty()?"正在验证网关与本机身份":error,16,GREY));
            space(box,20);
            box.addView(new ProgressBar(this),fit(28,28));
            space(box,20);
            box.addView(button("取消配对",BLUE,LIGHT,()-> {
                disconnect();
                pairing.discardToken();
                pairing=null; error=""; manual=false; show();
            }),fit(FULL,WRAP));
        } else if (manual) {
            EditText input = input("配对码或网关证书指纹","",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
            input.setSingleLine();
            box.addView(input,fit(FULL,WRAP));
            space(box,14);
            box.addView(button("配对",WHITE,BLUE,() -> pair(input.getText().toString())),fit(FULL,WRAP));
            space(box,6);
            box.addView(button("复制本机公钥指纹",BLUE,CLEAR,this::copyPin));
        } else {
            box.addView(left("连接 U30 Pro 热点，再扫描电脑上的配对二维码。",16,GREY),fit(FULL,WRAP));
            space(box,24);
            LinearLayout scan = row();
            click(scan,BLUE,28,this::scan);
            scan.addView(new Symbol(this,"scan",WHITE),fit(22,22));
            space(scan,10); scan.addView(bold(label("扫码配对",17,WHITE)));
            box.addView(scan,fit(FULL,52));
            space(box,8);
            box.addView(button("手动输入配对码",BLUE,LIGHT,()->{ manual=true; updatePanel(); }),fit(FULL,52));
            if (thread==null) {
                space(box,8);
                box.addView(button("离线体验",GREY,CLEAR,this::preview));
            }
        }
    }
    private void pair(String code) {
        try {
            pairing = new Protocol.Pairing(code);
            hideIM();
            error=""; manual=false;
            show();
            manage();
            connect();
        } catch (IllegalArgumentException e) { toast("配对码格式不正确，请粘贴完整内容"); }
    }
    private void scan() {
        if (checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.CAMERA},CAMERA);
        else startActivityForResult(new Intent(this,ScannerActivity.class),SCAN);
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request==SCAN && result==RESULT_OK && data!=null && data.hasExtra("pair")) pair(data.getStringExtra("pair"));
    }
    private void copyPin() {
        new Thread(() -> {
            try {
                String pin=Link.fingerprint();
                handler.post(() -> {
                    getSystemService(android.content.ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("U30 LAN",pin));
                    toast("已复制本机公钥指纹");
                });
            } catch (Exception e) { handler.post(()->toast("无法读取本机配对密钥")); }
        }).start();
    }
    private void preview() {
        dismissPanel();
        demo=true;
        long now=System.currentTimeMillis();
        calls.add(new Row("10086","",now-4380000,0,3));
        calls.add(new Row("10010","",now-3420000,32,2));
        calls.add(new Row("10000","",now-1260000,91,1));
        sms.add(new Row("10010","本月通话时长还剩 128 分钟。",now-4560000,0,1));
        sms.add(new Row("10086","查询流量",now-842000,0,2));
        sms.add(new Row("10086","本月套餐流量还剩 18.6 GB。",now-836000,0,1));
        show();
    }
    private void keypad() {
        LinearLayout connection=row();
        int tone=pairing==null && !demo || !error.isEmpty()?BLUE:GREY;
        connection.addView(new Symbol(this,"wifi",tone),fit(18,18));
        space(connection,6);
        connection.addView(bold(label(statusText(),15,tone)));
        click(connection,CLEAR,22,this::manage);
        pad(connection,14,0);
        root.addView(connection,fit(WRAP,48));

        LinearLayout box=scroll(root,12);
        box.setGravity(Gravity.CENTER);
        int w=Math.min(344,getResources().getConfiguration().screenWidthDp-26);
        int h=getResources().getConfiguration().screenHeightDp;
        int size=Math.max(54,Math.min(Math.min((h-295)/6,w/3-13),84));
        digits=label(number,40,INK);
        digits.setMaxLines(1);
        digits.setAutoSizeTextTypeUniformWithConfiguration(16,40,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        digits.setOnLongClickListener(v -> { paste(); return true; });
        box.addView(digits,fit(FULL,Math.min(size,72)));
        space(box,10);

        keyRows(box,w,size,null);
        space(box,Math.min(16,size/6)+6);
        LinearLayout actions=row();
        flex(actions, new Space(this));
        LinearLayout call=column();
        call.addView(actionIcon("phone","拨打",WHITE,GREEN,size,()->call(number)),fit(size,size));
        flex(actions,call);
        LinearLayout erase=column();
        backspace=actionIcon("delete","删除号码",INK,CLEAR,54,()->{
            if (!number.isEmpty()) number=number.substring(0,number.length()-1);
            updateDigits();
        });
        backspace.setOnLongClickListener(v -> { number=""; updateDigits(); return true; });
        erase.addView(backspace,fit(54,54));
        flex(actions,erase);
        box.addView(actions,fit(w,WRAP));
        space(box,24);
        updateDigits();
    }

    // A non-null owner binds the in-call keys to one active audio session.
    private void keyRows(LinearLayout box,int w,int size,Duplex owner) {
        String[] letters={"","ABC","DEF","GHI","JKL","MNO","PQRS","TUV","WXYZ"};
        int color=owner==null?INK:WHITE;
        for (int i=0;i<4;i++) {
            LinearLayout line=row();
            for (int j=0;j<3;j++) {
                int k=i*3+j;
                String digit=String.valueOf(Dtmf.KEYS.charAt(k));
                LinearLayout slot=column(), key=column();
                key.setGravity(Gravity.CENTER);
                if (k==9 || k==11) {
                    key.addView(new Symbol(this,digit,color),fit(size*2/5,size*2/5));
                } else {
                    TextView digitView=label(digit,Math.min(38,size*45/100),color);
                    digitView.setIncludeFontPadding(false);
                    key.addView(digitView);
                    if (k<9) {
                        TextView abc=bold(label(letters[k],11,color));
                        abc.setLetterSpacing(.17f);
                        abc.setIncludeFontPadding(false);
                        key.addView(abc);
                    }
                }
                key.setContentDescription(digit);
                key.setSoundEffectsEnabled(owner==null);
                click(key,owner==null?KEY:0x38ffffff,size/2,()->{
                    if (owner==null) {
                        if (inCall() || number.length()>=15) return;
                        number+=digit;
                        updateDigits();
                    } else {
                        if (!tonePad || !active(owner)) return;
                        if (!owner.tone(digit.charAt(0))) { toast("按键过快，请稍后再试"); return; }
                    }
                    key.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                });
                slot.addView(key,fit(size,size));
                flex(line,slot);
            }
            box.addView(line,fit(w,WRAP));
            if (i<3) space(box,Math.min(16,size/6));
        }
    }
    private void paste() {
        ClipData clip=getSystemService(android.content.ClipboardManager.class).getPrimaryClip();
        if (clip==null || clip.getItemCount()==0) return;
        String n=Protocol.pastedNumber(String.valueOf(clip.getItemAt(0).getText()));
        if (n.isEmpty()) { toast("剪贴板中没有可用号码"); return; }
        number=n;
        updateDigits();
    }
    private void updateDigits() {
        digits.setText(number);
        digits.setContentDescription(number.isEmpty()?"长按粘贴号码":number);
        backspace.setVisibility(number.isEmpty()?View.INVISIBLE:View.VISIBLE);
    }
    private void call(String value) {
        if (demo) { toast("体验模式不会拨打电话"); return; }
        if (!paired || state.isEmpty()) { manage(); return; }
        if (!idle() || pending!=null) { toast("线路暂不可用，请稍后再试"); return; }
        if (Protocol.hasSymbols(value)) {
            if (Protocol.isServiceCode(value)) confirmService(value);
            else toast("仅支持单次服务码。拨分机或使用语音菜单，请在接通后打开键盘");
            return;
        }
        String n=value.replaceFirst("^[+]86(?=1[3-9][0-9]{9}$)","");
        if (!Protocol.canCall(n)) { toast("请输入受支持的大陆手机号、固话或服务号码"); return; }
        Link session=link;
        confirm("拨打 "+n+"？","将使用 U30 Pro 的 SIM 卡，通话时请保持应用在前台。","拨打",()->{
            if (session!=link || !idle() || pending!=null) return;
            dialed=n;
            microphone(false);
        });
    }
    private void confirmService(String code) {
        Link session=link;
        confirm("发送服务码 "+code+"？","通过 U30 Pro 发送到运营商，可能变更业务或产生费用。","发送",()->{
            if (!foreground || session!=link || !idle() || pending!=null) return;
            serviceId=UUID.randomUUID();
            session.send(Protocol.serviceRequest(serviceId,code));
            handler.postDelayed(serviceTimeout,35000);
            number="";
            show();
        });
    }
    @Override public void serviceReply(Link source,Protocol.ServiceReply reply) {
        if (link==source && reply.id.equals(serviceId)) finishService(reply.status,reply.body);
    }
    private void finishService(String status,String text) {
        if (serviceId==null) return;
        serviceId=null;
        handler.removeCallbacks(serviceTimeout);
        switch (status) {
            case "ok": serviceMessage=text.trim().isEmpty()?"运营商未返回内容":text; break;
            case "legacy": serviceMessage="当前网关不支持服务码，请升级 U30 Pro 网关。"; break;
            case "busy": serviceMessage="线路忙，服务码未发送。"; break;
            case "unavailable": serviceMessage="当前线路无法使用服务码。"; break;
            case "invalid": serviceMessage="不支持此服务码。"; break;
            case "failed": serviceMessage="服务码请求失败。"; break;
            default: serviceMessage="暂时无法确认结果，请先向运营商核实，勿重复发送。";
        }
        if (foreground && !inCall()) show();
    }
    private void showServiceResult() {
        if (!foreground || serviceMessage==null || serviceDialog!=null) return;
        serviceDialog=new AlertDialog.Builder(this,dark?android.R.style.Theme_Material_Dialog_Alert:
                android.R.style.Theme_Material_Light_Dialog_Alert)
            .setTitle("服务码结果").setMessage(serviceMessage)
            .setPositiveButton("好",(d,w)->{ serviceMessage=null; serviceDialog=null; })
            .setOnCancelListener(d->{ serviceMessage=null; serviceDialog=null; }).create();
        serviceDialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        serviceDialog.show();
    }
    private void hideServiceResult() {
        // Keep the reply only in memory while an incoming call takes priority.
        if (serviceDialog!=null) serviceDialog.dismiss();
        serviceDialog=null;
    }
    private void microphone(boolean answer) {
        micLink = link; micAnswer=answer;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},MIC);
        } else startCall();
    }
    @Override public void onRequestPermissionsResult(int code,String[] names,int[] results) {
        super.onRequestPermissionsResult(code,names,results);
        boolean granted=results.length>0 && results[0]==PackageManager.PERMISSION_GRANTED;
        if (code==CAMERA) { if (granted) scan(); else toast("相机权限关闭，可改用配对码"); }
        if (code==MIC) { if (granted) startCall(); else { dialed=""; toast("请在系统设置中允许麦克风访问"); } }
    }
    private void startCall() {
        if (micLink!=link || link==null || requesting || !foreground) return;
        if (micAnswer ? !"ring".equals(state) : (!idle() || !Protocol.canCall(dialed))) return;
        requesting=true;
        link.send(micAnswer?"answer":"dial:"+dialed);
    }
    private final Runnable clock = new Runnable() {
        @Override public void run() {
            if (started==0) return;
            if (duration!=null) duration.setText(time((SystemClock.elapsedRealtime()-started)/1000));
            handler.postDelayed(this,1000);
        }
    };
    private String time(long seconds) { return String.format(Locale.ROOT,"%02d:%02d",seconds/60,seconds%60); }
    private boolean active(Duplex owner) {
        return foreground && state.equals("active") && owner!=null && link!=null && owner==link.audio;
    }
    private void hangup() {
        if (link==null || !inCall()) return;
        if (link.audio!=null) stopAudio();
        link.send("end");
    }
    private void callScreen() {
        hideIM();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout box=scroll(root,22);
        box.setGravity(Gravity.CENTER);
        boolean ring=state.equals("ring");
        Duplex d=link.audio;
        boolean expanded=tonePad && active(d);
        if (!expanded) {
            box.addView(label(ring?"来电":state.equals("active")?"通话中":state.equals("dialing")?"正在拨号":"正在接通",18,0xffc9cbd3));
            space(box,10);
        }
        box.addView(bold(label(dialed.isEmpty()||ring?"未知号码":dialed,expanded?24:34,WHITE)));
        duration=label(started==0?"":time((SystemClock.elapsedRealtime()-started)/1000),20,0xffc9cbd3);
        box.addView(duration);
        int h=getResources().getConfiguration().screenHeightDp;
        int w=Math.min(334,getResources().getConfiguration().screenWidthDp-48);
        if (expanded) {
            space(box,24);
            int size=Math.max(48,Math.min(76,Math.min((h-292)/5,w/3-10)));
            keyRows(box,w,size,d);
            space(box,28);
        } else {
            space(box,Math.min(174,h/5));
            if (active(d)) {
                LinearLayout actions=row();
                int size=Math.min(72,w/3-10);
                for(int i=0;i<3;i++) {
                    boolean mic=i==0, keypad=i==1, selected=mic?d.muted:!keypad && speaker;
                    String name=mic?"静音":keypad?"键盘":"免提";
                    LinearLayout slot=column();
                    View key=actionIcon(mic?"mic":keypad?"dial":"speaker",name,selected?0xff252633:WHITE,
                            selected?WHITE:0x38ffffff,size,()->{
                        if (!active(d)) return;
                        if (mic) d.muted=!d.muted;
                        else if (keypad) tonePad=true;
                        else { speaker=!speaker; d.speaker(speaker); }
                        show();
                    });
                    key.setSelected(selected);
                    slot.addView(key,fit(size,size));
                    space(slot,8); slot.addView(label(name,15,WHITE));
                    flex(actions,slot);
                }
                box.addView(actions,fit(w,WRAP)); space(box,54);
            }
        }
        LinearLayout buttons=row();
        LinearLayout end=column();
        end.addView(actionIcon("end",ring?"拒接":"挂断",WHITE,RED,78,this::hangup),fit(78,78));
        if (expanded) {
            flex(buttons,new Space(this));
            flex(buttons,end);
            flex(buttons,button("收起",WHITE,CLEAR,()->{tonePad=false; show();}));
        } else buttons.addView(end);
        if (ring) {
            space(end,10); end.addView(label("拒接",16,WHITE));
            space(buttons,78);
            LinearLayout answer=column();
            answer.addView(actionIcon("phone","接听",WHITE,GREEN,78,()->microphone(true)),fit(78,78));
            space(answer,10); answer.addView(label("接听",16,WHITE));
            buttons.addView(answer);
        }
        box.addView(buttons,fit(expanded?w:WRAP,WRAP));
    }
    private String date(long millis) {
        boolean today=android.text.format.DateUtils.isToday(millis);
        return new SimpleDateFormat(today?"HH:mm":"MM/dd",Locale.ROOT).format(new Date(millis));
    }
    private View avatar(int size) {
        LinearLayout v=row();
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xffbabdc5,0xff888b94});
        bg.setCornerRadius(dp(size));
        v.setBackground(bg);
        v.addView(new Symbol(this,"avatar",WHITE),fit(size*3/4,size*3/4));
        return v;
    }
    private void records() {
        boolean history=tab==0;
        LinearLayout header=row();
        pad(header,20,14);
        TextView title=left(TABS[tab],32,INK);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        flex(header,title);
        if (history) {
            LinearLayout filter=row(); filter.setBackground(shape(LIGHT,22)); pad(filter,3,3);
            for(int i=0;i<2;i++) {
                boolean missed=i==1, selected=missed==missedOnly;
                TextView item=bold(label(missed?"未接":"全部",14,INK));
                click(item,selected?(dark?0xff545458:WHITE):CLEAR,20,()->{missedOnly=missed; show();});
                item.setSelected(selected);
                if (selected) item.setElevation(dp(1));
                filter.addView(item,fit(55,34));
            }
            header.addView(filter);
        } else header.addView(actionIcon("edit","新短信",BLUE,LIGHT,48,()->openThread("")),fit(46,46));
        root.addView(header,fit(FULL,WRAP));
        String err=errors[history?1:0];
        if (!err.isEmpty()) root.addView(label(err,14,RED));
        List<Row> rows=new ArrayList<>();
        Set<String> peers=new HashSet<>();
        List<Row> source=history?calls:sms;
        for (int i=source.size()-1;i>=0;i--) {
            Row row=source.get(i);
            if (history ? !missedOnly || row.type==3 : peers.add(row.peer)) rows.add(row);
        }
        if (rows.isEmpty()) {
            LinearLayout box=column(); box.setGravity(Gravity.CENTER);
            box.addView(label(history?(missedOnly?"暂无未接来电":"暂无通话记录"):"暂无短信",18,GREY));
            if (!demo && (!paired || state.isEmpty())) {
                space(box,8);
                box.addView(button(statusText(),BLUE,CLEAR,this::manage),fit(WRAP,WRAP));
            }
            flex(root,box);
            return;
        }
        ListView list=new ListView(this);
        list.setDivider(null);
        list.setAdapter(new BaseAdapter() {
            public int getCount() { return rows.size(); }
            public Object getItem(int i) { return rows.get(i); }
            public long getItemId(int i) { return i; }
            public View getView(int i,View recycled,ViewGroup parent) {
                Row r=rows.get(i);
                boolean missed=history && r.type==3;
                LinearLayout entry=row();
                entry.setPadding(dp(20),0,0,0);
                entry.addView(avatar(48),fit(48,48)); space(entry,14);
                LinearLayout content=column(), details=row(), words=column(), top=row();
                details.setPadding(0,dp(13),dp(10),dp(13));
                TextView peer=bold(left(r.peer.isEmpty()?"未知号码":r.peer,18,missed?RED:INK));
                peer.setSingleLine();
                flex(top,peer);
                if (!history) {
                    top.addView(label(date(r.at),14,GREY)); space(top,5);
                    top.addView(new Symbol(MainActivity.this,"next",GREY),fit(14,14));
                    space(top,10);
                }
                words.addView(top,fit(FULL,WRAP)); space(words,3);
                String type=r.type==1?"来电":r.type==2?"去电":r.type==3?"未接来电":r.type==5?"已拒接":r.type==6?"已拦截":"其他";
                TextView detail=left(history?type+(r.seconds>0?" · "+time(r.seconds):""):r.body,15,GREY);
                detail.setMaxLines(history?1:2);
                detail.setEllipsize(TextUtils.TruncateAt.END);
                detail.setPadding(0,0,dp(10),0);
                words.addView(detail,fit(FULL,WRAP)); flex(details,words);
                if (history) {
                    details.addView(label(date(r.at),14,GREY)); space(details,6);
                    if (!r.peer.isEmpty()) {
                        View message=actionIcon("sms","发短信给 "+r.peer,BLUE,CLEAR,48,()->openThread(r.peer));
                        message.setFocusable(false);
                        details.addView(message,fit(44,44));
                    }
                }
                content.addView(details,fit(FULL,WRAP));
                View line=new View(MainActivity.this);
                line.setBackgroundColor(LINE);
                content.addView(line,new LinearLayout.LayoutParams(FULL,1));
                flex(entry,content);
                return entry;
            }
        });
        list.setOnItemClickListener((parent,view,i,id)->{
            String peer=rows.get(i).peer;
            if (history && peer.isEmpty()) toast("无法回拨未知号码");
            else if (history) call(peer);
            else openThread(peer);
        });
        flex(root,list);
    }
    private void openThread(String peer) {
        tab=2;
        thread=peer;
        if (!draftPeer.equals(peer)) { draftPeer=peer; draft=drafts.getOrDefault(peer,""); }
        show();
    }
    private void compose() {
        LinearLayout header=row(); pad(header,12,8);
        header.addView(actionIcon("back","返回",BLUE,CLEAR,48,()->go(2)),fit(48,48));
        if (thread.isEmpty()) {
            flex(header,bold(label("新短信",18,INK))); space(header,48);
        } else {
            LinearLayout center=column();
            center.addView(avatar(42),fit(42,42)); space(center,4);
            center.addView(bold(label(thread,14,INK)));
            flex(header,center);
            header.addView(actionIcon("phone","拨打",BLUE,CLEAR,48,()->call(thread)),fit(48,48));
        }
        root.addView(header,fit(FULL,WRAP));
        LinearLayout wrap=column(); pad(wrap,16,4);
        recipient=input("收件人号码",draftPeer,InputType.TYPE_CLASS_PHONE);
        if (thread.isEmpty()) wrap.addView(recipient,fit(FULL,WRAP));
        root.addView(wrap,fit(FULL,WRAP));
        conversation=scroll(root,16);
        bubbles();
        if (noticePeer.equals(thread) && !smsNotice.isEmpty()) root.addView(label(smsNotice,13,GREY));
        LinearLayout composer=row();
        pad(composer,6,5);
        android.graphics.drawable.GradientDrawable border=shape(BG,26);
        border.setStroke(dp(1),LINE);
        composer.setBackground(border);
        body=input("短信",draft,InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        body.setBackground(null); pad(body,10,3); body.setMinHeight(dp(36));
        body.setMaxLines(5);
        body.setFilters(new InputFilter[]{new InputFilter.LengthFilter(670)});
        flex(composer,body); space(composer,8);
        if (pending==null) composer.addView(actionIcon("send","发送",WHITE,BLUE,38,this::submit),fit(38,38));
        else composer.addView(new ProgressBar(this),fit(34,34));
        LinearLayout.LayoutParams params=fit(FULL,WRAP);
        params.setMargins(dp(16),dp(10),dp(16),dp(12));
        root.addView(composer,params);
    }
    private void bubbles() {
        if (conversation==null || thread==null || thread.isEmpty()) return;
        conversation.removeAllViews();
        long previous=0;
        for (Row r:sms) {
            if (!thread.equals(r.peer)) continue;
            LinearLayout line=column();
            boolean received = r.type==1;
            line.setGravity(received?Gravity.START:Gravity.END);
            if (r.at-previous>300000) {
                TextView stamp=label(date(r.at),12,GREY);
                pad(stamp,0,12);
                conversation.addView(stamp);
            }
            previous=r.at;
            TextView bubble=left(r.body,17,received?INK:WHITE);
            bubble.setTextIsSelectable(true);
            bubble.setMaxWidth(Math.min(dp(416),getResources().getDisplayMetrics().widthPixels*4/5));
            pad(bubble,15,10);
            android.graphics.drawable.GradientDrawable bg=shape(received?KEY:BLUE,20);
            float a=dp(20), b=dp(6);
            bg.setCornerRadii(received?new float[]{a,a,a,a,a,a,b,b}:new float[]{a,a,a,a,b,b,a,a});
            bubble.setBackground(bg);
            line.addView(bubble,fit(WRAP,WRAP));
            if (r.type==5) line.addView(label("发送失败",12,RED),fit(WRAP,WRAP));
            space(line,8);
            conversation.addView(line,fit(FULL,WRAP));
        }
        ScrollView sv=(ScrollView)conversation.getParent();
        sv.post(()->sv.fullScroll(View.FOCUS_DOWN));
    }
    private void submit() {
        if (demo) { toast("体验模式不会发送短信"); return; }
        if (pending!=null) { toast("请等待上一次发送结果"); return; }
        if (!paired || state.isEmpty()) { manage(); return; }
        if (!idle()) { toast("线路暂不可用，请稍后再试"); return; }
        String peer=recipient.getText().toString().trim(), text=body.getText().toString();
        if (!Protocol.validSMS(peer,text)) { toast("请检查收件人号码和短信内容"); return; }
        Link session=link;
        confirm("发送给 "+peer+"？","将使用 U30 Pro 的 SIM 卡发送，可能产生短信费用。","发送",()->{
            if (session!=link || !idle() || pending!=null) { toast("连接已变化，短信未发送"); return; }
            try {
                UUID id=UUID.randomUUID();
                byte[] packet=Protocol.post(id,peer,text);
                pending=id.toString();
                noticePeer=peer;
                session.enqueue(packet);
                handler.postDelayed(sendTimeout,35000);
                body.setText("");
                thread=peer;
                recipient.setText(peer);
                smsNotice="";
                show();
            } catch (java.io.IOException e) { toast("短信未提交"); }
        });
    }
    private void finishSMS(String result) {
        handler.removeCallbacks(sendTimeout);
        pending=null;
        switch (result) {
            case "sent": smsNotice="已提交运营商，不代表对方已收到"; break;
            case "failed": smsNotice="发送失败"; break;
            case "busy": case "nosim": case "unavailable": smsNotice="线路不可用，短信未发出"; break;
            case "invalid": smsNotice="请检查号码与内容，最多 10 段"; break;
            case "partial": smsNotice="仅部分发送，请核对记录，勿重复发送"; break;
            default: smsNotice="结果不明，请核对记录，勿重复发送";
        }
        toast(smsNotice);
        if (idle()) link.sync(0,true);
        if (thread!=null && !inCall()) show();
    }
}
