package dev.societybots.militia;

import java.util.Objects;
import java.util.UUID;

/** Reserved transition boundary only. The approved formal dismissal process is unchanged.
 * Future wiring must obtain the three proofs from durable payroll/bank receipts before materializing
 * a new entity, then retire the formal actor using a separately recoverable transition. */
public final class LightUnitDowngrade {
    private LightUnitDowngrade(){}
    public record RetiredEmployment(UUID formerBot,UUID formerOwner,UUID formerContract,
                                    boolean wagesSettled,boolean oldMandateRevoked,boolean oldContractClosed) {
        public RetiredEmployment{
            Objects.requireNonNull(formerBot);Objects.requireNonNull(formerOwner);Objects.requireNonNull(formerContract);
        }
        public boolean ready(){return wagesSettled && oldMandateRevoked && oldContractClosed;}
    }
}
