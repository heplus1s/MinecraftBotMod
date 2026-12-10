package dev.societybots.survival;
public final class EscapeController {
    public enum Phase { WORK, WANDER_SHORT, WANDER_EXTEND, ABANDON_REGION, COOLDOWN }
    private Phase phase=Phase.WORK; private long until;
    public Phase phase(long now) { if(phase==Phase.COOLDOWN && now>=until) phase=Phase.WORK; return phase; }
    public void failed(long now) {
        phase=switch(phase(now)) { case WORK->Phase.WANDER_SHORT; case WANDER_SHORT->Phase.WANDER_EXTEND;
            case WANDER_EXTEND->Phase.ABANDON_REGION; case ABANDON_REGION,COOLDOWN->Phase.COOLDOWN; };
        if(phase==Phase.COOLDOWN) until=now+400;
    }
    public int radius() { return phase==Phase.WANDER_SHORT?8:phase==Phase.WANDER_EXTEND?16:32; }
    public void progress() { phase=Phase.WORK; }
}
