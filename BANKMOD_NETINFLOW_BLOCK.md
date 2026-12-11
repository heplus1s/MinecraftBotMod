# Tribute balance snapshots — Case 4

Status: implemented in BotMod under the user-confirmed t499u policy.

`TributeMandate` reads the vassal's existing `societybots` / `household` account through BankMod's `ModuleAccounts.centralBalance`, using the vassal UUID as the local key. This is the same read protocol used by `StaffNetwork`. BankMod's household note payment protocol remains the authority for every debit.

At successful human-owner activation, BotMod records the opening balance at the actual activation world tick. The earning period is 24,000 ticks. The END_SERVER_TICK driver checks every world tick and records the closing balance at the exact period boundary. Activation itself never charges tribute. An absent opening or closing sample, unavailable owner/bank, malformed balance, or missed boundary leaves that period unavailable (`Optional.empty()`). A later balance is never backdated to a missed boundary, and legacy mandates with no opening sample cannot charge.

For a completed, observed period:

```text
period net base = max(0, closing household balance - opening household balance)
tribute amount = floor(period net base * mandate percent / 100)
```

The mandate validates a 5–15% rate; live policy remains 10%. Zero and sub-note amounts produce no payment. The snapshots are the complete base: sales already reflected in the account balance contribute through the same delta.

`LordBusiness` persists samples in `data/societybots_lord_business.dat`, in the `tributeSnapshots` NBT list. Each row contains `mandate` (UUID), `boundary` (world tick), and `balance` (exact decimal string). Only the current mandate's opening/end boundaries are accepted on load. Observed values are immutable, so receipt reconciliation reuses the same amount and deterministic operation UUID after normal save/restart. Replacing a revoked mandate removes its old samples.

The existing human-owner `HouseholdBank.authorize` flow grants the exact vassal → liege mandate, currency `note`, and finite per-payment/total cap. The default cap remains one note. Its expiry is now period end + 200 ticks, allowing the completed period to settle before expiry. This window adds no earning period and does not renew authorization. After expiry, reconciliation revokes the grant and the next period requires human approval again. A computed due above the approved cap is submitted unchanged for BankMod to refuse; BotMod never substitutes the cap as income or payment amount.

At period end, `LordBusiness.settleTributes` calls `LordEconomy.due` and `LordEconomy.settle`. `TributeMandate.receipt` reads `ModuleAccounts.paymentReceipt`; only `NOT_FOUND` permits `postPayment`. Both calls use the identical mandate, operation, source household account, liege, note currency and exact `Due.amount`. The adapter checks the due against the frozen snapshot calculation before posting. BankMod owns balance movement and receipt idempotency.

Receipt mapping:

| Bank outcome | BotMod receipt |
| --- | --- |
| `PAID` | `PAID` |
| `NOT_FOUND` | `NOT_FOUND` |
| `INSUFFICIENT`, `DENIED`, `CONFLICT`, `DECLINED` | `DECLINED` |
| `UNAVAILABLE`, absent/malformed result, exception, future outcome | `UNKNOWN` |

The implementation uses the existing balance, authorization, revocation and payment APIs. No BankMod interval net-inflow API is needed. Offline regressions cover snapshot arithmetic, missing observations, percent floor, immutable samples, receipt mapping, actual NBT disk save/read, and the runtime/payment call chain. Windows live QA remains outside this task.
