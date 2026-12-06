package local.gamecapture;

import android.media.*;
import android.media.projection.MediaProjection;
import java.nio.*;

final class Sound extends Thread {
    private static final int RATE = 48000;
    private final MediaProjection projection;
    private final boolean system, microphone;
    private final MediaMuxer muxer;
    private final int track;
    volatile boolean done;
    private final RecordingClock clock;
    private final int gameGain,micGain;
    volatile Exception failure;

    Sound(MediaProjection projection, boolean system, boolean microphone, MediaMuxer muxer,RecordingClock clock,android.content.SharedPreferences prefs) {
        this.clock=clock;
        gameGain=prefs.getInt("gameGain",100);
        micGain=prefs.getInt("micGain",100);
        this.projection = projection;
        this.system = system;
        this.microphone = microphone;
        this.muxer = muxer;
        MediaFormat format = MediaFormat.createAudioFormat("audio/mp4a-latm", RATE, 1);
        // MPEG-4 AudioSpecificConfig: AAC-LC, 48 kHz, mono.
        format.setByteBuffer("csd-0", ByteBuffer.wrap(new byte[]{0x11,(byte)0x88}));
        track = muxer.addTrack(format);
    }

    private AudioRecord source(boolean playback) {
        AudioFormat format = new AudioFormat.Builder().setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
        AudioRecord.Builder builder = new AudioRecord.Builder().setAudioFormat(format)
                .setBufferSizeInBytes(Math.max(8192,AudioRecord.getMinBufferSize(RATE,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)*2));
        if (playback) builder.setAudioPlaybackCaptureConfig(new AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build());
        else builder.setAudioSource(MediaRecorder.AudioSource.MIC);
        return builder.build();
    }

    private void read(AudioRecord input, short[] samples) {
        int offset = 0;
        while (offset < samples.length && !done) {
            int count = input.read(samples,offset,samples.length-offset);
            if (count <= 0) throw new IllegalStateException("Audio input unavailable");
            offset += count;
        }
    }

    @Override public void run() {
        AudioRecord game = null, mic = null;
        MediaCodec codec = null;
        try {
            MediaFormat format = MediaFormat.createAudioFormat("audio/mp4a-latm",RATE,1);
            format.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            format.setInteger(MediaFormat.KEY_BIT_RATE,96000);
            codec = MediaCodec.createEncoderByType("audio/mp4a-latm");
            codec.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            if (system) game = source(true);
            if (microphone) mic = source(false);
            long sourceStartUs=System.nanoTime()/1000;
            if (game != null) game.startRecording();
            if (mic != null) mic.startRecording();
            long framesRead = 0, lastPts = -1;
            AudioTimestamp timestamp=new AudioTimestamp();
            AudioRecord primary=game!=null ? game : mic;
            short[] first = new short[1024], second = new short[1024];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean ending = false;
            long deadline = 0;
            while (!ending || System.nanoTime() < deadline) {
                int i = ending ? -1 : codec.dequeueInputBuffer(10000);
                if (i >= 0) {
                    long pts;
                    do {
                        read(game != null ? game : mic, first);
                        if (system && microphone && !done) {
                            read(mic,second);
                            for (int n=0;n<first.length;n++) first[n]=(short)((first[n]*gameGain+second[n]*micGain)/200);
                        }
                        if (!(system && microphone)) {
                            int gain=system ? gameGain : micGain;
                            if (gain!=100) for(int n=0;n<first.length;n++) first[n]=(short)(first[n]*gain/100);
                        }
                        long captureUs=sourceStartUs+framesRead*1000000/RATE;
                        if (primary.getTimestamp(timestamp,AudioTimestamp.TIMEBASE_MONOTONIC)==AudioRecord.SUCCESS) {
                            captureUs=timestamp.nanoTime/1000+(framesRead-timestamp.framePosition)*1000000/RATE;
                        }
                        framesRead+=first.length;
                        pts=clock.presentation(captureUs);
                    } while (pts<0 && !done);
                    ending = done;
                    if (!ending) codec.getInputBuffer(i).order(ByteOrder.nativeOrder()).asShortBuffer().put(first);
                    pts=Math.max(lastPts+1,pts);
                    lastPts=pts;
                    codec.queueInputBuffer(i,0,ending ? 0 : first.length*2,pts,
                            ending ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    if (ending) deadline = System.nanoTime()+2000000000L;
                }
                int index;
                while ((index=codec.dequeueOutputBuffer(info,ending ? 10000 : 0)) >= 0) {
                    if (info.size>0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0) {
                        info.presentationTimeUs=Math.max(0,info.presentationTimeUs);
                        synchronized(muxer) { muxer.writeSampleData(track,codec.getOutputBuffer(index),info); }
                    }
                    codec.releaseOutputBuffer(index,false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0) return;
                }
            }
        } catch (Exception e) { failure=e; }
        finally {
            if (mic != null) mic.release();
            if (game != null) game.release();
            if (codec != null) codec.release();
        }
    }
}
