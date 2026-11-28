// SPDX-License-Identifier: GPL-3.0-or-later
package org.jetzeto.pocketwalkerwear;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Build;
import android.text.InputType;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

public class MainActivity extends Activity {
    private WalkerView walker;
    private SharedPreferences prefs;
    private boolean running;
    private boolean walkingRequested;
    private AudioOutput audioOutput;
    private PhoneImportServer phoneImport;
    private AlertDialog importDialog;
    private android.net.ConnectivityManager.NetworkCallback wifiRequest;
    private android.net.ConnectivityManager.NetworkCallback discoveryWifi;
    private AutoPeer autoPeer;
    private LanDiscovery discovery;
    private android.net.ConnectivityManager.NetworkCallback peerWifi;
    private AlertDialog discoveryDialog;
    private String message="Tap Menu to set up";
    private File firmware() { return new File(getFilesDir(),"firmware.bin"); }
    private File save() { return new File(getFilesDir(),"walker.pwsav"); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs=getSharedPreferences("walker",MODE_PRIVATE);
        walker=new WalkerView(); setContentView(walker);
        getFilesDir();
    }
    @Override protected void onResume() {
        super.onResume();
        walkingRequested=WalkingService.active;running=Native.isRunning();
        if(running && audioOutput==null)try{audioOutput=new AudioOutput(this);}catch(Exception error){Toast.makeText(this,"Audio unavailable",Toast.LENGTH_LONG).show();}
        if(prefs.getBoolean("resume",false) && firmware().exists()) startWalker();
        walker.active=true; walker.invalidate();
    }
    @Override protected void onPause() {
        closeDiscovery();
        closePhoneImport();
        walker.release(); walker.active=false;
        if(walkingRequested || WalkingService.active){
            if(audioOutput!=null){audioOutput.close();audioOutput=null;}
            Native.checkpoint();getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }else stopWalker();
        super.onPause();
    }
    private void fail(Exception error) {
        message=error.getMessage()==null?error.toString():error.getMessage();
        new AlertDialog.Builder(this).setTitle("PocketWalker Wear").setMessage(message).setPositiveButton("OK",null).show();
    }
    private void startWalker() {
        if(running) return;
        try {
            if(!firmware().exists())throw new IllegalStateException("Import firmware first: Menu > Import from phone.");
            Native.start(firmware().getPath(),save().getPath()); running=true;
            try{audioOutput=new AudioOutput(this);}catch(Exception error){Toast.makeText(this,"Audio unavailable: "+error.getMessage(),Toast.LENGTH_LONG).show();}
            prefs.edit().putBoolean("resume",true).apply(); message="IR disconnected";
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            connectSavedHost();
        } catch(Exception error) { prefs.edit().putBoolean("resume",false).apply(); fail(error); }
    }
    private void stopWalker() {
        closePeerWifi();
        if(prefs!=null)prefs.edit().putBoolean("peerHost",false).apply();
        walkingRequested=false;stopService(new Intent(this,WalkingService.class));
        if(!running) return;
        walker.release();
        if(audioOutput!=null){audioOutput.close();audioOutput=null;}
        try { Native.stop(); message="Paused and saved"; }
        catch(Exception error) { message="Save failed: "+error.getMessage(); Toast.makeText(this,message,Toast.LENGTH_LONG).show(); }
        running=false; getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private void connectSavedHost() {
        String host=prefs.getString("host","");
        if(running) {if(prefs.getBoolean("peerHost",false))Native.host(8081);else Native.connect(host,prefs.getInt("port",8081));}
    }
    private void menu() {
        String[] items={running?"Pause and save":"Start walker","Connect to melonDS","Disconnect IR","Import firmware","Import save","Export save","About prototype","Import from phone","Find melonDS",WalkingService.active?"Stop walking and save":"Start walking","Walking status","Audio status","Peer play"};
        new AlertDialog.Builder(this).setTitle("PocketWalker Wear").setItems(items,(d,which)->{
            switch(which) {
                case 0: if(running) { prefs.edit().putBoolean("resume",false).apply(); stopWalker(); } else startWalker(); break;
                case 1: closePeerWifi();settings(); break;
                case 2: closePeerWifi();prefs.edit().putString("host","").putBoolean("peerHost",false).apply(); if(running) Native.connect("",8081); break;
                case 3: pick(1); break;
                case 4: pick(2); break;
                case 5:
                    stopWalker();
                    if(!save().exists()) { Toast.makeText(this,"No save yet",Toast.LENGTH_LONG).show(); break; }
                    Intent export=new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/octet-stream").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,"walker.pwsav");
                    try { startActivityForResult(export,3); } catch(ActivityNotFoundException error) { pickerUnavailable(); }
                    break;
                case 6: new AlertDialog.Builder(this).setTitle("Watch7 prototype").setMessage("Buzzer audio uses watch media volume. Start walking enables watch motion sensors and screen-off emulation, with a persistent notification. Stop walking and save when finished. Accuracy and battery use need watch testing. TCP connects to melonDS over Wi-Fi. Uses the ATEMVEGETA PocketWalker core, GPL-3.0. Firmware is not included.").setPositiveButton("OK",null).show(); break;
                case 7: importFromPhone(); break;
                case 8: findMelonDS(8081); break;
                case 9: if(WalkingService.active){prefs.edit().putBoolean("resume",false).apply();stopWalker();}else startWalking();break;
                case 10: new AlertDialog.Builder(this).setTitle("Walking status").setMessage(WalkingService.sensorStatus+"\nSensor samples: "+WalkingService.samples+"\nWatch step detections: "+WalkingService.pulses+"\nCore accelerometer reads: "+Native.accelerometerReads()+"\n\nWatch detections are motion input; the Pokéwalker firmware awards the actual steps.").setPositiveButton("OK",null).show();break;
                case 12: new AlertDialog.Builder(this).setTitle("Peer play").setItems(new String[]{"Automatic peer play","Host peer play","Join peer play"},(peerDialog,choice)->peerNetwork(choice==1,choice==0)).setNegativeButton("Cancel",null).show();break;
                case 11:
                    long[] stats=Native.audioStats();
                    String playback=audioOutput==null?"Playback inactive":audioOutput.diagnostics();
                    new AlertDialog.Builder(this).setTitle("Audio status").setMessage(playback+"\nGenerated frames: "+stats[0]+"\nQueued milliseconds: "+(stats[2]/32)+"\nDropped frames: "+stats[1]+"\n\nGenerated and dropped counts cover this engine session. Drops also include screen-off walking when audio is intentionally stopped.").setPositiveButton("OK",null).show();break;
            }
        }).show();
    }
    private void closePeerWifi() {
        if(autoPeer!=null){autoPeer.close();autoPeer=null;if(Native.isRunning())Native.connect("",8081);}
        if(peerWifi!=null){android.net.ConnectivityManager.NetworkCallback old=peerWifi;peerWifi=null;
            try{getSystemService(android.net.ConnectivityManager.class).unregisterNetworkCallback(old);}catch(IllegalArgumentException ignored){}
        }
    }
    private void peerNetwork(boolean hostPeer,boolean automatic) {
        closePeerWifi();
        android.net.ConnectivityManager manager=getSystemService(android.net.ConnectivityManager.class);
        android.net.ConnectivityManager.NetworkCallback callback=new android.net.ConnectivityManager.NetworkCallback(){
            @Override public void onAvailable(android.net.Network network){
                android.net.LinkProperties properties=manager.getLinkProperties(network);String found=null;
                if(properties!=null)for(android.net.LinkAddress link:properties.getLinkAddresses())
                    if(link.getAddress() instanceof java.net.Inet4Address && !link.getAddress().isLoopbackAddress())found=link.getAddress().getHostAddress();
                final String address=found;
                runOnUiThread(()->{
                    if(peerWifi!=this)return;
                    if(address==null){closePeerWifi();fail(new IllegalStateException("Watch Wi-Fi has no IPv4 address. Reopen Peer play after connecting to Wi-Fi."));return;}
                    if(automatic){
                        try{
                            prefs.edit().putBoolean("peerHost",false).apply();
                            if(!running)startWalker();
                            if(!running){closePeerWifi();return;}
                            String id=prefs.getString("peerIdentity","");
                            if(id.isEmpty()){id=java.util.UUID.randomUUID().toString();prefs.edit().putString("peerIdentity",id).apply();}
                            java.util.List<java.net.InetAddress> broadcasts=new java.util.ArrayList<>();
                            broadcasts.add(java.net.InetAddress.getByName("255.255.255.255"));
                            if(properties!=null)for(android.net.LinkAddress link:properties.getLinkAddresses())if(link.getAddress() instanceof java.net.Inet4Address && link.getPrefixLength()<=30){
                                byte[] ip=link.getAddress().getAddress();int prefix=link.getPrefixLength();
                                for(int bit=prefix;bit<32;++bit)ip[bit/8]|=(byte)(1<<(7-bit%8));
                                java.net.InetAddress broadcast=java.net.InetAddress.getByAddress(ip);if(!broadcasts.contains(broadcast))broadcasts.add(broadcast);
                            }
                            autoPeer=new AutoPeer(MainActivity.this,network,id,broadcasts);
                            new AlertDialog.Builder(MainActivity.this).setTitle("Automatic peer play").setMessage("Searching for another walker. Enable Automatic peer play on the other watch or PocketWalker app. Once connected, open Connect on both walkers. Disconnect IR stops discovery.").setPositiveButton("OK",null).show();
                        }catch(Exception error){closePeerWifi();fail(error);}
                    }else if(hostPeer){
                        prefs.edit().putBoolean("peerHost",true).apply();
                        if(!running)startWalker();else connectSavedHost();
                        new AlertDialog.Builder(MainActivity.this).setTitle("Host peer play").setMessage("Host address: "+address+":8081\n\nOn the other walker choose Join peer play and enter this address. For desktop/phone use manual TCP client mode, port 8081. Open Connect on both walkers and start their connection. Keep both apps open on the same Wi-Fi.\n\nDisconnect IR stops hosting. If the status says Cannot host, the port is unavailable.").setPositiveButton("OK",null).show();
                    }else settings(true);
                });
            }
            @Override public void onUnavailable(){runOnUiThread(()->{if(peerWifi==this){closePeerWifi();fail(new IllegalStateException("Wi-Fi unavailable. Connect watch Wi-Fi and try Peer play again."));}});}
            @Override public void onLost(android.net.Network network){runOnUiThread(()->{if(peerWifi==this){closePeerWifi();if(running)Native.connect("",8081);message="Peer Wi-Fi disconnected";}});}
        };
        peerWifi=callback;
        try{manager.requestNetwork(new android.net.NetworkRequest.Builder().addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI).build(),callback,30000);}catch(Exception error){closePeerWifi();fail(error);}
    }
    private void settings() {settings(false);}
    private void settings(boolean peer) {
        LinearLayout fields=new LinearLayout(this); fields.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(12*getResources().getDisplayMetrics().density); fields.setPadding(pad,0,pad,0);
        EditText host=new EditText(this); host.setSingleLine(); host.setHint(peer?"Other walker IPv4":"melonDS device IPv4");
        host.setInputType(InputType.TYPE_CLASS_PHONE); host.setText(prefs.getString("host","")); fields.addView(host);
        EditText port=new EditText(this); port.setSingleLine(); port.setHint("TCP port"); port.setInputType(InputType.TYPE_CLASS_NUMBER); port.setText(Integer.toString(prefs.getInt("port",8081))); fields.addView(port);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(peer?"Join peer play":"Connect to melonDS").setView(fields).setPositiveButton("Connect",null).setNegativeButton("Cancel",null).setNeutralButton(peer?"Find host":"Find melonDS",null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try {
                String address=host.getText().toString().trim(); int number=Integer.parseInt(port.getText().toString());
                if(!validAddress(address) || number<1 || number>65535) throw new IllegalArgumentException("Enter an IPv4 address and port 1–65535");
                prefs.edit().putString("host",address).putInt("port",number).putBoolean("peerHost",false).apply();
                if(!running) startWalker(); else connectSavedHost();
                dialog.dismiss();
            } catch(Exception error) { port.setError("Check IPv4 address and port"); }
        }));
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{
            try{int number=Integer.parseInt(port.getText().toString());if(number<1 || number>65535)throw new NumberFormatException();dialog.dismiss();findMelonDS(number);}
            catch(NumberFormatException error){port.setError("Enter a port from 1 to 65535");}
        });
    }
    private void startWalking(){
        if(checkSelfPermission(android.Manifest.permission.ACTIVITY_RECOGNITION)!=android.content.pm.PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{android.Manifest.permission.ACTIVITY_RECOGNITION},90);return;}
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},91);return;}
        startWalker();if(!running)return;
        try{walkingRequested=true;startForegroundService(new Intent(this,WalkingService.class));getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);}
        catch(Exception error){walkingRequested=false;fail(error);}
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(request,permissions,grants);
        if(request==90 || request==91){if(grants.length>0 && grants[0]==android.content.pm.PackageManager.PERMISSION_GRANTED)startWalking();else new AlertDialog.Builder(this).setTitle("Walking permission needed").setMessage("Allow physical activity and notifications to start the visible walking service. You can enable them in the watch app permissions.").setPositiveButton("OK",null).show();}
    }
    private void closeDiscovery() {
        if(discovery!=null){discovery.close();discovery=null;}
        if(discoveryDialog!=null){AlertDialog old=discoveryDialog;discoveryDialog=null;old.setOnDismissListener(null);old.dismiss();}
        if(discoveryWifi!=null){
            android.net.ConnectivityManager manager=getSystemService(android.net.ConnectivityManager.class);
            android.net.ConnectivityManager.NetworkCallback old=discoveryWifi;discoveryWifi=null;
            try{manager.unregisterNetworkCallback(old);}catch(IllegalArgumentException ignored){}
            manager.bindProcessToNetwork(null);
        }
    }
    private void findMelonDS(int port) {
        closePhoneImport();closeDiscovery();
        android.net.ConnectivityManager manager=getSystemService(android.net.ConnectivityManager.class);
        discoveryDialog=new AlertDialog.Builder(this).setTitle("Find melonDS").setMessage("Connecting watch Wi-Fi…").setNegativeButton("Cancel",(d,w)->closeDiscovery()).create();
        discoveryDialog.setOnCancelListener(d->closeDiscovery());discoveryDialog.show();
        discoveryDialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        android.net.ConnectivityManager.NetworkCallback callback=new android.net.ConnectivityManager.NetworkCallback(){
            @Override public void onAvailable(android.net.Network network){runOnUiThread(()->{
                if(discoveryWifi!=this || discovery!=null)return;
                android.net.LinkProperties properties=manager.getLinkProperties(network);
                android.net.LinkAddress local=null;
                if(properties!=null)for(android.net.LinkAddress address:properties.getLinkAddresses())if(address.getAddress() instanceof java.net.Inet4Address)local=address;
                if(local==null){closeDiscovery();fail(new IllegalStateException("Watch Wi-Fi has no IPv4 address. Connect it to Wi-Fi first."));return;}
                manager.bindProcessToNetwork(network);
                discoveryDialog.setMessage("Searching local Wi-Fi…\nEnable PocketWalker in melonDS and start the game on your phone. This can take up to 15 seconds.");
                LanDiscovery search=new LanDiscovery();discovery=search;
                final android.net.LinkAddress subnet=local;
                new Thread(()->{
                    java.util.List<String> found;Exception problem=null;
                    try{found=search.find(LanDiscovery.candidates(subnet.getAddress().getAddress(),subnet.getPrefixLength(),prefs.getString("host","")),port,network.getSocketFactory());}
                    catch(Exception error){found=java.util.Collections.emptyList();problem=error;}
                    finally{search.close();}
                    final java.util.List<String> results=found;final Exception failure=problem;
                    runOnUiThread(()->{
                        if(discovery!=search)return;discovery=null;
                        if(discoveryDialog!=null){discoveryDialog.setOnDismissListener(null);discoveryDialog.dismiss();discoveryDialog=null;}
                        if(failure!=null){closeDiscovery();fail(failure);return;}
                        if(results.isEmpty()){
                            closeDiscovery();new AlertDialog.Builder(MainActivity.this).setTitle("No connection found").setMessage("Enable Host peer play on the other walker, or Connect to PocketWalker in Watermelon DS Connect. Keep both apps open on the same Wi-Fi. You can also enter the host IP manually.").setPositiveButton("OK",null).show();return;
                        }
                        String[] choices=new String[results.size()];for(int i=0;i<choices.length;i++)choices[i]=results.get(i)+":"+port;
                        new AlertDialog.Builder(MainActivity.this).setTitle("Choose connection").setItems(choices,(d,which)->{
                            prefs.edit().putString("host",results.get(which)).putInt("port",port).putBoolean("peerHost",false).apply();
                            try{if(!running)startWalker();else connectSavedHost();}catch(Exception error){fail(error);}
                        }).setNegativeButton("Cancel",(d,w)->closeDiscovery()).setOnCancelListener(d->closeDiscovery()).show();
                    });
                },"find-melonds").start();
            });}
            @Override public void onUnavailable(){runOnUiThread(()->{if(discoveryWifi==this){closeDiscovery();fail(new IllegalStateException("Watch Wi-Fi unavailable. Connect it in Settings, then retry."));}});}
            @Override public void onLost(android.net.Network network){runOnUiThread(()->{if(discoveryWifi==this){closeDiscovery();message="Wi-Fi disconnected";}});}
        };
        discoveryWifi=callback;
        try{manager.requestNetwork(new android.net.NetworkRequest.Builder().addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI).build(),callback,15000);}
        catch(Exception error){closeDiscovery();fail(error);}
    }
    static boolean validAddress(String address) {
        String[] parts=address.split("\\.",-1); if(parts.length!=4) return false;
        int[] values=new int[4];
        for(int i=0;i<4;i++) {
            if(!parts[i].matches("0|[1-9][0-9]{0,2}")) return false;
            values[i]=Integer.parseInt(parts[i]); if(values[i]>255) return false;
        }
        return values[0]>0 && values[0]<224 && values[3]!=255;
    }
    private void pick(int kind) {
        stopWalker();
        try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE),kind); }
        catch(ActivityNotFoundException error) { pickerUnavailable(); }
    }
    private void pickerUnavailable() {
        new AlertDialog.Builder(this).setTitle("Use your phone instead").setMessage("This watch has no document picker. Choose Import from phone to upload firmware and saves using your phone browser over Wi-Fi. Save export still uses the PC transfer helper.").setPositiveButton("Import from phone",(d,w)->importFromPhone()).setNegativeButton("Cancel",null).show();
    }
    private void closePhoneImport() {
        if(wifiRequest!=null) {
            android.net.ConnectivityManager.NetworkCallback old=wifiRequest;wifiRequest=null;
            try{getSystemService(android.net.ConnectivityManager.class).unregisterNetworkCallback(old);}catch(IllegalArgumentException ignored){}
        }
        if(phoneImport!=null) {phoneImport.close();phoneImport=null;}
        if(importDialog!=null) {AlertDialog old=importDialog;importDialog=null;old.dismiss();}
        if(!running)getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private void importFromPhone() {
        stopWalker();closePhoneImport();
        android.net.ConnectivityManager manager=getSystemService(android.net.ConnectivityManager.class);
        android.net.NetworkRequest request=new android.net.NetworkRequest.Builder()
            .addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI).build();
        android.net.ConnectivityManager.NetworkCallback callback=new android.net.ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(android.net.Network network) {
                android.net.LinkProperties properties=manager.getLinkProperties(network);
                String found=null;
                if(properties!=null)for(android.net.LinkAddress link:properties.getLinkAddresses())
                    if(link.getAddress() instanceof java.net.Inet4Address && !link.getAddress().isLoopbackAddress())found=link.getAddress().getHostAddress();
                final String address=found;
                runOnUiThread(()->{
                    if(wifiRequest!=this)return;
                    if(address==null){closePhoneImport();fail(new IllegalStateException("Watch Wi-Fi has no IPv4 address yet. Reconnect Wi-Fi and try again."));return;}
                    openPhoneImportAt(address);
                });
            }
            @Override public void onUnavailable(){runOnUiThread(()->{if(wifiRequest==this){closePhoneImport();fail(new IllegalStateException("Watch Wi-Fi unavailable. Connect it in Settings > Connections > Wi-Fi, then retry."));}});}
            @Override public void onLost(android.net.Network network){runOnUiThread(()->{if(wifiRequest==this){closePhoneImport();fail(new IllegalStateException("Watch Wi-Fi disconnected. Reopen Import from phone after reconnecting."));}});}
        };
        wifiRequest=callback;
        importDialog=new AlertDialog.Builder(this).setTitle("Import from phone").setMessage("Connecting the watch to Wi-Fi…").setNegativeButton("Cancel",null).create();
        importDialog.setOnDismissListener(d->closePhoneImport());importDialog.show();
        importDialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        try{manager.requestNetwork(request,callback,15000);}catch(Exception error){closePhoneImport();fail(error);}
    }
    private void openPhoneImportAt(String address) {
        if(importDialog!=null){importDialog.setOnDismissListener(null);importDialog.dismiss();importDialog=null;}
        try {
            phoneImport=new PhoneImportServer(getFilesDir(),(file,isFirmware)->{
                if(isFirmware && file.length()!=49152)throw new IllegalArgumentException("Firmware must be exactly 48 KiB");
                if(!isFirmware)Native.validateSave(file.getPath());
                File target=isFirmware?firmware():save();
                if(target.exists())Files.copy(target.toPath(),new File(target.getPath()+".previous").toPath(),StandardCopyOption.REPLACE_EXISTING);
                Files.move(file.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING);
                runOnUiThread(()->{message=isFirmware?"Firmware imported":"Save imported";walker.invalidate();});
            });
            PhoneImportServer session=phoneImport;
            String url=session.url(address);
            com.google.zxing.common.BitMatrix code=UploadQr.encode(url,384);
            Bitmap bitmap=Bitmap.createBitmap(384,384,Bitmap.Config.ARGB_8888);
            int[] pixels=new int[384*384];
            for(int y=0;y<384;y++)for(int x=0;x<384;x++)pixels[y*384+x]=code.get(x,y)?Color.BLACK:Color.WHITE;
            bitmap.setPixels(pixels,0,384,0,0,384,384);
            importDialog=new AlertDialog.Builder(this).setView(new UploadCodeView(bitmap,url)).create();
            importDialog.setOnDismissListener(d->closePhoneImport());importDialog.show();
            importDialog.setCanceledOnTouchOutside(false);
            importDialog.getWindow().setBackgroundDrawableResource(android.R.color.black);
            importDialog.getWindow().setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,android.view.ViewGroup.LayoutParams.MATCH_PARENT);
            importDialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            walker.postDelayed(()->{if(phoneImport==session){closePhoneImport();message="Import session ended";}},180000);
        } catch(Exception error){closePhoneImport();fail(error);}
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK || data==null || data.getData()==null) return;
        try {
            if(request==3) {
                try(InputStream in=Files.newInputStream(save().toPath()); OutputStream out=getContentResolver().openOutputStream(data.getData(),"wt")) {
                    if(out==null) throw new IllegalStateException("Cannot open export destination");
                    byte[] buffer=new byte[8192];int count;
                    while((count=in.read(buffer))!=-1)out.write(buffer,0,count);
                }
                message="Save exported";
            } else {
                File temp=new File(getFilesDir(),"import.tmp");
                try(InputStream in=getContentResolver().openInputStream(data.getData()); OutputStream out=Files.newOutputStream(temp.toPath())) {
                    if(in==null) throw new IllegalStateException("Cannot read selected file");
                    byte[] buffer=new byte[8192]; int count,total=0;
                    while((count=in.read(buffer))!=-1) {total+=count;if(total>64*1024*1024)throw new IllegalArgumentException("File too large");out.write(buffer,0,count);}
                }
                File target=request==1?firmware():save();
                if(request==1 && temp.length()!=49152) throw new IllegalArgumentException("Firmware must be exactly 48 KiB");
                if(request==2) Native.validateSave(temp.getPath());
                if(target.exists()) Files.copy(target.toPath(),new File(target.getPath()+".previous").toPath(),StandardCopyOption.REPLACE_EXISTING);
                Files.move(temp.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING);
                message="Imported a private copy";
            }
        } catch(Exception error) { fail(error); }
    }

    private final class UploadCodeView extends View {
        private final Bitmap qr;
        private final String address;
        private final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean showQr=true;
        UploadCodeView(Bitmap bitmap,String url){super(MainActivity.this);qr=bitmap;address=url;setContentDescription("Upload QR code. Address button at lower left; Done at lower right.");}
        private void label(Canvas canvas,String value,float x,float y,float size){brush.setColor(Color.WHITE);brush.setTextAlign(Paint.Align.CENTER);brush.setTextSize(size);canvas.drawText(value,x,y,brush);}
        @Override protected void onDraw(Canvas canvas){
            float side=Math.min(getWidth(),getHeight());canvas.drawColor(Color.BLACK);canvas.save();
            canvas.translate((getWidth()-side)/2,(getHeight()-side)/2);canvas.scale(side/1000,side/1000);
            label(canvas,showQr?"Scan with phone":"Upload address",500,113,43);
            label(canvas,"Same Wi-Fi · 3 minute session",500,158,26);
            if(showQr){brush.setFilterBitmap(false);canvas.drawBitmap(qr,null,new RectF(170,180,830,840),brush);}
            else {
                int length=20,lines=(address.length()+length-1)/length;
                for(int i=0;i<lines;i++)label(canvas,address.substring(i*length,Math.min(address.length(),(i+1)*length)),500,400+i*65,39);
            }
            label(canvas,showQr?"Address":"QR code",300,923,38);label(canvas,"Done",700,923,38);canvas.restore();
        }
        @Override public boolean onTouchEvent(MotionEvent event){
            if(event.getActionMasked()==MotionEvent.ACTION_UP){
                float side=Math.min(getWidth(),getHeight());float x=(event.getX()-(getWidth()-side)/2)/side,y=(event.getY()-(getHeight()-side)/2)/side;
                if(y>.84f){if(x<.5f){showQr=!showQr;invalidate();}else closePhoneImport();}
                performClick();
            }
            return true;
        }
        @Override public boolean performClick(){super.performClick();return true;}
    }
    private final class WalkerView extends View {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Bitmap lcd=Bitmap.createBitmap(96,64,Bitmap.Config.ARGB_8888);
        boolean active; int held=0;
        WalkerView() { super(MainActivity.this); setContentDescription("PocketWalker screen, Menu, Left, Center and Right controls"); }
        void text(Canvas canvas,String value,float x,float y,float size,int color) {
            paint.setColor(color);paint.setTextSize(size);paint.setTextAlign(Paint.Align.CENTER);canvas.drawText(value,x,y,paint);
        }
        @Override protected void onDraw(Canvas canvas) {
            if(running && !Native.isRunning()){running=false;if(audioOutput!=null){audioOutput.close();audioOutput=null;}walkingRequested=false;message="Paused and saved";getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);}
            // Use one square coordinate space for both shell art and touch targets.
            float side=Math.min(getWidth(),getHeight());
            canvas.drawColor(0xff080b0e);canvas.save();
            canvas.translate((getWidth()-side)/2,(getHeight()-side)/2);canvas.scale(side/1000f,side/1000f);
            float w=1000,h=1000;
            paint.setShader(null);paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xff69717b);canvas.drawCircle(500,500,480,paint);
            canvas.save();android.graphics.Path shell=new android.graphics.Path();shell.addCircle(500,500,472,android.graphics.Path.Direction.CW);canvas.clipPath(shell);
            paint.setShader(new android.graphics.LinearGradient(0,450,0,980,0xfffafbfc,0xffccd1d7,android.graphics.Shader.TileMode.CLAMP));
            canvas.drawRect(0,0,1000,1000,paint);
            paint.setShader(new android.graphics.LinearGradient(0,20,0,530,0xfff34759,0xffc81938,android.graphics.Shader.TileMode.CLAMP));
            canvas.drawRect(0,0,1000,530,paint);paint.setShader(null);
            paint.setColor(0xff17191d);canvas.drawRect(0,480,1000,560,paint);
            paint.setColor(0xff494d54);canvas.drawRect(0,480,1000,485,paint);
            canvas.restore();
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(8);paint.setColor(0xff30363e);canvas.drawCircle(500,500,474,paint);
            paint.setStrokeWidth(10);paint.setStrokeCap(Paint.Cap.ROUND);paint.setColor(0x70ffffff);canvas.drawArc(new RectF(125,65,875,845),225,70,false,paint);
            paint.setStyle(Paint.Style.FILL);paint.setColor(0xffa91630);canvas.drawRoundRect(new RectF(400,68,600,145),36,36,paint);
            text(canvas,"MENU",500,122,42,0xfffff1f2);
            text(canvas,"Pokéwalker",500,184,30,0xffffe8ec);
            RectF screen=new RectF(190,220,810,220+620*64f/96f);
            paint.setColor(0xff9a1429);canvas.drawRoundRect(new RectF(166,200,834,659),29,29,paint);
            paint.setColor(0xff22262b);canvas.drawRoundRect(new RectF(165,195,835,655),28,28,paint);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(5);paint.setColor(0xff62666b);canvas.drawRoundRect(new RectF(170,200,830,650),24,24,paint);paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xffc6cabf);canvas.drawRect(screen,paint);
            if(running) {
                int[] pixels=Native.frame();
                if(pixels!=null) {lcd.setPixels(pixels,0,96,0,0,96,64);paint.setFilterBitmap(false);canvas.drawBitmap(lcd,null,screen,paint);}
            } else text(canvas,"PocketWalker",500,445,48,0xff2d2f2d);
            int[] ids={4,1,16};
            for(int i=0;i<3;i++) {
                float x=w*(.31f+.19f*i),y=i==1?780:760,r=i==1?84:73;
                paint.setColor(0xffafb5bd);canvas.drawCircle(x,y+8,r+5,paint);
                paint.setColor(0xff565d66);canvas.drawCircle(x,y,r+4,paint);
                paint.setShader(new android.graphics.LinearGradient(x,y-r,x,y+r,held==ids[i]?0xffa7b2bf:0xffffffff,held==ids[i]?0xff7a8797:0xffd7dde3,android.graphics.Shader.TileMode.CLAMP));
                canvas.drawCircle(x,y,r,paint);paint.setShader(null);
                if(i==1){paint.setColor(0xff737b85);canvas.drawCircle(x,y,15,paint);}
                else {
                    android.graphics.Path arrow=new android.graphics.Path();float direction=i==0?-1:1;
                    arrow.moveTo(x+direction*25,y);arrow.lineTo(x-direction*15,y-27);arrow.lineTo(x-direction*15,y+27);arrow.close();
                    paint.setColor(held==ids[i]?0xff253440:0xff767e88);canvas.drawPath(arrow,paint);
                }
            }
            String status=message;
            if(autoPeer!=null)status=autoPeer.status;
            else if(running) {int state=Native.status();status=new String[]{"IR disconnected","IR connecting...","IR connected","IR retrying...","Waiting for peer...","Cannot host: port in use"}[Math.max(0,Math.min(5,state))];}
            if(status.length()>27) status=status.substring(0,26)+"…";
            text(canvas,status,500,910,32,0xff424b57);
            canvas.restore();
            if(active) postInvalidateDelayed(running?67:500);
        }
        void release() {if(held!=0) {Native.button(held,false);held=0;}}
        @Override public boolean onTouchEvent(MotionEvent event) {
            if(event.getActionMasked()==MotionEvent.ACTION_DOWN) {
                float side=Math.min(getWidth(),getHeight());
                float x=(event.getX()-(getWidth()-side)/2)/side,y=(event.getY()-(getHeight()-side)/2)/side;
                if(y>.04f && y<.19f && x>.27f && x<.73f) {performClick();menu();return true;}
                if(running && y>.64f && y<.88f) {
                    int i=Math.max(0,Math.min(2,Math.round((x-.31f)/.19f)));
                    if(Math.abs(x-(.31f+.19f*i))<.11f) {held=new int[]{4,1,16}[i];Native.button(held,true);}
                }
                return true;
            }
            if(event.getActionMasked()==MotionEvent.ACTION_UP || event.getActionMasked()==MotionEvent.ACTION_CANCEL) {release();performClick();return true;}
            return true;
        }
        @Override public boolean performClick() {super.performClick();return true;}
    }
}
