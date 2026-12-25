package org.u30lan.client;

import java.util.Arrays;

/** Decode actual little-endian output; verify both frequency groups for every key. */
final class DtmfTest {
    private static final int[] HZ = {697,770,852,941,1209,1336,1477,1633};
    private static final String DIGITS = "123456789*0#";

    private static double amplitude(int[] samples,int hz) {
        double real=0, imaginary=0;
        for (int i=0;i<samples.length;i++) {
            double phase=2*Math.PI*hz*i/16000;
            real+=samples[i]*Math.cos(phase);
            imaginary+=samples[i]*Math.sin(phase);
        }
        return 2*Math.hypot(real,imaginary)/samples.length;
    }

    private static void verify(Dtmf tones,int key,boolean muted) {
        byte[] packet=new byte[642];
        int[] samples=new int[1920];
        for (int i=0;i<10;i++) {
            Arrays.fill(packet,2,packet.length,(byte)0x55);
            assert tones.render(packet,muted);
            assert packet[0]==0 && packet[1]==0;
            for (int j=0;j<320;j++) {
                int sample=(short)((packet[2+2*j] & 255) | packet[3+2*j]<<8);
                if (i<6) {
                    assert Math.abs(sample)<=14000;
                    samples[320*i+j]=sample;
                } else assert sample==0 : "gap leaked microphone";
            }
        }
        assert samples[0]==0 && samples[samples.length-1]==0;
        assert Math.abs(samples[1])<10 && Math.abs(samples[samples.length-2])<10;
        for(int i=0;i<HZ.length;i++) {
            double value=amplitude(samples,HZ[i]);
            if (i==key/3 || i==4+key%3) assert value>6300 && value<7300 : "wrong frequency or level";
            else assert value<450 : "unexpected frequency";
        }
    }

    public static void run() {
        Dtmf tones=new Dtmf();
        byte[] pcm=new byte[642];
        Arrays.fill(pcm,2,pcm.length,(byte)7);
        byte[] original=pcm.clone();
        assert tones.render(pcm,false) && Arrays.equals(pcm,original);
        assert tones.render(pcm,true) && Arrays.equals(pcm,new byte[642]);
        assert !tones.offer('A') && !tones.offer('+');
        for(int i=0;i<16;i++) assert tones.offer(DIGITS.charAt(i%12));
        assert !tones.offer('0');
        for(int i=0;i<12;i++) verify(tones,i,true);
        for(int i=4;i<12;i++) assert tones.offer(DIGITS.charAt(i));
        for(int i=0;i<12;i++) verify(tones,i,false);
        assert tones.render(original,false) && original[2]==7;
        assert tones.offer('9') && tones.offer('#');
        assert tones.render(pcm,false);
        tones.close();
        assert !tones.offer('*');
        assert !tones.render(pcm,false) && Arrays.equals(pcm,new byte[642]);
        Dtmf next=new Dtmf();
        assert next.render(original,false) && original[2]==7;
        System.out.println("Android DTMF: 12 low/high pairs, 120+80 ms, mute, FIFO, bounds and call isolation passed");
    }
}
