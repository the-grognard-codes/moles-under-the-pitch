# BB2025 injury report order

[Issue #803](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/803)
follows the [seed 43 comparison](https://github.com/the-grognard-codes/moles-under-the-pitch/blob/661c4404e2d1479d6dbf1480a889a8e46b0e14f7/docs/specs/engine-build-comparison.md).
At revision 548 the same dice produced different injury text across JVMs.

## Contract

When constructing a new BB2025 injury report, order each of
`armorModifiers`, `injuryModifiers` and `casualtyModifiers` independently
by ascending wire name (`getName()`, case-sensitive Java `String.compareTo`).
Equal names serialize identically. Keep the existing membership semantics,
including distinct modifiers with the same name. Empty groups remain arrays.

The report owns this ordering. The injury context, eligibility checks, dice
and totals are unchanged. Preserve the recorded sequence on deserialization
and transformation. Replay reads the stored values and the match log presents
armour and injury modifiers in that order when enabled. Casualty roll display
is unchanged. Strict comparison must still detect any array reversal.

## Verification

See the [outcome and fixture results](injury-report-order-outcome.md).
