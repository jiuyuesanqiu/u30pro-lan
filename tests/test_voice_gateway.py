"""Exercise the real gateway control methods with phone, keys and TCP replaced by fakes."""
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path


class GatewayActions(unittest.TestCase):
    @unittest.skipUnless(shutil.which("javac") and shutil.which("java"), "host JDK required")
    def test_incoming_and_outgoing(self):
        source = (Path(__file__).resolve().parents[1] / "gateway/voice/Gateway.java").read_text()
        actions = source[source.index(" static boolean permitted"):source.index("  void audio()")]
        poll = source[source.index("  synchronized void poll()"):source.index("  void serviceCode(")]
        code = """
import java.io.IOException;
public class Fake {
 final java.util.concurrent.atomic.AtomicBoolean sending=new java.util.concurrent.atomic.AtomicBoolean();
 final java.util.concurrent.atomic.AtomicReference<Session> owner=new java.util.concurrent.atomic.AtomicReference<>();
 static class Wire {
  String last;
  void send(String s){last=s;}
  static long now(){return System.nanoTime()/1000000;}
 }
 static class AudioTrack {void release(){}}
 static class AudioManager {static int MODE_IN_CALL=2; int getMode(){return MODE_IN_CALL;}}
 static class Routes {AudioManager audio=new AudioManager();}
 Routes routes=new Routes();
 class Phone {int state;int getCallStateForSubscription(){return state;}}
 Phone phone=new Phone();
 boolean connected=true;
 boolean line(){return connected;}
 int calls, answers, ends;
 boolean active(){return true;}
 boolean command(String... args){
  String last=args[args.length-1];
  if(last.equals("KEYCODE_ENDCALL")){ends++;phone.state=0;}
  else if(last.equals("KEYCODE_HEADSETHOOK")){answers++;phone.state=2;}
  else if(last.equals("tel:10000")){calls++;phone.state=2;}
  else throw new AssertionError();
  return true;
 }
""" + actions + """
  void audio()throws IOException{tx=new AudioTrack();send("active");}
""" + poll + """
 }
 void run()throws Exception{
  Wire wire=new Wire();
  Session s=new Session(wire);
  s.poll();assert wire.last.equals("idle");
  s.action("answer");assert answers==0;
  phone.state=1;s.poll();assert wire.last.equals("ring");
  s.action("dial:10000");assert calls==0;
  s.action("end");assert ends==1;
  s.poll();phone.state=1;s.poll();s.action("answer");s.poll();
  assert answers==1&&wire.last.equals("active")&&s.owned;
  s.action("end");assert ends==2&&!s.owned;
  s.poll();s.action("dial:*#06#");s.action("dial:*123#");s.action("dial:10000#");assert calls==0;
  assert s.reserveSend();assert !s.reserveSend();s.action("dial:10000");assert calls==0;
  phone.state=1;s.poll();s.action("answer");assert answers==2&&s.owned;
  s.action("end");assert ends==3;phone.state=0;s.poll();sending.set(false);
  s.action("dial:10000");s.action("dial:10000");s.poll();
  assert calls==1&&s.owned&&wire.last.equals("active");
  Wire second=new Wire();Session other=new Session(second);other.poll();
  assert second.last.equals("busy");other.action("end");other.hang();
  assert ends==3&&s.owned&&owner.get()==s;
  s.hang();assert ends==4&&phone.state==0;
  phone.state=2;s.poll();s.action("end");assert ends==4;
  phone.state=0;s.poll();s.action("dial:10000");s.poll();
  AudioTrack previous=s.tx;
  phone.state=1;s.poll();
  assert wire.last.equals("ring")&&!s.owned&&!s.offhook&&s.tx==null&&owner.get()==null;
  s.action("answer");s.poll();
  assert wire.last.equals("active")&&s.owned&&s.tx!=null&&s.tx!=previous;
  s.hang();phone.state=0;connected=false;s.poll();s.action("dial:10000");
  assert calls==2&&wire.last.equals("nosim");
 }
 public static void main(String[] args)throws Exception{new Fake().run();}
}
"""
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "Fake.java"
            path.write_text(code)
            subprocess.run(["javac", str(path)], check=True, timeout=20)
            subprocess.run(["java", "-ea", "-cp", directory, "Fake"], check=True, timeout=15)
