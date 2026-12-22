# Team performance fixtures

The three saved-team captures come from the original pre-#862 writers at
`7ef06d0f6e0bf5c45cb2d65de43e5b735174baa4`. They match the #827 synthetic
compatibility corpus byte for byte. The format 2 row remains visible as
migration-required. The format 3 and 4 rows retain their original formations
and exercise the implicit and explicit color shapes. Both valid and invalid
drafts are evaluated. Catalog projections alternate Human and Orc.

The probe calls the saved-team browser and catalog adapters and the account
preparation service. It recreates the same starting rows before each
iteration. The edit changes rerolls from two to three, then match creation
freezes that revision. Joining freezes the opponent's copy of the fixed
format 4 team. The preparation store checks the submitted SQL parameters
and saves the real preparation documents in memory. The timing covers
the application and codecs, including freeze work inside both preparation
and join. Network transport, database timing and storage contention require
separate workloads.

Each invocation starts a fresh JVM with synchronous JIT compilation (`-Xbatch`),
runs 800 warmup iterations, then records
240 timings per operation. The comparison uses each operation's nearest-rank
median. In the slowdown controls the probe times each call, then busy-waits
inside its timed window for another call duration. This targets a twofold
slowdown even for microsecond operations. Scheduling can extend the wait.
The controls use the same fixture schedule and assertions. The evidence
includes the raw timings and the four stable scenario observations. The
fingerprint covers public responses and the exact saved and preparation
document strings. The ephemeral invitation is consumed by join and excluded
from the evidence and fingerprint.
