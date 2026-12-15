package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.match.V2MatchAccess;
import com.fumbbl.ffb.server.match.V2MatchAccess.PublicationDenial;
import com.fumbbl.ffb.server.match.V2PublicationAuthorization.Family;
import com.fumbbl.ffb.server.match.V2PublicationAuthorization.Snapshot;
import com.fumbbl.ffb.server.match.V2PublicationAuthorization.Target;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One pending repair per enrolled socket and publication family, authorized in match batches on the worker. */
final class MatchRepairNotices {
	record Notice(String matchId, Family family, BrowserConnection connection, Target target,
		BooleanSupplier enrolled, BiConsumer<Snapshot, Integer> deliver, Consumer<PublicationDenial> unavailable) {
		private NoticeKey key() { return new NoticeKey(connection, family); }
	}
	private record NoticeKey(BrowserConnection connection, Family family) { }
	private record Batch(String matchId, Family family) { }

	private final V2MatchAccess access;
	private final Map<NoticeKey, Notice> pending = new LinkedHashMap<>();
	private volatile boolean hasPending;

	MatchRepairNotices(V2MatchAccess access) { this.access = access; }

	boolean hasPending() { return hasPending; }

	List<Notice> pendingNotices() { return List.copyOf(pending.values()); }

	void schedule(Notice notice) {
		pending.put(notice.key(), notice);
		hasPending = true;
	}

	void remove(BrowserConnection connection) {
		pending.keySet().removeIf(key -> key.connection.equals(connection));
		hasPending = !pending.isEmpty();
	}

	void remove(BrowserConnection connection, Family family) {
		pending.remove(new NoticeKey(connection, family));
		hasPending = !pending.isEmpty();
	}

	void retry(List<Notice> candidates) {
		Map<Batch, List<Notice>> batches = new LinkedHashMap<>();
		for (Notice notice : candidates) {
			if (pending.get(notice.key()) != notice) continue;
			if (notice.enrolled.getAsBoolean()) {
				batches.computeIfAbsent(new Batch(notice.matchId, notice.family), unused -> new ArrayList<>()).add(notice);
			} else remove(notice.connection, notice.family);
		}
		for (var entry : batches.entrySet()) {
			Batch batch = entry.getKey();
			List<Notice> notices = entry.getValue();
			// A denial in an earlier family may have unenrolled the viewer and removed its other notices.
			notices.removeIf(notice -> pending.get(notice.key()) != notice);
			if (notices.isEmpty()) continue;
			try {
				var grant = access.publication(batch.matchId, batch.family, notices.stream().map(Notice::target).toList());
				for (int slot = 0; slot < notices.size(); slot++) {
					Notice notice = notices.get(slot);
					try { notice.deliver.accept(grant, slot); }
					catch (V2MatchAccess.PublicationDeferred spent) { return; }
					catch (RuntimeException deniedOrDisconnected) {
						notice.unavailable.accept(access.publicationDenial(deniedOrDisconnected));
					}
					remove(notice.connection, notice.family);
				}
			} catch (SQLException unavailable) {
				// No authorization decision was made. Keep these notices for a fresh read.
			} catch (V2MatchAccess.PublicationDeferred spent) { return; }
		}
	}
}
