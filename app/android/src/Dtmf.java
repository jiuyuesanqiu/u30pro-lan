package org.u30lan.client;

import java.util.Arrays;

/** Per-call, in-band DTMF. The microphone clock drives both tones and inter-digit gaps. */
final class Dtmf {
    static final String KEYS = "123456789*0#";
    private static final int[] LOW = {697, 770, 852, 941};
    private static final int[] HIGH = {1209, 1336, 1477};
    private static final int SAMPLE_RATE = 16000, SAMPLES = Protocol.AUDIO/2;
    private static final int TONE_FRAMES = 6, GAP_FRAMES = 4, FADE_SAMPLES = 80;
    private final int[] queue = new int[16];
    private int head, count, frame;
    private boolean closed;

    synchronized boolean offer(char key) {
        int index = KEYS.indexOf(key);
        if (closed || index < 0 || count == queue.length) return false;
        queue[(head + count) % queue.length] = index;
        count++;
        return true;
    }

    /** Keep the two-byte zero prefix. Silence between tones is mandatory even with a live mic. */
    synchronized boolean render(byte[] packet, boolean muted) {
        if (packet.length != Protocol.AUDIO + 2) throw new IllegalArgumentException();
        if (closed || count == 0) {
            if (muted || closed) Arrays.fill(packet, 2, packet.length, (byte) 0);
            return !closed;
        }
        if (frame < TONE_FRAMES) {
            int key = queue[head];
            double low = 2*Math.PI*LOW[key/3]/SAMPLE_RATE;
            double high = 2*Math.PI*HIGH[key%3]/SAMPLE_RATE;
            for (int i = 0; i < SAMPLES; i++) {
                int t = frame*SAMPLES + i;
                int edge = Math.min(t, TONE_FRAMES*SAMPLES-1-t);
                double gain = edge >= FADE_SAMPLES ? 1 : (1 - Math.cos(Math.PI*edge/FADE_SAMPLES))/2;
                int sample = (int) Math.round(7000*gain*(Math.sin(low*t) + Math.sin(high*t)));
                packet[2+i*2] = (byte) sample;
                packet[3+i*2] = (byte) (sample >> 8);
            }
        } else {
            Arrays.fill(packet, 2, packet.length, (byte) 0);
        }
        if (++frame == TONE_FRAMES + GAP_FRAMES) {
            queue[head] = 0;
            head = (head+1) % queue.length;
            count--;
            frame = 0;
        }
        return true;
    }

    synchronized void close() {
        closed = true;
        Arrays.fill(queue, 0);
        head = count = frame = 0;
    }
}
