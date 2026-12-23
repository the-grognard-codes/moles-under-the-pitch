package com.fumbbl.ffb.server.match.worker;

/** Optional task observations. The worker budget applies even with diagnostics disabled. */
public interface WorkerTiming {
	public enum Phase { SESSION_APPLY, CHECKPOINT, AUTHORIZATION, FIREBASE_LOOKUP, STORAGE_ENCODE, PUBLICATION, RECOVERY_RESTORE, LOCAL_AUTHORIZATION, FIREBASE_REUSE,
		DB_CONNECT, DB_READ, DB_WRITE, DB_COMMIT, DB_ROLLBACK, STORAGE_DECODE, STORAGE_COMPRESSION, STORAGE_DECOMPRESSION, RESPONSE_SERIALIZE, LIVE_DELIVERY, COACH_OFFER, COMPUTER_NOTIFICATION }
	public enum Value {
		REVISION("revision"), HALF("half"), TURN("turn"), SNAPSHOT_BYTES("snapshotBytes"), STORAGE_INPUT_BYTES("storageInputBytes"), STORAGE_OUTPUT_BYTES("storageOutputBytes"), STORAGE_READ_BYTES("storageReadBytes"), STORAGE_DECODED_BYTES("storageDecodedBytes"), RESPONSE_BYTES("responseBytes"),
		PREDECESSOR_BYTES("predecessorBytes"), PREDECESSOR_DROPPED("predecessorDropped"), ACTION_KIND("actionKind"), RESPONSE_ACCEPTED("responseAccepted"), DUPLICATE("duplicate");
		public final String key; Value(String key) { this.key = key; }
	}
	public interface Scope extends AutoCloseable { @Override void close(); }
	WorkerTiming NONE = new WorkerTiming() { };
	Scope EMPTY = () -> { };

	default Scope span(Phase phase) { return EMPTY; }
	default void value(Value key, long value) { }
	default void add(Value key, long value) { }
	default boolean measuringSoak() { return false; }
	default Scope soakProjection() { return EMPTY; }
	default void soakSnapshot(long bytes) { }
	default void soakCommitted(int revision, boolean keyframe) { }
	default void soakTail(int records, long bytes) { }
	default void soakRestored(String matchId) { }
}
