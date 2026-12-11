package dev.societybots.survival;
/** Tick clocks are reset on resume: food and safety never consume a work timeout. */
public final class ProgressWatch {
    private long movedAt=-1,digAt=-1; private double x,y,z,progress; private boolean wasDigging;
    public void resume(long now,double x,double y,double z) { movedAt=now; digAt=now; this.x=x;this.y=y;this.z=z;progress=0;wasDigging=false; }
    public boolean stalled(long now,double px,double py,double pz,boolean digging,double amount) {
        if(movedAt<0) resume(now,px,py,pz);
        if((px-x)*(px-x)+(py-y)*(py-y)+(pz-z)*(pz-z)>=0.01) { x=px;y=py;z=pz;movedAt=now; }
        // Travel/rest can happen between calls. Start the dig clock on entry into this phase.
        if(digging) { if(!wasDigging || amount>progress+0.000001) { progress=amount;digAt=now; } wasDigging=true;movedAt=now; return now-digAt>=10; }
        wasDigging=false;digAt=now; progress=0;
        return now-movedAt>=120;
    }
}
