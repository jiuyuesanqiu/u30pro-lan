package org.u30lan.client;

import android.content.Context;
import android.media.*;
import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;

/** 20 ms little-endian PCM packets. Never block the TLS reader on speaker output. */
final class Duplex {
    private final ArrayBlockingQueue<byte[]> frames = new ArrayBlockingQueue<>(10);
    private final AudioManager manager;
    private final int oldMode;
    private final boolean oldSpeaker;
    private final Link link;
    private final Dtmf tones = new Dtmf();
    private volatile boolean stopped;
    volatile boolean muted;
    private Thread tx, rx;
    Duplex(Context context, Link link) {
        this.link = link;
        manager = context.getSystemService(AudioManager.class);
        oldMode = manager.getMode();
        oldSpeaker = manager.isSpeakerphoneOn();
    }
    void start(Runnable failed) {
        manager.setMode(AudioManager.MODE_IN_COMMUNICATION);
        speaker(false);
        tx = new Thread(() -> {
            AudioRecord mic = null;
            try {
                int ch = AudioFormat.CHANNEL_IN_MONO;
                int pcm = AudioFormat.ENCODING_PCM_16BIT;
                int size = Math.max(4*640, AudioRecord.getMinBufferSize(16000, ch, pcm));
                mic = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16000, ch, pcm, size);
                mic.startRecording();
                byte[] packet = new byte[642];
                try {
                    while (!stopped) {
                        if (mic.read(packet,2,640) != 640) throw new IOException();
                        if (!tones.render(packet, muted)) break;
                        if (!stopped) link.writeAudio(this, packet);
                    }
                } finally {
                    java.util.Arrays.fill(packet, (byte)0);
                    tones.close();
                }
            } catch (Exception e) { if (!stopped) failed.run(); }
            finally { if (mic != null) mic.release(); }
        }, "uplink");
        rx = new Thread(() -> {
            AudioTrack track = null;
            try {
                int ch = AudioFormat.CHANNEL_OUT_MONO;
                int pcm = AudioFormat.ENCODING_PCM_16BIT;
                int size = Math.max(4*640, AudioTrack.getMinBufferSize(16000,ch,pcm));
                track = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(16000).setChannelMask(ch)
                    .setEncoding(pcm).build()).setBufferSizeInBytes(size).build();
                track.play();
                while (!stopped) {
                    byte[] b = frames.take();
                    if (track.write(b,0,640) != 640) throw new IOException();
                }
            } catch (Exception e) { if (!stopped) failed.run(); }
            finally { if (track != null) track.release(); }
        }, "downlink");
        tx.start();
        rx.start();
    }
    void play(byte[] frame) {
        if (!frames.offer(frame)) { frames.poll(); frames.offer(frame); }
    }
    void speaker(boolean enabled) {
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            if (!enabled) { manager.clearCommunicationDevice(); return; }
            for (AudioDeviceInfo device : manager.getAvailableCommunicationDevices()) {
                if (device.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                    manager.setCommunicationDevice(device);
                    return;
                }
            }
        } else manager.setSpeakerphoneOn(enabled);
    }
    boolean tone(char key) { return !stopped && tones.offer(key); }
    void stop() {
        stopped = true;
        tones.close();
        if (tx != null) tx.interrupt();
        if (rx != null) rx.interrupt();
        if (android.os.Build.VERSION.SDK_INT >= 31) manager.clearCommunicationDevice();
        else manager.setSpeakerphoneOn(oldSpeaker);
        manager.setMode(oldMode);
    }
}
