// SPDX-License-Identifier: GPL-3.0-or-later
package org.jetzeto.pocketwalkerwear;
import android.content.Context;
import android.media.*;
import java.util.Arrays;

final class AudioOutput implements AutoCloseable {
    private final AudioTrack track;
    private final AudioManager manager;
    private final AudioFocusRequest focus;
    private final Thread thread;
    private volatile boolean active=true,muted;
    private volatile long framesWritten;
    private final long startedAt=android.os.SystemClock.elapsedRealtime();
    AudioOutput(Context context) {
        manager=context.getSystemService(AudioManager.class);
        AudioAttributes attributes=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
        int minimum=AudioTrack.getMinBufferSize(32000,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT);
        if(minimum<=0)throw new IllegalStateException("32 kHz watch audio output is unavailable");
        track=new AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(new AudioFormat.Builder().setSampleRate(32000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()).setBufferSizeInBytes(Math.max(minimum,7680)).setTransferMode(AudioTrack.MODE_STREAM).build();
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attributes).setOnAudioFocusChangeListener(change->muted=change!=AudioManager.AUDIOFOCUS_GAIN).build();
        muted=manager.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        thread=new Thread(()->{
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
            int primed=0;boolean playing=false;
            try {
            while(active) {
                short[] samples=Native.audio();
                // The core already generates silence while its buzzer is idle.
                // An empty queue means the next emulation batch is not ready;
                // inserting zero frames here stretches time and chops up tones.
                if(samples.length==0){try{Thread.sleep(2);}catch(InterruptedException done){active=false;}continue;}
                if(muted)Arrays.fill(samples,(short)0);
                int offset=0;
                while(active && offset<samples.length) {
                    int count=track.write(samples,offset,samples.length-offset,AudioTrack.WRITE_NON_BLOCKING);
                    if(count<0){active=false;break;}
                    offset+=count;
                    framesWritten+=count;
                    if(!playing){primed+=count;if(primed>=1920){track.play();playing=true;}}
                    if(count==0)try{Thread.sleep(2);}catch(InterruptedException done){active=false;}
                }
            }
            } catch(RuntimeException error){
                active=false;
                context.getMainExecutor().execute(()->android.widget.Toast.makeText(context,"Watch audio stopped: "+error.getMessage(),android.widget.Toast.LENGTH_LONG).show());
            }
        },"walker-buzzer");thread.start();
    }
    @Override public void close() {
        active=false;thread.interrupt();
        boolean interrupted=false;
        while(thread.isAlive())try{thread.join();}catch(InterruptedException error){interrupted=true;}
        track.pause();track.flush();track.release();manager.abandonAudioFocusRequest(focus);
        if(interrupted)Thread.currentThread().interrupt();
    }
    String diagnostics(){return "Playback underruns: "+track.getUnderrunCount()+"\nFrames written: "+framesWritten+"\nPlayback seconds: "+((android.os.SystemClock.elapsedRealtime()-startedAt)/1000)+"\nAudio focus: "+(muted?"muted":"granted");}
}
