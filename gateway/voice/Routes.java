package one.u30.voice;
import android.media.*;
import android.content.Context;
import android.os.Looper;
public final class Routes {
 final Context context;
 final AudioManager audio;
 AudioDeviceInfo source,sink;
 Routes() throws Exception {
  Looper.prepareMainLooper();
  Object thread=Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null);
  context=(Context)thread.getClass().getMethod("getSystemContext").invoke(thread);
  audio=context.getSystemService(AudioManager.class);
  for(AudioDeviceInfo d:audio.getDevices(3))if(d.getType()==AudioDeviceInfo.TYPE_TELEPHONY){
   if(d.isSink())sink=d;
   if(d.isSource())source=d;
  }
  if(sink==null||source==null)throw new IllegalStateException("telephony ports unavailable");
 }
 static AudioFormat format(boolean input,int rate) {
  return new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
   .setChannelMask(input?AudioFormat.CHANNEL_IN_MONO:AudioFormat.CHANNEL_OUT_MONO).build();
 }
 AudioRecord capture(int src)throws Exception{
  AudioRecord r=new AudioRecord.Builder().setContext(context).setAudioSource(src).setAudioFormat(format(true,16000))
   .setBufferSizeInBytes(Math.max(6400,AudioRecord.getMinBufferSize(16000,16,2))).build();
  if(!r.setPreferredDevice(source)){r.release();throw new IllegalStateException("RX rejected");}
  return r;
 }
 AudioTrack inject(){
  AudioTrack t=new AudioTrack.Builder().setContext(context).setAudioAttributes(new AudioAttributes.Builder()
   .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
   .setAudioFormat(format(false,16000)).setBufferSizeInBytes(Math.max(3840,AudioTrack.getMinBufferSize(16000,4,2))).build();
  if(!t.setPreferredDevice(sink)){t.release();throw new IllegalStateException("TX rejected");}
  return t;
 }
 public static void main(String[] args)throws Exception{
  Routes r=new Routes();
  System.err.println("mode="+r.audio.getMode()+" RX="+r.source.getId()+" TX="+r.sink.getId());
  try{AudioRecord in=r.capture(MediaRecorder.AudioSource.VOICE_DOWNLINK);System.err.println("rx initialized "+in.getState());in.release();}catch(Throwable e){e.printStackTrace();}
  try{AudioTrack out=r.inject();System.err.println("tx initialized "+out.getState());out.release();}catch(Throwable e){e.printStackTrace();}
  System.exit(0);
 }
}
