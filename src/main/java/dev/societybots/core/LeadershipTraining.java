package dev.societybots.core;

import java.util.*;

/** Leadership skills are earned from completion evidence, not from holding an appointment. */
public final class LeadershipTraining {
    private LeadershipTraining() {}
    public static final int DEFAULT_TRIALS=12;
    public record Practice(UUID resident,StaffTables.Seat seat,Set<UUID> receipts) {
        public Practice {
            Objects.requireNonNull(resident);
            if(seat!=StaffTables.Seat.STEWARD && seat!=StaffTables.Seat.OFFICER)
                throw new IllegalArgumentException("invalid leadership seat");
            receipts=Set.copyOf(receipts);
            if(receipts.size()>DEFAULT_TRIALS) throw new IllegalArgumentException("practice record too large");
        }
        public boolean specialist(boolean trainedFromStart) {
            return trainedFromStart || receipts.size()==DEFAULT_TRIALS;
        }
        /** Caller verifies a completed authorized budget/coordination or troop command task on the server. */
        public Practice credit(UUID actor,StaffTables.Seat duty,UUID receipt,boolean verifiedCompletion) {
            if(!verifiedCompletion || !resident.equals(actor) || seat!=duty || receipt==null
                    || receipts.size()>=DEFAULT_TRIALS || receipts.contains(receipt)) return this;
            var next=new HashSet<>(receipts); next.add(receipt);
            return new Practice(resident,seat,next);
        }
    }
}
