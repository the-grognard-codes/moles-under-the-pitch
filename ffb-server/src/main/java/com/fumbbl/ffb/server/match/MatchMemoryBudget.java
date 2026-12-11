package com.fumbbl.ffb.server.match;

import java.util.Collection;

/** Heap policy: the activation ceiling is fixed; the snapshot and tail determine cache admission. */
public final class MatchMemoryBudget {
	private static final long MIB = 1024 * 1024;
	private static final int ACTIVATION_LIMIT = 32;
	// Admission estimates for the decoded engine, cached public changes and temporary snapshot work.
	private static final int ENGINE_FACTOR = 4;
	private static final int TAIL_FACTOR = 4;
	private static final int SNAPSHOT_SCRATCH_FACTOR = 4;
	private final long availableBytes;

	public MatchMemoryBudget() { this(Runtime.getRuntime().maxMemory()); }

	/** @throws IllegalArgumentException if the heap cannot support the baseline activation allocation. */
	public MatchMemoryBudget(long heapBytes) {
		if (heapBytes < 64 * MIB) throw new IllegalArgumentException("Match server requires at least 64 MiB heap");
		availableBytes = heapBytes - heapBytes / 4;
	}

	public int residentLimit() { return ACTIVATION_LIMIT; }
	record ResidentSize(long snapshotBytes, long retainedBytes) {
		long workingBytes() { return snapshotBytes * SNAPSHOT_SCRATCH_FACTOR; }
	}

	/** Reserve the entire catch-up tail before the next publication grows it. */
	ResidentSize snapshotResident(long snapshotBytes) {
		long engineBytes = Math.max(MIB, snapshotBytes * ENGINE_FACTOR);
		return new ResidentSize(snapshotBytes, engineBytes + MatchCatchupTail.MAX_BYTES * TAIL_FACTOR);
	}

	/** The serial engine worker can materialize one snapshot at a time. */
	long sharedWorkingBytes(Collection<ResidentSize> residents) {
		return residents.stream().mapToLong(ResidentSize::workingBytes).max().orElse(0);
	}

	long retainedBytes(Collection<ResidentSize> residents, long detachedSlots) {
		return residents.stream().mapToLong(ResidentSize::retainedBytes).sum() + detachedSlots * MIB;
	}

	boolean admitsResidents(Collection<ResidentSize> residents, long detachedSlots) {
		return retainedBytes(residents, detachedSlots) + sharedWorkingBytes(residents) <= availableBytes;
	}
}
