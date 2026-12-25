package one.u30.voice;
import android.media.*;
import android.telephony.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.security.spec.*;
import java.security.cert.Certificate;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.*;

public final class Gateway {
 final Routes routes;
 final java.util.concurrent.atomic.AtomicBoolean sending=new java.util.concurrent.atomic.AtomicBoolean();
 final TelephonyManager phone;
 final UssdRadio ussdRadio;
 final Pairing pairing;
 final LanConfig config;
 final java.util.concurrent.ScheduledExecutorService deadlines=java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
 final java.util.concurrent.atomic.AtomicReference<Session> owner=new java.util.concurrent.atomic.AtomicReference<>();
 final SSLContext tls;
 Gateway() throws Exception {
  config=LanConfig.read();
  routes=new Routes();
  Class<?> tm=Class.forName("android.os.TelephonyServiceManager");
  Class.forName("android.telephony.TelephonyFrameworkInitializer").getMethod("setTelephonyServiceManager",tm)
    .invoke(null,tm.getConstructor().newInstance());
  phone=routes.context.getSystemService(TelephonyManager.class).createForSubscriptionId(config.subscription);
  PrivateKey secret=KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(Paths.get("key.der"))));
  KeyStore ks=KeyStore.getInstance("PKCS12");ks.load(null,null);
  try(InputStream stream=new FileInputStream("cert.der")){
   Certificate cert=java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(stream);
   ks.setKeyEntry("u30-lan",secret,new char[0],new Certificate[]{cert});
  }
  KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(ks,new char[0]);
  tls=SSLContext.getInstance("TLS");tls.init(km.getKeyManagers(),null,null);
  pairing=new Pairing(Paths.get("."));
  ussdRadio=new UssdRadio(phone);
 }
 boolean line(){return SubscriptionManager.getDefaultVoiceSubscriptionId()==config.subscription && cardSubscription()==config.subscription && config.operator.equals(phone.getSimOperator());}
 void authenticate(Wire w)throws Exception{
  byte[] nonce=new byte[32];new SecureRandom().nextBytes(nonce);
  w.out.write(nonce);w.out.flush();
  pairing.authenticate(w.in,nonce);
 }
 static boolean command(String... args)throws Exception{
  Process p=new ProcessBuilder(args).redirectErrorStream(true).start();
  try{ return p.waitFor(4,TimeUnit.SECONDS)&&p.exitValue()==0; }
  finally{p.destroy();p.getInputStream().close();}
 }
 static boolean active()throws Exception{
  Process p=new ProcessBuilder("/system/bin/timeout","2","/system/bin/dumpsys","telecom").start();
  try(BufferedReader reader=new BufferedReader(new InputStreamReader(p.getInputStream()))){
   for(int i=0;i<70;i++){
    String s=reader.readLine();if(s==null)break;
    if(s.matches(".*(state[:= ]+ACTIVE|, ACTIVE,|\\[ACTIVE\\]|: ACTIVE).*"))return true;
   }
   return false;
  }finally{p.destroy();}
 }
 int cardSubscription(){
  try{
   int state=phone.getSimState(0);
   if(state==TelephonyManager.SIM_STATE_ABSENT)return SimNumber.ABSENT;
   if(state==TelephonyManager.SIM_STATE_READY){
    int id=SubscriptionManager.getSubscriptionId(0);
    if(SubscriptionManager.isValidSubscriptionId(id))return id;
   }
  }catch(RuntimeException ignored){}
  return SimNumber.UNAVAILABLE;
 }
 static boolean permitted(String n){
  return n.matches("1[3-9][0-9]{9}|10000|10001|10086|10010|0[1-9][0-9]{8,10}|400[0-9]{7}");
 }
 class Session {
  final Wire w;
  volatile boolean owned,offhook;
  volatile String state="";
  volatile AudioTrack tx;
  volatile int generation;
  long started;
  Session(Wire w){this.w=w;}
  // A rejected command must not erase the actual call state (e.g. a ringing call).
  // Let the next poll refresh the client, even when the line remained idle.
  boolean refreshState;
  void reject(String reason)throws IOException{
   refreshState=true;
   w.send(reason);
  }
  void send(String next)throws IOException{
   if(refreshState||!next.equals(state)){refreshState=false;state=next;w.send(next);}
  }
  void stopAudio(){
   generation++;
   AudioTrack old=tx;tx=null;
   if(old!=null){try{old.release();}catch(Exception ignored){}}
  }
  synchronized void hang()throws Exception{
   if(!owned)return;
   stopAudio();
   if(!offhook&&phone.getCallStateForSubscription()==0)Thread.sleep(400);
   for(int i=0;i<2&&phone.getCallStateForSubscription()!=0;i++){
    command("/system/bin/input","keyevent","KEYCODE_ENDCALL");Thread.sleep(450);
   }
   owned=false;offhook=false;owner.compareAndSet(this,null);
  }
  boolean claimCall(boolean incoming){
   synchronized(owner){
    return (incoming||!sending.get())&&owner.compareAndSet(null,this);
   }
  }
  boolean reserveSend(){
   synchronized(owner){
    return !owned&&state.equals("idle")&&owner.get()==null&&sending.compareAndSet(false,true);
   }
  }
  synchronized void action(String msg)throws Exception{
   int cs=phone.getCallStateForSubscription();
   if(msg.equals("end")){
    if(owned){hang();send("ended");}
    else if(cs==1&&state.equals("ring")&&line()&&owner.compareAndSet(null,this)){
     try{
      if(phone.getCallStateForSubscription()==1)command("/system/bin/input","keyevent","KEYCODE_ENDCALL");
     }finally{owner.compareAndSet(this,null);}
    }
    return;
   }
   if(owned)return;
   if(sending.get()&&cs!=1){reject("busy");return;}
   if(!line()){reject("nosim");return;}
   if(msg.equals("answer")&&cs==1&&state.equals("ring")){
    if(!claimCall(true)){reject("busy");return;}
    owned=true;started=Wire.now();send("connecting");
    if(phone.getCallStateForSubscription()==1)command("/system/bin/input","keyevent","KEYCODE_HEADSETHOOK");
   }else if(msg.startsWith("dial:")&&cs==0&&state.equals("idle")){
    String number=msg.substring(5);
    if(!permitted(number)){reject("invalid");return;}
    if(!claimCall(false)){reject("busy");return;}
    owned=true;started=Wire.now();send("dialing");
    if(!command("/system/bin/am","start","--user","0","-a","android.intent.action.CALL","-d","tel:"+number)){
     hang();send("ended");
    }
   }else reject("invalid");
  }
  void audio()throws Exception{
   int id=++generation;
   AudioTrack player=routes.inject();tx=player;
   player.play();
   byte[] zeros=new byte[5120];
   if(player.write(zeros,0,zeros.length)<0)throw new IOException("prime");
   for(int k=0;k<12&&player.getRoutedDevice()==null;k++)Thread.sleep(20);
   if(!telephone(player.getRoutedDevice()))throw new IOException("tx");
   AudioRecord record=routes.capture(MediaRecorder.AudioSource.VOICE_DOWNLINK);
   try{record.startRecording();send("active");}catch(Exception e){record.release();throw e;}
   new Thread(()->{
    try{
     byte[] b=new byte[Wire.FRAME];
     while(w.open()&&generation==id&&owned){
      if(record.read(b,0,b.length)!=b.length||!telephone(record.getRoutedDevice()))throw new IOException("rx");
      if(generation==id&&routes.audio.getMode()==AudioManager.MODE_IN_CALL)w.audio(b);
     }
    }catch(Exception e){if(generation==id)w.close();}finally{record.release();}
   }).start();
  }
  boolean telephone(AudioDeviceInfo d){return d!=null&&d.getType()==AudioDeviceInfo.TYPE_TELEPHONY;}
  synchronized void poll()throws Exception{
   int cs=phone.getCallStateForSubscription();
   if(!owned){send(!line()?"nosim":owner.get()!=null?"busy":cs==1?"ring":cs==0?"idle":"busy");return;}
   if(cs==2){
    offhook=true;
    if(tx==null&&routes.audio.getMode()==AudioManager.MODE_IN_CALL&&active())audio();
   }else if(cs==0&&(offhook||Wire.now()-started>5500)){
    stopAudio();owned=offhook=false;owner.compareAndSet(this,null);send("ended");
   }else if(cs==1&&(offhook||Wire.now()-started>4000)){
    // Do not carry the previous audio route into a new ringing session.
    stopAudio();owned=offhook=false;owner.compareAndSet(this,null);send("ring");
   }
  }
  void serviceCode(String message)throws IOException{
   Ussd request=Ussd.parse(message);
   if(!request.valid()){w.ussd(request.id,new Ussd.Reply("invalid"));return;}
   if(!reserveSend()){w.ussd(request.id,new Ussd.Reply("busy"));return;}
   new Thread(()->{
    Ussd.Reply result;
    try{
     result=request.execute(Paths.get("ussd.ids"),()->w.open()&&!owned&&state.equals("idle")&&
       owner.get()==null&&line()&&phone.getCallStateForSubscription()==TelephonyManager.CALL_STATE_IDLE,
       ussdRadio,25000);
    }finally{sending.set(false);}
    try{if(w.open())w.ussd(request.id,result);}catch(IOException ignored){w.close();}
   },"ussd").start();
  }
  void serve()throws Exception{
   java.util.concurrent.atomic.AtomicBoolean reading=new java.util.concurrent.atomic.AtomicBoolean();
   java.util.concurrent.atomic.AtomicBoolean readingCalls=new java.util.concurrent.atomic.AtomicBoolean();
   java.util.concurrent.Future<?> deadline=deadlines.schedule(w::close,8,TimeUnit.SECONDS);
   try{authenticate(w);}finally{deadline.cancel(false);}
   java.util.concurrent.atomic.AtomicBoolean watchSim=new java.util.concurrent.atomic.AtomicBoolean();
   SimNumber sim=new SimNumber();
   w.last=Wire.now();
   new Thread(()->{
    try{
     long last=0;
     while(w.open()){
      poll();
      if(watchSim.get()){
       String value=sim.poll(cardSubscription(),Wire.now());
       if(value!=null)w.send("sim:"+value);
      }
      if(Wire.now()-last>=1200){w.send("ping");last=Wire.now();}
      Thread.sleep(owned?350:700);
     }
    }catch(Exception e){System.err.println("monitor "+e.getClass().getSimpleName());}
    finally{w.close();}
   }).start();
   try{
    byte[] b=new byte[Wire.FRAME];
    while(w.open()){
     String cmd=w.read(b);
     if(cmd.equals("pong"))continue;
     if(cmd.equals("sim?")){
      watchSim.set(true);
      continue;
     }
     if(cmd.startsWith("ussd:")){serviceCode(cmd);continue;}
     if(cmd.startsWith("post:")){
      if(!cmd.matches("post:[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"))throw new IOException("not authorized");
      String id=cmd.substring(5);
      String peer=w.text(32), text=w.text(2680);
      if(!line()||!reserveSend()){
       w.send("sms:"+id+":busy");continue;
      }
      new Thread(()->{
       String result="unknown";
       try{
        result=Sender.submit(config,id,peer,text,false);
       }catch(Exception ignored){}finally{sending.set(false);}
       try{if(w.open())w.send("sms:"+id+":"+result);}catch(IOException ignored){w.close();}
      }).start();
      continue;
     }
     if(cmd.startsWith("calls:")){
      if(!cmd.matches("calls:[0-9]{1,18}"))throw new IOException("not authorized");
      if(!owned && state.equals("idle") && owner.get()==null && line() && readingCalls.compareAndSet(false,true)){
       new Thread(()->{
        try{
         byte[] page=CallHistory.page(config.subscription,Long.parseLong(cmd.substring(6)));
         if(w.open() && !owned && state.equals("idle") && owner.get()==null && line())w.calls(page);
        }catch(Exception unavailable){
         try{if(w.open())w.send("calls-error");}catch(IOException ignored){w.close();}
        }finally{readingCalls.set(false);}
       }).start();
      }
      continue;
     }
     if(cmd.startsWith("inbox:")||cmd.startsWith("history:")){
      if(!cmd.matches("(inbox|history):[0-9]{1,18}"))throw new IOException("not authorized");
      if(!owned && state.equals("idle") && owner.get()==null && line() && reading.compareAndSet(false,true)){
       new Thread(()->{
        try{
         byte[] page=Inbox.page(config.subscription,Long.parseLong(cmd.substring(cmd.indexOf(':')+1)),cmd.startsWith("history:"));
         if(w.open() && !owned && state.equals("idle") && owner.get()==null && line())w.inbox(page);
        }catch(Exception unavailable){
         try{if(w.open())w.send("inbox-error");}catch(IOException ignored){w.close();}
        }finally{reading.set(false);}
       }).start();
      }
      continue;
     }
     if(!cmd.isEmpty()){action(cmd);continue;}
     AudioTrack t=tx;
     if(t!=null&&owned&&state.equals("active")&&routes.audio.getMode()==AudioManager.MODE_IN_CALL
      &&telephone(t.getRoutedDevice())&&t.write(b,0,b.length)!=b.length)throw new IOException("tx");
    }
   }finally{
    w.close();
    try{hang();}finally{owner.compareAndSet(this,null);}
   }
  }
 }
 void listen(InetAddress local) {
  boolean lan=!local.isLoopbackAddress();
  java.util.concurrent.Semaphore slots=new java.util.concurrent.Semaphore(4);
  while(true){
   try{
    if(lan){
     NetworkInterface ni=NetworkInterface.getByInetAddress(local);
     if(ni==null||!"br0".equals(ni.getName())){Thread.sleep(3000);continue;}
    }
    try(ServerSocket server=tls.getServerSocketFactory().createServerSocket(Wire.PORT,4,local)){
     while(true){
      Socket socket=server.accept();
      if((lan&&!socket.getInetAddress().getHostAddress().startsWith("192.168.0."))||!slots.tryAcquire()){
       socket.close();continue;
      }
      new Thread(()->{
       try(Socket s=socket; Wire w=new Wire(s)){new Session(w).serve();}
       catch(Exception e){System.err.println("session "+e.getClass().getSimpleName());}
       finally{slots.release();}
      }).start();
     }
    }
   }catch(IOException e){android.os.SystemClock.sleep(3000);}
   catch(InterruptedException e){return;}
  }
 }
 void run()throws Exception{
  listen(InetAddress.getByName("192.168.0.1"));
 }
 public static void main(String[] args)throws Exception{new Gateway().run();}
}
