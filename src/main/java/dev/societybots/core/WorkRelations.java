package dev.societybots.core;

import java.util.Objects;

/** Social status must never be used as a permission check; actual authorization is separate. */
public final class WorkRelations {
    private WorkRelations() {}
    public enum Standing { INDEPENDENT, BOUGHT_WORKER, HIRED_WORKER, BOUGHT_SOLDIER, MERCENARY, OFFICER }
    public enum Response { ACCEPT, NEGOTIATE, REQUEST_SUPPLIES, ESCALATE, DECLINE }
    public enum Feedback { REQUEST, COMPLAINT, OWNER_REVIEW, NONE }
    public enum Pay { CURRENT, DUE, LATE, UNVERIFIED, NOT_APPLICABLE }
    public record Conditions(Pay pay, boolean adequateSupplies, boolean excessiveWork, boolean unresolvedComplaint) {
        public Conditions { Objects.requireNonNull(pay); }
    }
    public static Standing standing(BotOccupation job) {
        if(job.profession()==BotOccupation.Profession.OFFICER) return Standing.OFFICER;
        if(job.contract()==Employment.Scheme.INDEPENDENT) return Standing.INDEPENDENT;
        if(job.profession().enlisted())
            return job.contract()==Employment.Scheme.WAGED?Standing.MERCENARY:Standing.BOUGHT_SOLDIER;
        return job.contract()==Employment.Scheme.WAGED?Standing.HIRED_WORKER:Standing.BOUGHT_WORKER;
    }
    public static int morale(Conditions c) {
        int change=switch(c.pay()) {
            case CURRENT -> 18;
            case LATE -> -22;
            case DUE -> -6;
            case UNVERIFIED, NOT_APPLICABLE -> 0;
        };
        return Math.max(0,Math.min(100,50+change+(c.adequateSupplies()?12:-18)
                -(c.excessiveWork()?15:0)-(c.unresolvedComplaint()?10:0)));
    }
    public static Response task(BotOccupation role, boolean permitted, boolean withinContract, Conditions c) {
        if(!permitted || (role.contract()==Employment.Scheme.WAGED && !withinContract)) return Response.DECLINE;
        if(!c.adequateSupplies()) return Response.REQUEST_SUPPLIES;
        if(role.contract()==Employment.Scheme.WAGED) {
            if(c.unresolvedComplaint()) return Response.ESCALATE;
            if(c.excessiveWork() || c.pay()==Pay.LATE) return Response.NEGOTIATE;
        }
        return Response.ACCEPT;
    }
    public static Feedback feedback(BotOccupation role, Conditions c) {
        if(role.contract()!=Employment.Scheme.WAGED) return Feedback.NONE;
        if(c.unresolvedComplaint()) return Feedback.OWNER_REVIEW;
        if(c.excessiveWork() || c.pay()==Pay.LATE) return Feedback.COMPLAINT;
        return c.adequateSupplies()?Feedback.NONE:Feedback.REQUEST;
    }
}
