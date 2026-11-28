package org.jetzeto.pocketwalkerwear;
public class MotionFilterTest {
    public static void main(String[] args){
        Bma150AntiShakeFilter filter=new Bma150AntiShakeFilter();filter.reset(true);
        for(int i=0;i<100;i++)filter.update(1_000_000_000L+i*20_000_000L,0,0,9.80665f);
        if(filter.isLocked() || filter.getOutputZ()!=9.80665f)throw new AssertionError("Quiet gravity changed");
        for(int i=0;i<500;i++){
            float x=(float)(2*Math.sin(i*.02*2*Math.PI*2));
            filter.update(3_000_000_000L+i*20_000_000L,x,0,9.80665f);
            if(filter.isLocked() || filter.getOutputX()!=x)throw new AssertionError("Normal cadence samples suppressed");
        }
        filter.reset(true);filter.update(1_000_000_000L,Float.NaN,0,9.8f);
        if(!Float.isFinite(filter.getOutputX()))throw new AssertionError("Non-finite input leaked");
        System.out.println("PASS stationary gravity, ordinary cadence sample passthrough and non-finite input rejection");
    }
}
