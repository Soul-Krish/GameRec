package local.gamecapture;

import android.app.*;
import android.content.*;
import android.graphics.Point;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.*;
import android.widget.Toast;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.TimeUnit;

public class Capture extends Service {
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stopping;
    private boolean running;
    private volatile boolean paused;
    private long started, pauseStart, pausedTotal;
    private android.widget.LinearLayout bubble;
    private android.widget.TextView timer, pauseButton;
    private String elapsed() {
        long ms=Math.max(0,(paused ? pauseStart : SystemClock.elapsedRealtime())-started-pausedTotal);
        return String.format(java.util.Locale.US,"%02d:%02d",ms/60000,ms/1000%60);
    }
    private PendingIntent action(String name) {
        return PendingIntent.getService(this,0,new Intent(this,Capture.class).setAction(name),PendingIntent.FLAG_IMMUTABLE);
    }
    private Notification notification() {
        long now=SystemClock.elapsedRealtime();
        boolean countdown=now<started;
        Notification.Builder b=new Notification.Builder(this,"capture")
                .setSmallIcon(android.R.drawable.presence_video_online).setOnlyAlertOnce(true).setOngoing(true)
                .setContentTitle(countdown ? "Starting in "+((started-now+999)/1000)+" s" : paused ? "Paused   "+elapsed() : "Recording gameplay")
                .setWhen(System.currentTimeMillis()-Math.max(0,now-started-pausedTotal))
                .setUsesChronometer(!paused && !countdown).setShowWhen(!paused && !countdown);
        if (!countdown) b.addAction(0,paused ? "Resume" : "Pause",action("pause"));
        return b.addAction(0,"Stop",action("stop")).build();
    }
    private void togglePause() {
        if (!running || stopping || SystemClock.elapsedRealtime()<started) return;
        long now=SystemClock.elapsedRealtime();
        if (paused) pausedTotal+=now-pauseStart;
        else pauseStart=now;
        paused=!paused;
        refresh();
    }
    private void refresh() {
        getSystemService(NotificationManager.class).notify(1,notification());
        if (timer!=null) {
            long left=started-SystemClock.elapsedRealtime();
            timer.setText(left>0 ? String.valueOf((left+999)/1000) : elapsed());
            pauseButton.setText(paused ? "\u25b6" : "\u2161");
        }
    }
    private final Runnable tick=new Runnable() {
        boolean live;
        public void run() {
            if (!running) return;
            boolean countdown=SystemClock.elapsedRealtime()<started;
            if (countdown || !live) refresh();
            else if (timer!=null) timer.setText(elapsed());
            live=!countdown;
            main.postDelayed(this,1000);
        }
    };
    private void showControls() {
        if (!android.provider.Settings.canDrawOverlays(this)) return;
        bubble=new android.widget.LinearLayout(this);
        bubble.setAlpha(.76f);
        bubble.setBackgroundColor(0xff131633);
        timer=control("3",null);
        pauseButton=control("\u2161",v -> togglePause());
        control("\u25a0",v -> stopping=true);
        WindowManager.LayoutParams lp=new WindowManager.LayoutParams(-2,-2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                android.graphics.PixelFormat.TRANSLUCENT);
        WindowManager wm=getSystemService(WindowManager.class);
        View.OnTouchListener drag=new View.OnTouchListener() {
            float downX,downY;
            int initialX,initialY;
            boolean moved;
            final int slop=ViewConfiguration.get(Capture.this).getScaledTouchSlop();
            public boolean onTouch(View view, MotionEvent event) {
                switch(event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX=event.getRawX(); downY=event.getRawY();
                        initialX=lp.x; initialY=lp.y; moved=false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx=Math.round(event.getRawX()-downX), dy=Math.round(event.getRawY()-downY);
                        moved |= Math.abs(dx)>slop || Math.abs(dy)>slop;
                        if (moved) {
                            Point size=new Point();
                            wm.getDefaultDisplay().getSize(size);
                            lp.x=Math.max(0,Math.min(size.x-bubble.getWidth(),initialX-dx));
                            lp.y=Math.max(0,Math.min(size.y-bubble.getHeight(),initialY+dy));
                            wm.updateViewLayout(bubble,lp);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) view.performClick();
                        return true;
                    default: return true;
                }
            }
        };
        lp.gravity=Gravity.TOP|Gravity.RIGHT;
        for(int i=0;i<bubble.getChildCount();i++) bubble.getChildAt(i).setOnTouchListener(drag);
        try {wm.addView(bubble,lp);}
        catch(RuntimeException denied){bubble=null;timer=null;}
    }
    private android.widget.TextView control(String label,View.OnClickListener listener) {
        android.widget.TextView view=new android.widget.TextView(this);
        int pad=(int)(8*getResources().getDisplayMetrics().density);
        view.setPadding(pad,pad,pad,pad);
        view.setTextColor(-1);
        view.setText(label);
        if(listener!=null) view.setOnClickListener(listener);
        bubble.addView(view);
        return view;
    }
    private static final String MIME = MediaFormat.MIMETYPE_VIDEO_AVC;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent == null || "stop".equals(intent.getAction())) {
            stopping = true;
            if (!running) stopSelf();
            return START_NOT_STICKY;
        }
        if ("pause".equals(intent.getAction())) { togglePause(); if (!running) stopSelf(); return START_NOT_STICKY; }
        if (running) return START_NOT_STICKY;
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("capture", "Recording", NotificationManager.IMPORTANCE_LOW));
        started=SystemClock.elapsedRealtime()+3000;
        paused=false;
        pausedTotal=0;
        SharedPreferences prefs = getSharedPreferences("capture", MODE_PRIVATE);
        boolean mic = prefs.getBoolean("mic", false);
        boolean system = prefs.getBoolean("system", false);
        int types = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
        if (mic && Build.VERSION.SDK_INT >= 30) types |= android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        startForeground(1, notification(), types);
        int preset=prefs.getInt("quality",1);
        int height=new int[]{480,720,1080,prefs.getInt("height",1080)}[preset];
        int bitrate=new int[]{3,6,12,prefs.getInt("mbps",12)}[preset]*1000000;
        int fps = new int[]{0,30,60}[prefs.getInt("rate",1)];
        running = true;
        stopping = false;
        Intent consent = intent.getParcelableExtra("consent");
        showControls();
        tick.run();
        new Thread(() -> record(consent,height,fps,bitrate,system,mic), "capture-output").start();
        return START_NOT_STICKY;
    }

    private void record(Intent consent,int requestedHeight,int requestedFps,int bitrate,boolean system,boolean mic) {
        MediaCodec encoder = null;
        Sound sound = null;
        MediaMuxer muxer = null;
        VirtualDisplay display = null;
        Surface surface = null;
        MediaProjection projection = null;
        ParcelFileDescriptor descriptor = null;
        Uri uri = null;
        String folder=getSharedPreferences("capture",MODE_PRIVATE).getString("tree","");
        boolean muxing = false;
        boolean valid = false;
        String message = "Recording stopped before any frames were saved.";
        try {
            while (!stopping && SystemClock.elapsedRealtime()<started) SystemClock.sleep(30);
            if (stopping) throw new IOException("Countdown cancelled");
            Point screen = new Point();
            getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(screen);
            int orientation=getSharedPreferences("capture", MODE_PRIVATE).getInt("orientation",0);
            boolean portrait=orientation==1 || (orientation==2 && screen.y>screen.x);
            int shortSide = requestedHeight;
            int longSide = (int)((long)shortSide * Math.max(screen.x, screen.y) / Math.min(screen.x, screen.y));
            if (longSide>3840) { shortSide=shortSide*3840/longSide; longSide=3840; }
            MediaCodecList codecs = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
            MediaFormat format = null;
            for (MediaCodecInfo codec : codecs.getCodecInfos()) {
                if (!codec.isEncoder() || !codec.isHardwareAccelerated() || !java.util.Arrays.asList(codec.getSupportedTypes()).contains(MIME)) continue;
                MediaCodecInfo.CodecCapabilities caps = codec.getCapabilitiesForType(MIME);
                MediaCodecInfo.VideoCapabilities video = caps.getVideoCapabilities();
                int width = (portrait ? shortSide : longSide) / video.getWidthAlignment() * video.getWidthAlignment();
                int height = (portrait ? longSide : shortSide) / video.getHeightAlignment() * video.getHeightAlignment();
                MediaFormat candidate = MediaFormat.createVideoFormat(MIME, width, height);
                candidate.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                if (!video.isSizeSupported(width,height)) continue;
                int fps = requestedFps;
                if (fps == 0) {
                    Display physical = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
                    float peak = physical.getRefreshRate();
                    for (Display.Mode mode : physical.getSupportedModes()) peak = Math.max(peak, mode.getRefreshRate());
                    fps = Math.min(Math.round(peak),video.getSupportedFrameRatesFor(width,height).getUpper().intValue());
                }
                candidate.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
                candidate.setInteger(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps);
                candidate.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
                candidate.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
                if (caps.isFormatSupported(candidate)) {
                    encoder = MediaCodec.createByCodecName(codec.getName());
                    format = candidate;
                    break;
                }
            }
            if (encoder == null) throw new IOException("No compatible hardware H.264 encoder");
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface = encoder.createInputSurface();
            encoder.start();
            ContentValues row = new ContentValues();
            row.put(MediaStore.Video.Media.DISPLAY_NAME, "Gameplay-" + System.currentTimeMillis() + ".mp4");
            row.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            row.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/GameCapture");
            row.put(MediaStore.Video.Media.IS_PENDING, 1);
            if (!folder.isEmpty()) {
                Uri tree=Uri.parse(folder);
                Uri parent=android.provider.DocumentsContract.buildDocumentUriUsingTree(tree,android.provider.DocumentsContract.getTreeDocumentId(tree));
                uri=android.provider.DocumentsContract.createDocument(getContentResolver(),parent,"video/mp4",row.getAsString(MediaStore.Video.Media.DISPLAY_NAME));
            } else uri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, row);
            if (uri == null) throw new IOException("Could not create video");
            descriptor = getContentResolver().openFileDescriptor(uri, "rw");
            if (descriptor == null) throw new IOException("Could not open output");
            muxer = new MediaMuxer(descriptor.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            projection = getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK, consent);
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { stopping = true; }
            }, main);
            RecordingClock clock = new RecordingClock();
            display = projection.createVirtualDisplay("Gameplay", format.getInteger(MediaFormat.KEY_WIDTH),
                    format.getInteger(MediaFormat.KEY_HEIGHT), getResources().getConfiguration().densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null);
            if (system || mic) sound = new Sound(projection,system,mic,muxer,clock,getSharedPreferences("capture",MODE_PRIVATE));
            long videoOffset = Long.MIN_VALUE;
            int track = -1;
            boolean written = false;
            long deadline = 0;
            boolean attached=true;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (true) {
                if (!stopping && attached==paused) {
                    clock.transition();
                    if (attached) {
                        display.setSurface(null);
                    } else {
                        Bundle sync=new Bundle();
                        sync.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME,0);
                        encoder.setParameters(sync);
                        display.setSurface(surface);
                    }
                    attached=!attached;
                }
                if (sound != null && sound.failure != null) throw sound.failure;
                if (stopping && deadline == 0) {
                    if (sound!=null) sound.done=true;
                    display.setSurface(null);
                    encoder.signalEndOfInputStream();
                    deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                }
                if (deadline != 0 && System.nanoTime() > deadline) break;
                int index = encoder.dequeueOutputBuffer(info, 100000);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(encoder.getOutputFormat());
                    muxer.start();
                    muxing = true;
                    if (sound != null) sound.start();
                } else if (index >= 0) {
                    if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        ByteBuffer buffer = encoder.getOutputBuffer(index);
                        if (videoOffset == Long.MIN_VALUE) {
                            // Some encoders return a stream-relative timestamp instead of monotonic time.
                            videoOffset = Math.abs(info.presentationTimeUs-clock.origin)<10000000
                                    ? 0 : clock.origin-info.presentationTimeUs;
                        }
                        info.presentationTimeUs = clock.presentation(info.presentationTimeUs+videoOffset);
                        if (info.presentationTimeUs >= 0) {
                            synchronized (muxer) { muxer.writeSampleData(track, buffer, info); }
                            written = true;
                        }
                    }
                    encoder.releaseOutputBuffer(index, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
            if (sound != null) { sound.done = true; sound.join(); if (sound.failure != null) throw sound.failure; }
            if (muxing && written) {
                muxer.stop();
                valid = true;
                message = folder.isEmpty() ? "Saved to Movies/GameCapture" : "Saved to selected folder";
            }
        } catch (Exception error) {
            android.util.Log.e("GameCapture", "Recording failed", error);
            message = "Recording failed: " + error.getMessage();
        } finally {
            if (sound != null) { sound.done = true; try { sound.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
            if (display != null) display.release();
            if (projection != null) projection.stop();
            if (encoder != null) encoder.release();
            if (surface != null) surface.release();
            if (muxer != null) muxer.release();
            if (descriptor != null) try { descriptor.close(); } catch (IOException ignored) {}
            if (uri != null) {
                if (valid && folder.isEmpty()) {
                    ContentValues ready = new ContentValues();
                    ready.put(MediaStore.Video.Media.IS_PENDING, 0);
                    getContentResolver().update(uri, ready, null, null);
                } else if (!valid) {
                    try { if (folder.isEmpty()) getContentResolver().delete(uri,null,null);
                        else android.provider.DocumentsContract.deleteDocument(getContentResolver(),uri);
                    } catch(Exception ignored) {}
                }
            }
            String result = message;
            main.post(() -> {
                Toast.makeText(this, result, Toast.LENGTH_LONG).show();
                running = false;
                main.removeCallbacks(tick);
                if (bubble!=null) getSystemService(WindowManager.class).removeView(bubble);
                bubble=null;
                timer=null;
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            });
        }
    }
    @Override public void onDestroy() { stopping = true; super.onDestroy(); }
}
