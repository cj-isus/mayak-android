package app.mayak.transfer;

import static org.junit.Assert.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.util.Arrays;
import java.util.Random;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class AirModemDeviceTest {
    private static final int[] LENGTHS={36096,72192,266688,266688,18048};
    private final Random rng=new Random(515056);
    private byte[] packet() {
        byte[] raw=new byte[48];rng.nextBytes(raw);return raw;
    }
    @Test public void wasmAndNativeGoldenWire() {
        long[] expected={1568799199L,3246525745L,2944768358L,2259479274L,2419887225L};
        byte[] wire=new byte[48];
        for(int i=0;i<wire.length;i++) wire[i]=(byte)i;
        for(int mode=0;mode<5;mode++) {
            java.util.zip.CRC32 crc=new java.util.zip.CRC32();
            for(short value:AirModem.encode(wire,mode)) {
                crc.update(value&255);
                crc.update((value>>8)&255);
            }
            assertEquals("WebAssembly profile "+mode,expected[mode],crc.getValue());
        }
    }
    private int decode(AirModem modem,short[] pcm,byte[] wire,int mode) {
        int count=0;
        short[] chunk=new short[4096];
        boolean progress=false;
        for(int p=0;p<pcm.length;) {
            int n=Math.min(pcm.length-p,1+rng.nextInt(4096));
            System.arraycopy(pcm,p,chunk,0,n);
            int activity=modem.feed(chunk,n);
            progress|=activity/1000==mode+1;
            AirModem.Frame result;
            while((result=modem.poll())!=null) {
                if(Arrays.equals(result.wire,wire)) {
                    assertEquals(mode,result.mode);
                    assertTrue(result.quality>=77 && result.quality<=100);
                    assertTrue(Math.abs(result.offset)<=100);
                    count++;
                }
            }
            p+=n;
        }
        if(count>0) assertTrue(progress);
        return count;
    }
    @Test public void compactFramesMatchBrowserAndCanAlternateWithFullOnes() {
        long[] expected={137849334L,1273017990L,1899991436L,4135286324L,3419808338L};
        int[] lengths={26880,53760,180672,180672,13440};
        try(AirModem rx=new AirModem(AirModem.ALL)) {
            for(int mode=0;mode<5;mode++) {
                byte[] wire=new byte[48];
                for(int i=0;i<32;i++) wire[i]=(byte)i;
                short[] pcm=AirModem.encode(wire,mode);
                assertEquals(lengths[mode],pcm.length);
                java.util.zip.CRC32 crc=new java.util.zip.CRC32();
                for(short value:pcm) {crc.update(value&255);crc.update((value>>8)&255);}
                assertEquals("compact profile "+mode,expected[mode],crc.getValue());
                OutputLevel.apply(pcm,1);
                assertEquals(1,decode(rx,Arrays.copyOf(pcm,pcm.length+1600),wire,mode));
                wire[47]=37;
                short[] full=AirModem.encode(wire,mode);
                assertEquals(1,decode(rx,Arrays.copyOf(full,full.length+1600),wire,mode));
            }
        }
    }
    @Test public void noSystemVolumeManipulationAndOutputBounded() {
        assertEquals(0,OutputLevel.choose(0,16,18,false));
        assertEquals(2,OutputLevel.choose(11,16,0,false));
        assertEquals(1,OutputLevel.choose(15,16,0,false));
        assertEquals(18,OutputLevel.choose(2,16,0,false));
        assertEquals(2,OutputLevel.choose(2,16,18,true));
        assertEquals(4,OutputLevel.choose(14,16,4,false));
        for(int max=1;max<=160;max++) {
            int prior=18;
            for(int n=1;n<=max;n++) {
                int value=OutputLevel.choose(n,max,0,false);
                assertTrue(value>=1 && value<=prior);
                prior=value;
            }
        }
    }
    @Test public void allProfilesInOneContinuousStream() {
        try(AirModem rx=new AirModem(AirModem.ALL)) {
            for(int i=0;i<20;i++) {
                int mode=i%5;
                byte[] wire=packet();
                short[] pcm=AirModem.encode(wire,mode);
                assertNotNull(pcm);
                assertEquals(LENGTHS[mode],pcm.length);
                assertEquals(0,pcm[0]);
                assertEquals(0,pcm[pcm.length-1]);
                int peak=0;
                for(short v:pcm) peak=Math.max(peak,Math.abs((int)v));
                assertTrue(peak<=5899 && peak>=5890);
                int start=rng.nextInt(5400);
                short[] delayed=new short[start+pcm.length+1414];
                System.arraycopy(pcm,0,delayed,start,pcm.length);
                assertEquals("stream "+i,1,decode(rx,delayed,wire,mode));
            }
        }
    }
    @Test public void noiseEchoAndShortGap() {
        try(AirModem rx=new AirModem(AirModem.QUIET)) {
            for(int mode=0;mode<4;mode++) for(int i=0;i<4;i++) {
                byte[] wire=packet();
                short[] pcm=AirModem.encode(wire,mode);
                short[] channel=new short[pcm.length+14000];
                int delay=1103+rng.nextInt(10500);
                for(int n=0;n<channel.length;n++) {
                    int k=n-delay;
                    double val=rng.nextGaussian()*240;
                    if(k>=0 && k<pcm.length) val+=pcm[k]*.6;
                    if(k>=73 && k-73<pcm.length) val-=pcm[k-73]*.2;
                    channel[n]=(short)Math.round(val);
                }
                int gap=delay+pcm.length/2+i*100;
                Arrays.fill(channel,gap,gap+458,(short)0);
                assertEquals("microphone model "+mode+"/"+i,1,decode(rx,channel,wire,mode));
            }
        }
    }
    @Test public void invalidLengthsMasksAndReset() {
        assertNull(AirModem.encode(null,1));
        assertNull(AirModem.encode(new byte[49],1));
        assertNull(AirModem.encode(new byte[47],1));
        assertNull(AirModem.encode(packet(),-1));
        assertNull(AirModem.encode(packet(),5));
        AirModem rx=new AirModem(AirModem.QUIET);
        try {
            byte[] raw=packet();
            assertEquals(0,decode(rx,Arrays.copyOf(AirModem.encode(raw,4),24000),raw,4));
            rx.reset(0);
            assertEquals(0,decode(rx,Arrays.copyOf(AirModem.encode(raw,0),44000),raw,0));
            try {rx.feed(new short[4097],4097);fail();} catch (IllegalArgumentException expected) {}
            rx.reset(AirModem.ALL);
            assertEquals(1,decode(rx,Arrays.copyOf(AirModem.encode(raw,4),24000),raw,4));
        } finally {rx.close();}
        rx.close();
        assertNull(rx.poll());
    }
    @Test public void silenceAndSpeechBandDoNotCreateFrames() {
        try(AirModem rx=new AirModem(AirModem.QUIET)) {
            short[] samples=new short[2400];
            for(int i=0;i<240;i++) {
                if(i>10) for(int n=0;n<samples.length;n++)
                    samples[n]=(short)(rng.nextGaussian()*170+8000*Math.sin(n*Math.PI/12));
                rx.feed(samples,samples.length);
                AirModem.Frame event;
                while((event=rx.poll())!=null) assertTrue(event.quality<92);
            }
        }
    }
}
