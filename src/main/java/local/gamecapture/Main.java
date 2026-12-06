package local.gamecapture;

import android.app.*;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.*;

public class Main extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("capture", MODE_PRIVATE);
        int previous=prefs.getInt("height",1080);
        int nearest=1080;
        for (int option : HEIGHTS) if (Math.abs(option-previous)<Math.abs(nearest-previous)) nearest=option;
        prefs.edit().putInt("height",nearest).apply();
        show(state==null ? HOME : state.getInt("page"));
        if (android.os.Build.VERSION.SDK_INT>=33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0)
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},4);
    }

    static final int[] HEIGHTS={480,720,1080,1440,2160};
    private static final int HOME=0, SETUP=1, VIDEO=2, AUDIO=3, EXTRA=4;
    private static final int BG=0xff0e0f18, PANEL=0xff151624, BLUE=0xff397cff, MUTED=0xff999dbb;
    private int page;
    private LinearLayout body,root;
    private TextView text(String label,int size,int color) {
        TextView t=new TextView(this);
        t.setText(label);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER_VERTICAL);
        return t;
    }
    private android.graphics.drawable.GradientDrawable surface(int left,int right,int radius) {
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,new int[]{left,right});
        bg.setCornerRadius(dp(radius));
        return bg;
    }
    private LinearLayout column() {
        LinearLayout layout=new LinearLayout(this);
        layout.setOrientation(1);
        return layout;
    }
    private void pad(android.view.View v,int x,int y) { v.setPadding(dp(x),dp(y),dp(x),dp(y)); }
    private void show(int next) {
        page=next;
        root=column();
        root.setBackgroundColor(next==VIDEO ? 0xff000000 : BG);
        getWindow().setStatusBarColor(PANEL);
        LinearLayout header=new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(PANEL);
        pad(header,16,0);
        if(next==HOME){
            ImageView logo=new ImageView(this);
            logo.setImageResource(R.drawable.gamerec);
            header.addView(logo,dp(36),dp(36));
        }else{
            TextView back=text("\u2190",26,MUTED);
            back.setContentDescription("Back");
            back.setOnClickListener(v -> onBackPressed());
            header.addView(back,dp(44),-1);
        }
        TextView title=text(new String[]{"GameRec","Set-up","Video Settings","Audio Settings","Additional Settings"}[next],21,-1);
        pad(title,8,0);
        header.addView(title);
        root.addView(header,-1,dp(60));
        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        body=column();
        scroll.addView(body);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(root);
        if(next==HOME){
            body.setGravity(Gravity.CENTER);
            pad(body,28,24);
            ImageView hero=new ImageView(this);
            hero.setImageResource(R.drawable.gamerec);
            body.addView(hero,dp(112),dp(112));
            TextView headline=text("Record your gameplay",26,-1);
            pad(headline,0,16);
            body.addView(headline);
            TextView hint=text("Choose your video and audio settings.",16,MUTED);
            body.addView(hint);
            action(body,"Start Recorder",() -> show(SETUP));
        }else if(next==SETUP){
            group("Orientation","orientation",new String[]{"Landscape","Portrait","Auto"},new int[]{0,1,2},prefs.getInt("orientation",0),true);
            int q=prefs.getInt("quality",1);
            row("Video Settings",resolution(q)+"p, "+new String[]{"Auto FPS","30 fps","60 fps"}[prefs.getInt("rate",1)]+", "+bitrate(q)+" Mbps",() -> show(VIDEO));
            boolean sys=prefs.getBoolean("system",false),mic=prefs.getBoolean("mic",false);
            row("Audio Settings",sys && mic ? "Internal, microphone" : sys ? "Internal audio" : mic ? "Microphone" : "Video only",() -> show(AUDIO));
            row("Additional Settings","Floating controls, save location",() -> show(EXTRA));
            action(root,"Start recording",this::requestRecording);
        }else if(next==VIDEO){
            int q=prefs.getInt("quality",1);
            group("Quality","quality",new String[]{"Custom","Low","Medium","High"},new int[]{3,0,1,2},q,true);
            group("Resolution","height",new String[]{"480p","720p","1080p","1440p","2160p"},HEIGHTS,resolution(q),q==3);
            group("FPS","rate",new String[]{"Auto","30","60"},new int[]{0,1,2},prefs.getInt("rate",1),true);
            row("Bitrate (Mbps)",String.valueOf(bitrate(q)),() -> {
                if(q!=3) {Toast.makeText(this,"Select Custom to change bitrate",Toast.LENGTH_SHORT).show();return;}
                String[] options=new String[50];
                for(int i=0;i<50;i++) options[i]=(i+1)+" Mbps";
                new AlertDialog.Builder(this).setTitle("Video bitrate").setSingleChoiceItems(options,bitrate(q)-1,(dialog,i)->{
                    prefs.edit().putInt("mbps",i+1).apply(); dialog.dismiss();show(VIDEO);
                }).show();
            });
        }else if(next==AUDIO){
            pad(body,16,16);
            toggle(body,"Internal audio","system");
            slider(body,"Internal volume","gameGain",0,100,100,"%");
            toggle(body,"Microphone","mic");
            slider(body,"Microphone volume","micGain",0,100,100,"%");
        }else{
            row("Save location",folderLabel(),() -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),3));
            row("Floating controls","Timer, pause and stop",() -> startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:"+getPackageName()))));
            row("Stop and save","Finish the current recording",() -> startService(new Intent(this,Capture.class).setAction("stop")));
        }
    }
    private int resolution(int q){return new int[]{480,720,1080,prefs.getInt("height",1080)}[q];}
    private int bitrate(int q){return new int[]{3,6,12,prefs.getInt("mbps",12)}[q];}
    private void action(LinearLayout parent,String label,Runnable run){
        TextView t=text(label,18,-1);
        t.setGravity(Gravity.CENTER);
        t.setBackground(surface(0xff009cff,BLUE,9));
        t.setOnClickListener(v -> run.run());
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(50));
        lp.setMargins(dp(14),dp(18),dp(14),dp(16));
        parent.addView(t,lp);
    }
    private void row(String label,String summary,Runnable run) {
        LinearLayout line=new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        pad(line,20,14);
        line.setBackgroundColor(PANEL);
        LinearLayout labels=column();
        labels.addView(text(label,18,-1));
        labels.addView(text(summary,14,BLUE));
        line.addView(labels,new LinearLayout.LayoutParams(0,-2,1));
        line.addView(text("\u203a",26,MUTED));
        line.setOnClickListener(v -> run.run());
        LinearLayout.LayoutParams layout=new LinearLayout.LayoutParams(-1,-2);
        layout.bottomMargin=dp(1);
        body.addView(line,layout);
    }
    private void group(String label,String key,String[] names,int[] values,int selected,boolean enabled) {
        LinearLayout panel=column();
        pad(panel,12,14);
        panel.setBackgroundColor(PANEL);
        panel.addView(text(label,15,MUTED));
        LinearLayout band=new LinearLayout(this);
        band.setBackground(surface(BG,BG,9));
        for(int i=0;i<names.length;i++){
            final int value=values[i];
            TextView t=text(names[i],14,enabled ? -1 : MUTED);
            t.setGravity(Gravity.CENTER);
            if(selected==value){
                int tint="quality".equals(key) ? BLUE : 0xff252840;
                t.setBackground(surface(tint,tint,"quality".equals(key) ? 24 : 8));
                t.setSelected(true);
            }
            if(enabled)t.setOnClickListener(v -> {prefs.edit().putInt(key,value).apply();show(page);});
            band.addView(t,new LinearLayout.LayoutParams(0,dp(46),1));
        }
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(9);
        panel.addView(band,lp);
        body.addView(panel);
    }
    private void requestRecording(){
        if ((prefs.getBoolean("system",false) || prefs.getBoolean("mic",false)) &&
                checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=0)
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},2);
        else consent();
    }
    @Override public void onBackPressed(){
        if(page==HOME) super.onBackPressed(); else show(page==SETUP ? HOME : SETUP);
    }
    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);state.putInt("page",page);
    }

    private String folderLabel() {
        String tree=prefs.getString("tree","");
        return "Save to  " + (tree.isEmpty() ? "Movies/GameCapture" : android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(tree)));
    }
    private void slider(LinearLayout parent,String name,String key,int min,int max,int fallback,String unit) {
        TextView value=new TextView(this);
        int initial=prefs.getInt(key,fallback);
        value.setText(name+"   "+initial+unit);
        parent.addView(value);
        SeekBar seek=new SeekBar(this);
        seek.setMax(max-min);
        seek.setProgress(initial-min);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar b) {}
            public void onStopTrackingTouch(SeekBar b) {}
            public void onProgressChanged(SeekBar b,int progress,boolean user) {
                value.setText(name+"   "+(min+progress)+unit);
                prefs.edit().putInt(key,min+progress).apply();
            }
        });
        parent.addView(seek);
    }
    private android.content.SharedPreferences prefs;
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void toggle(LinearLayout row,String label,String key) {
        Switch control = new Switch(this);
        control.setText(label);
        control.setPadding(0,dp(8),dp(16),dp(8));
        control.setChecked(prefs.getBoolean(key,false));
        control.setOnCheckedChangeListener((v,on) -> prefs.edit().putBoolean(key,on).apply());
        row.addView(control);
    }

    private void consent() {
        MediaProjectionManager manager=getSystemService(MediaProjectionManager.class);
        Intent request=android.os.Build.VERSION.SDK_INT>=34
                ? manager.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay())
                : manager.createScreenCaptureIntent();
        startActivityForResult(request,1);
    }

    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants) {
        super.onRequestPermissionsResult(request,permissions,grants);
        if (request == 2 && grants.length > 0 && grants[0] == 0) consent();
        else if (request==2) Toast.makeText(this,"Allow audio access or disable both audio sources.",Toast.LENGTH_LONG).show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request==3 && result==RESULT_OK && data!=null && data.getData()!=null) {
            android.net.Uri tree=data.getData();
            getContentResolver().takePersistableUriPermission(tree,data.getFlags() & 3);
            prefs.edit().putString("tree",tree.toString()).apply();
            show(EXTRA);
        }
        if (request == 1 && result == RESULT_OK && data != null) {
            startForegroundService(new Intent(this, Capture.class).putExtra("consent", data));
            if (!prefs.getBoolean("mic",false)) moveTaskToBack(true);
        }
    }
}
