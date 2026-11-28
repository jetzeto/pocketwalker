// SPDX-License-Identifier: GPL-3.0-or-later
package org.jetzeto.pocketwalkerwear;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.hardware.*;
import android.os.*;
import android.widget.Toast;

public class WalkingService extends Service implements SensorEventListener {
    static volatile boolean active;
    static volatile long samples,pulses;
    static volatile String sensorStatus="Walking stopped";
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Bma150AntiShakeFilter filter=new Bma150AntiShakeFilter();
    private SensorManager sensors;
    private PowerManager.WakeLock wake;
    private float x,y,z=9.80665f;
    private final Runnable checkpoint=new Runnable(){public void run(){if(active){Native.checkpoint();handler.postDelayed(this,60000);}}};
    private final Runnable renewWake=new Runnable(){public void run(){if(active && wake!=null){wake.acquire(600000);handler.postDelayed(this,300000);}}};
    @Override public void onCreate(){
        super.onCreate();
        NotificationManager notifications=getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel("walking","PocketWalker walking",NotificationManager.IMPORTANCE_LOW));
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,WalkingService.class).setAction("STOP"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        Notification notification=new Notification.Builder(this,"walking").setSmallIcon(org.jetzeto.pocketwalkerwear.R.drawable.walker_icon).setContentTitle("PocketWalker walking").setContentText("Motion tracking active · tap to open").setContentIntent(open).setOngoing(true).addAction(new Notification.Action.Builder(null,"Stop and save",stop).build()).build();
        try{
            startForeground(45,notification,Build.VERSION.SDK_INT>=34?ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH:0);
            if(!Native.isRunning())throw new IllegalStateException("Start the walker first");
            active=true;samples=0;pulses=0;
            sensors=getSystemService(SensorManager.class);
            Sensor accelerometer=sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER,true);
            if(accelerometer==null)accelerometer=sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if(accelerometer==null)throw new IllegalStateException("No watch accelerometer available");
            filter.reset(true);
            if(!sensors.registerListener(this,accelerometer,20000,0))throw new IllegalStateException("Watch motion sensor could not start");
            Sensor detector=sensors.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR,true);
            if(detector==null)detector=sensors.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR);
            boolean steps=detector!=null && sensors.registerListener(this,detector,SensorManager.SENSOR_DELAY_NORMAL,0);
            sensorStatus=steps?"Accelerometer + step detector":"Accelerometer (no step detector)";
            Native.motion(true,0,0,9.80665f,false);
            wake=getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"PocketWalkerWear:walking");wake.setReferenceCounted(false);
            renewWake.run();handler.postDelayed(checkpoint,60000);
        }catch(Exception error){sensorStatus="Walking failed: "+error.getMessage();Toast.makeText(this,sensorStatus,Toast.LENGTH_LONG).show();stopSelf();}
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){if(intent!=null && "STOP".equals(intent.getAction()))stopSelf();return START_NOT_STICKY;}
    @Override public void onSensorChanged(SensorEvent event){
        if(!active)return;
        if(event.sensor.getType()==Sensor.TYPE_STEP_DETECTOR){++pulses;Native.motion(true,x,y,z,true);return;}
        filter.update(event.timestamp,event.values[0],event.values[1],event.values[2]);
        x=filter.getOutputX();y=filter.getOutputY();z=filter.getOutputZ();++samples;Native.motion(true,x,y,z,false);
    }
    @Override public void onAccuracyChanged(Sensor sensor,int accuracy){}
    @Override public void onDestroy(){
        active=false;handler.removeCallbacksAndMessages(null);
        if(sensors!=null)sensors.unregisterListener(this);
        if(wake!=null && wake.isHeld())wake.release();
        Native.motion(false,0,0,9.80665f,false);
        getSharedPreferences("walker",MODE_PRIVATE).edit().putBoolean("resume",false).apply();
        try{Native.stop();}catch(Exception error){Toast.makeText(this,"Save failed: "+error.getMessage(),Toast.LENGTH_LONG).show();}
        stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();
    }
    @Override public android.os.IBinder onBind(Intent intent){return null;}
}
