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
    private static final String[] TABS = {"拨号","通话记录","短信","设备"};
    private static final String[] ICONS = {"dial","history","sms","wifi"};
    private static final int CAMERA = 12, MIC = 13, SCAN = 14;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs() { return getSharedPreferences("pairing", MODE_PRIVATE); }
    private Protocol.Pairing pairing;
    private Link link;
    private boolean foreground, paired, demo, manual, speaker, requesting, micAnswer;
    private Link micLink;
    private String state = "", error = "", sim = "", number = "", dialed = "", thread;
    private int tab;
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
        if (inCall()) toast("已离开前台，连接中断，请核对通话状态");
        disconnect();
        super.onStop();
    }
    @Override public void onDestroy() {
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
        if (link != null && link.audio != null) {
            link.audio.stop();
            link.audio = null;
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
    }
    @Override public void lost(Link source, String message) {
        if (source != link) return;
        disconnect();
        error = message;
        show();
        handler.postDelayed(reconnect,3500);
    }
    private boolean idle() { return !requesting && "idle".equals(state) && link != null; }
    private boolean inCall() { return state.matches("dialing|connecting|active|ring"); }
    @Override public void state(Link source,String next) {
        if (source != link) return;
        if (next.startsWith("sim:")) {
            String value = next.substring(4);
            sim = value.matches("[+]?[0-9]{7,15}") ? value : "";
            if (tab==3 && !inCall()) show();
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
            if (thread==null && tab==2-index && !inCall()) show();
            return;
        }
        if (!next.matches("idle|ring|busy|nosim|dialing|connecting|active|invalid|ended")) return;
        if (!paired) {
            prefs().edit().putString("pin",pairing.certText()).apply();
            paired=true;
        }
        error="";
        if (next.equals("invalid")) {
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
                source.audio = new Duplex(this,source);
                source.audio.start(() -> handler.post(() -> {
                    if (link == source && source.audio != null) lost(source,"通话音频不可用，已断开");
                }));
                started=SystemClock.elapsedRealtime();
                handler.post(clock);
            } catch (RuntimeException e) { lost(source,"请检查麦克风权限"); return; }
        } else if (!inCall()) {
            stopAudio();
            dialed="";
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
            if (changed && tab==2-i && !inCall()) {
                if (thread!=null) bubbles(); else show();
            }
        } catch (JSONException e) { lost(source,"网关返回的记录格式错误"); }
    }

    private void reset() {
        disconnect();
        if (pairing!=null) pairing.discardToken();
        pairing=null;
        paired=manual=demo=false;
        tab=0;
        thread=null;
        body=recipient=null;
        number=error=draft=draftPeer=smsNotice=errors[0]=errors[1]="";
        calls.clear(); sms.clear(); drafts.clear(); cursor[0]=cursor[1]=0;
        prefs().edit().remove("pin").apply();
        show();
    }
    private String statusText() {
        if (demo) return "离线体验  ·  退出";
        if (state.isEmpty()) return error.isEmpty()?"正在连接":"未连接";
        if (state.equals("nosim")) return "请检查 SIM 卡";
        if (state.equals("busy")) return "线路忙";
        if (state.equals("ended")) return "通话结束";
        return "U30 Pro 已连接";
    }
    private void show() {
        if (body!=null) {
            draft=body.getText().toString();
            draftPeer=recipient.getText().toString();
            if (draft.isEmpty()) drafts.remove(draftPeer); else drafts.put(draftPeer,draft);
        }
        body=recipient=null;
        root.removeAllViews();
        if (!paired && !demo) { onboarding(); return; }
        if (inCall()) { callScreen(); return; }
        if (tab==2 && thread!=null) { compose(); return; }
        LinearLayout header = row();
        pad(header,22,14);
        flex(header,bold(left(TABS[tab],28,INK)));
        TextView status = button(statusText(),TEAL,MINT,() -> { if (demo) reset(); else go(3); });
        status.setTextSize(13); pad(status,12,6); status.setMinHeight(dp(38));
        header.addView(status);
        root.addView(header,fit(FULL,WRAP));
        if (tab==0) keypad();
        else if (tab==3) settings();
        else records();
        root.addView(new View(this),fit(FULL,1));
        LinearLayout bar = row();
        pad(bar,8,5);
        for (int i=0;i<4;i++) {
            int index=i, c = tab==i?TEAL:GREY;
            LinearLayout item = column();
            pad(item,0,6);
            item.addView(new Symbol(this,ICONS[i],c),fit(23,23));
            space(item,4);
            item.addView(label(TABS[i],12,c));
            click(item,WHITE,18,()->go(index));
            item.setSelected(tab==i);
            flex(bar,item);
        }
        root.addView(bar,fit(FULL,WRAP));
    }
    private void go(int i) { hideIM(); tab=i; thread=null; show(); }
    @Override public void onBackPressed() {
        if (inCall()) { toast("请先结束通话"); return; }
        if (thread!=null) go(2);
        else if (tab!=0) go(0);
        else if (demo || !paired && (manual || pairing!=null)) reset();
        else super.onBackPressed();
    }
    private void instruction(LinearLayout parent,String icon,String text) {
        LinearLayout line=row();
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.addView(new Symbol(this,icon,TEAL),fit(23,23));
        space(line,14);
        line.addView(left(text,16,INK));
        parent.addView(line,fit(FULL,WRAP));
    }
    private void onboarding() {
        LinearLayout wrap = scroll(root,28);
        wrap.setGravity(Gravity.CENTER);
        space(wrap,24);
        LinearLayout icon = row();
        icon.setBackground(new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xff29a098,TEAL}));
        ((android.graphics.drawable.GradientDrawable)icon.getBackground()).setCornerRadius(dp(48));
        icon.addView(new Symbol(this,"logo",WHITE),fit(46,46));
        LinearLayout halo=row(), outer=row();
        halo.setBackground(shape(0xffdaeeeb,76));
        outer.setBackground(shape(0xffedf7f5,100));
        halo.addView(icon,fit(92,92));
        outer.addView(halo,fit(134,134));
        wrap.addView(outer,fit(176,176));
        space(wrap,26);
        wrap.addView(bold(label(pairing==null?"连接 U30 Pro":"正在配对",30,INK)));
        space(wrap,10);
        if (pairing!=null) {
            wrap.addView(label(error.isEmpty()?"正在验证网关与本机身份":error,16,GREY));
            space(wrap,24);
            wrap.addView(new ProgressBar(this),fit(32,32));
            space(wrap,24);
            wrap.addView(button("取消配对",TEAL,LIGHT,this::reset),fit(FULL,WRAP));
        } else if (manual) {
            wrap.addView(label("输入配对码或网关证书指纹",16,GREY));
            space(wrap,22);
            EditText input = input("粘贴配对码","",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
            input.setSingleLine();
            wrap.addView(input,fit(FULL,WRAP));
            space(wrap,14);
            wrap.addView(button("配对",WHITE,TEAL,() -> pair(input.getText().toString())),fit(FULL,WRAP));
            wrap.addView(button("复制本机公钥指纹",TEAL,WHITE,this::copyPin));
            wrap.addView(button("返回",GREY,WHITE,this::reset));
        } else {
            wrap.addView(label("用设备里的 SIM 卡打电话、收发短信",16,GREY));
            space(wrap,58);
            LinearLayout steps = column();
            instruction(steps,"wifi","连接 U30 Pro 的 Wi-Fi 热点");
            space(steps,18);
            instruction(steps,"qr","扫描电脑上生成的配对二维码");
            wrap.addView(steps,fit(262,WRAP));
            space(wrap,34);
            LinearLayout scan = row();
            click(scan,TEAL,18,this::scan);
            scan.addView(new Symbol(this,"scan",WHITE),fit(22,22));
            space(scan,10);
            scan.addView(bold(label("扫码配对",17,WHITE)));
            wrap.addView(scan,fit(FULL,56));
            space(wrap,12);
            wrap.addView(button("手动输入配对码",TEAL,WHITE,()->{ manual=true; show(); }),fit(FULL,56));
            space(wrap,52);
            wrap.addView(button("体验界面",GREY,WHITE,this::preview));
        }
        space(wrap,24);
    }
    private void pair(String code) {
        try {
            pairing = new Protocol.Pairing(code);
            hideIM();
            error="";
            show();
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
        demo=true; tab=0;
        long now=System.currentTimeMillis();
        calls.add(new Row("10086","",now-4380000,0,3));
        calls.add(new Row("10010","",now-3420000,32,2));
        calls.add(new Row("10000","",now-1260000,91,1));
        sms.add(new Row("10010","本月通话时长还剩 128 分钟。",now-4560000,0,1));
        sms.add(new Row("10086","查询流量",now-842000,0,2));
        sms.add(new Row("10086","本月套餐流量还剩 18.6 GB。",now-836000,0,1));
        show();
    }
    private void settings() {
        LinearLayout box = scroll(root,22);
        space(box,20);
        LinearLayout card=column();
        card.setBackground(shape(LIGHT,24)); pad(card,22,28);
        card.addView(new Symbol(this,"wifi",TEAL),fit(46,46));
        space(card,10);
        card.addView(bold(label("U30 Pro",23,INK)));
        space(card,6);
        card.addView(label(demo?"示例记录，无法拨号或发送短信":error.isEmpty()?statusText():error,15,GREY));
        if (!sim.isEmpty()) { space(card,8); card.addView(label(sim,18,INK)); }
        box.addView(card,fit(FULL,WRAP));
        space(box,20);
        if (demo) return;
        box.addView(left("通话时请保持应用在前台。更换手机前，需在网关上重新授权。",15,GREY),fit(FULL,WRAP));
        space(box,26);
        box.addView(button("重新连接",WHITE,TEAL,() -> {
            disconnect(); error=""; show(); connect();
        }),fit(FULL,WRAP));
        space(box,12);
        box.addView(button("复制本机公钥指纹",TEAL,MINT,this::copyPin),fit(FULL,WRAP));
        space(box,16);
        box.addView(button("忘记网关",RED,WHITE,() -> confirm("忘记网关？",
            "将清除本机保存的网关指纹和临时记录。此操作不会撤销网关端的授权。","忘记",this::reset)));
    }
    private void keypad() {
        LinearLayout box=scroll(root,16);
        box.setGravity(Gravity.CENTER);
        int w=Math.min(360,(int)(getResources().getDisplayMetrics().widthPixels/getResources().getDisplayMetrics().density)-36);
        int h=(int)(getResources().getDisplayMetrics().heightPixels/getResources().getDisplayMetrics().density);
        int size=Math.max(51,Math.min(Math.min((h-300)/6,w/3-10),80));
        digits = label("",20,GREY);
        digits.setMaxLines(1);
        updateDigits();
        box.addView(digits,fit(FULL,70));
        space(box,16);
        String[] letters = {"", "ABC","DEF","GHI","JKL","MNO","PQRS","TUV","WXYZ","","",""};
        for (int i=0;i<4;i++) {
            LinearLayout line=row();
            for (int j=0;j<3;j++) {
                int k=i*3+j;
                LinearLayout slot=column(), key=column();
                if (k==9 || k==11) {
                    boolean paste=k==9;
                    View icon=actionIcon(paste?"paste":"delete",paste?"粘贴号码":"删除号码",paste?TEAL:GREY,WHITE,54,() -> {
                        if (paste) {
                            ClipData clip=getSystemService(android.content.ClipboardManager.class).getPrimaryClip();
                            if (clip==null || clip.getItemCount()==0) return;
                            String n=String.valueOf(clip.getItemAt(0).getText()).replaceAll("[ ()-]","")
                                .replaceFirst("^[+]86(?=1[3-9][0-9]{9}$)","");
                            if (!n.matches("[0-9]{1,15}")) { toast("剪贴板中没有可用号码"); return; }
                            number=n;
                        } else if (!number.isEmpty()) number=number.substring(0,number.length()-1);
                        updateDigits();
                    });
                    if (!paste) icon.setOnLongClickListener(v -> {number=""; updateDigits(); return true;});
                    slot.addView(icon,fit(54,54)); flex(line,slot);
                    continue;
                }
                String digit=k==10?"0":Integer.toString(k+1);
                key.setGravity(Gravity.CENTER);
                TextView digitView=label(digit,Math.min(32,size/2),INK);
                digitView.setIncludeFontPadding(false);
                key.addView(digitView);
                if (k<9) {
                    TextView abc=bold(label(letters[k],10,GREY));
                    abc.setLetterSpacing(.16f);
                    abc.setIncludeFontPadding(false);
                    key.addView(abc);
                }
                key.setContentDescription(digit);
                click(key,LIGHT,size/2,()->{
                    if (number.length()<15) { number+=digit; updateDigits(); }
                });
                slot.addView(key,fit(size,size)); flex(line,slot);
            }
            box.addView(line,fit(w,WRAP)); space(box,Math.min(16,size/5));
        }
        box.addView(actionIcon("phone","拨打",WHITE,TEAL,size,()->call(number)),fit(size,size));
        space(box,10);
        if (!error.isEmpty()) box.addView(label(error,14,GREY));
    }
    private void updateDigits() {
        digits.setText(number.isEmpty()?"输入号码":number);
        digits.setTextColor(number.isEmpty()?GREY:INK);
        digits.setTextSize(number.isEmpty()?20:number.length()>12?26:34);
        digits.setAutoSizeTextTypeUniformWithConfiguration(15,number.isEmpty()?20:36,1,android.util.TypedValue.COMPLEX_UNIT_SP);
    }
    private void call(String value) {
        if (demo) { toast("体验模式不会拨打电话"); return; }
        if (!idle() || pending!=null) { toast("请等待线路空闲，或在设备页检查连接"); return; }
        String n=value.replaceFirst("^[+]86(?=1[3-9][0-9]{9}$)","");
        if (!Protocol.canCall(n)) { toast("请输入受支持的大陆手机号、固话或服务号码"); return; }
        Link session=link;
        confirm("拨打 "+n+"？","将使用 U30 Pro 的 SIM 卡，通话时请保持应用在前台。","拨打",()->{
            if (session!=link || !idle()) return;
            dialed=n;
            microphone(false);
        });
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
    private void callScreen() {
        hideIM();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout box=scroll(root,22);
        box.setGravity(Gravity.CENTER);
        boolean ring=state.equals("ring");
        box.addView(label(ring?"来电":state.equals("active")?"通话中":state.equals("dialing")?"正在拨号":"正在接通",18,TEAL));
        space(box,18);
        box.addView(bold(label(dialed.isEmpty()||ring?"U30 Pro":dialed,32,INK)));
        duration=label(started==0?"":time((SystemClock.elapsedRealtime()-started)/1000),20,GREY);
        box.addView(duration);
        space(box,64);
        Duplex d=link.audio;
        if (d!=null) {
            LinearLayout actions=row();
            flex(actions,button(d.muted?"取消静音":"静音",TEAL,d.muted?MINT:LIGHT,()->{ d.muted=!d.muted; show(); }));
            space(actions,12);
            flex(actions,button(speaker?"关闭免提":"免提",TEAL,speaker?MINT:LIGHT,()->{speaker=!speaker; d.speaker(speaker); show();}));
            box.addView(actions,fit(FULL,WRAP)); space(box,30);
        }
        LinearLayout buttons=row();
        buttons.addView(actionIcon("end",ring?"拒接":"挂断",WHITE,RED,72,()->link.send("end")),fit(72,72));
        if (ring) {
            space(buttons,60);
            buttons.addView(actionIcon("phone","接听",WHITE,TEAL,72,()->microphone(true)),fit(72,72));
        }
        box.addView(buttons);
    }
    private String date(long millis) {
        return new SimpleDateFormat("MM/dd  HH:mm",Locale.ROOT).format(new Date(millis));
    }
    private void records() {
        boolean history=tab==1;
        String err=errors[history?1:0];
        if (!err.isEmpty()) root.addView(label(err,14,RED));
        if (!history) {
            LinearLayout line=row();
            pad(line,20,6);
            line.addView(button("＋  新短信",TEAL,LIGHT,()->openThread("")),fit(FULL,WRAP));
            root.addView(line,fit(FULL,WRAP));
        }
        List<Row> rows=new ArrayList<>();
        Set<String> peers=new HashSet<>();
        List<Row> source=history?calls:sms;
        for (int i=source.size()-1;i>=0;i--) {
            Row row=source.get(i);
            if (history || peers.add(row.peer)) rows.add(row);
        }
        if (rows.isEmpty()) {
            LinearLayout box=column(); box.setGravity(Gravity.CENTER);
            box.addView(new Symbol(this,history?"history":"sms",GREY),fit(40,40));
            space(box,14);
            box.addView(label(history?"暂无通话记录":"暂无短信",17,GREY));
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
                LinearLayout entry=row(); pad(entry,22,14);
                LinearLayout circle=row();
                circle.setBackground(shape(missed?0xffffe8e8:MINT,24));
                circle.addView(new Symbol(MainActivity.this,history?"phone":"sms",missed?RED:TEAL),fit(20,20));
                entry.addView(circle,fit(46,46));
                space(entry,14);
                LinearLayout words=column(), top=row();
                TextView peer=bold(left(r.peer.isEmpty()?"未知号码":r.peer,17,missed?RED:INK));
                peer.setSingleLine();
                flex(top,peer);
                top.addView(label(date(r.at),12,GREY));
                words.addView(top,fit(FULL,WRAP));
                space(words,4);
                String type=r.type==1?"来电":r.type==2?"去电":r.type==3?"未接":r.type==5?"已拒接":r.type==6?"已拦截":"其他";
                TextView detail=left(history?type+(r.seconds>0?"  ·  "+time(r.seconds):""):r.body,14,GREY);
                detail.setSingleLine();
                detail.setEllipsize(TextUtils.TruncateAt.END);
                words.addView(detail,fit(FULL,WRAP));
                flex(entry,words);
                return entry;
            }
        });
        list.setOnItemClickListener((parent,view,i,id)->{
            String peer=rows.get(i).peer;
            if (history) call(peer);
            else openThread(peer);
        });
        flex(root,list);
    }
    private void openThread(String peer) {
        thread=peer;
        if (!draftPeer.equals(peer)) { draftPeer=peer; draft=drafts.getOrDefault(peer,""); }
        show();
    }
    private void compose() {
        LinearLayout header=row(); pad(header,12,5);
        header.addView(button("‹ 返回",TEAL,WHITE,()->go(2)));
        flex(header,bold(label(thread.isEmpty()?"新短信":thread,18,INK)));
        if (thread.isEmpty()) space(header,72);
        else header.addView(actionIcon("phone","拨打",TEAL,WHITE,48,()->call(thread)),fit(48,48));
        root.addView(header,fit(FULL,WRAP));
        LinearLayout wrap=column(); pad(wrap,16,4);
        recipient=input("收件人号码",draftPeer,InputType.TYPE_CLASS_PHONE);
        if (thread.isEmpty()) wrap.addView(recipient,fit(FULL,WRAP));
        root.addView(wrap,fit(FULL,WRAP));
        conversation=scroll(root,16);
        bubbles();
        if (noticePeer.equals(thread) && !smsNotice.isEmpty()) root.addView(label(smsNotice,13,GREY));
        LinearLayout composer=row(); pad(composer,14,10);
        body=input("短信内容",draft,InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        body.setMaxLines(5);
        body.setFilters(new InputFilter[]{new InputFilter.LengthFilter(670)});
        flex(composer,body); space(composer,8);
        TextView sendButton=button(pending==null?"发送":"提交中",WHITE,TEAL,this::submit);
        composer.addView(sendButton);
        root.addView(composer,fit(FULL,WRAP));
    }
    private void bubbles() {
        if (conversation==null || thread==null || thread.isEmpty()) return;
        conversation.removeAllViews();
        for (Row r:sms) {
            if (!thread.equals(r.peer)) continue;
            LinearLayout line=column();
            boolean received = r.type==1;
            line.setGravity(received?Gravity.START:Gravity.END);
            String stamp=date(r.at)+(r.type==5?"  发送失败":"");
            line.addView(label(stamp,12,r.type==5?RED:GREY),fit(WRAP,WRAP));
            space(line,5);
            TextView bubble=left(r.body,16,received?INK:WHITE);
            bubble.setTextIsSelectable(true);
            bubble.setMaxWidth(Math.min(dp(416),getResources().getDisplayMetrics().widthPixels*4/5));
            pad(bubble,16,11);
            bubble.setBackground(shape(received?LIGHT:TEAL,18));
            line.addView(bubble,fit(WRAP,WRAP));
            space(line,14);
            conversation.addView(line,fit(FULL,WRAP));
        }
        ScrollView sv=(ScrollView)conversation.getParent();
        sv.post(()->sv.fullScroll(View.FOCUS_DOWN));
    }
    private void submit() {
        if (demo) { toast("体验模式不会发送短信"); return; }
        if (pending!=null) { toast("请等待上一次发送结果"); return; }
        if (!idle()) { toast("请在设备页检查连接与线路"); return; }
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
