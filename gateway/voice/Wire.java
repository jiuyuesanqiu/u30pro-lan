package one.u30.voice;
import java.io.*;
import java.net.Socket;
import java.security.*;
import java.util.Base64;
final class Wire implements Closeable {
 static final int PORT=29482, FRAME=640;
 final Socket socket;
 final DataInputStream in;
 final DataOutputStream out;
 volatile long last=now();
 static long now(){return System.nanoTime()/1000000;}
 Wire(Socket s)throws Exception{
  socket=s;s.setTcpNoDelay(true);s.setSoTimeout(5500);
  in=new DataInputStream(new BufferedInputStream(s.getInputStream()));
  out=new DataOutputStream(s.getOutputStream());
 }
 static String pin(PublicKey pub)throws Exception{
  return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(pub.getEncoded()));
 }
 synchronized void send(String msg)throws IOException{
  if(msg.length()>64)throw new IOException();
  out.writeUTF(msg);out.flush();
 }
 synchronized void calls(byte[] json)throws IOException{
  if(json.length<2||json.length>Inbox.MAX_BYTES)throw new IOException();
  out.writeShort(0xfffe);out.writeInt(json.length);out.write(json);out.flush();
 }
 synchronized void inbox(byte[] json)throws IOException{
  if(json.length<2||json.length>Inbox.MAX_BYTES)throw new IOException();
  out.writeShort(0xffff);out.writeInt(json.length);out.write(json);out.flush();
 }
 private final byte[] audioPacket=new byte[2+FRAME];
 synchronized void audio(byte[] b)throws IOException{
  // Keep the two-byte zero prefix and PCM in a single TLS write.
  System.arraycopy(b,0,audioPacket,2,FRAME);
  out.write(audioPacket);out.flush();
 }
 String text(int limit)throws IOException{
  int size=in.readUnsignedShort();
  if(size<1||size>limit)throw new IOException();
  byte[] bytes=new byte[size];in.readFully(bytes);
  return java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
 }
 String read(byte[] b)throws IOException{
  String s=in.readUTF();
  if(s.length()>64)throw new IOException();
  if(s.isEmpty())in.readFully(b);
  last=now();return s;
 }
 boolean open(){return !socket.isClosed()&&now()-last<6000;}
 public void close(){try{socket.close();}catch(IOException ignored){}}
}
