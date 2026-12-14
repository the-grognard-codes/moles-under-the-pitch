package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.match.V2MatchAccess;
import com.fumbbl.ffb.server.match.V2MatchAccess.PublicationDenial;
import com.fumbbl.ffb.server.match.V2PublicationAuthorization;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One pending snapshot notification per enrolled socket, authorized in match batches on the worker. */
final class MatchRepairNotices {
	record Notice(String matchId, BrowserConnection connection, V2PublicationAuthorization.Target target,
		BooleanSupplier enrolled, BiConsumer<V2PublicationAuthorization.Snapshot, Integer> deliver,
		Consumer<PublicationDenial> unavailable) { }

	private final V2MatchAccess access;
	private final Map<BrowserConnection, Notice> pending = new LinkedHashMap<>();
	private volatile boolean hasPending;

	MatchRepairNotices(V2MatchAccess access) { this.access = access; }

	boolean hasPending() { return hasPending; }

	void schedule(Notice notice) {
		pending.put(notice.connection, notice);
		hasPending = true;
	}

	void remove(BrowserConnection connection) {
		pending.remove(connection);
		hasPending = !pending.isEmpty();
	}

	void retry() {
		Map<String, List<Notice>> matches = new LinkedHashMap<>();
		for (Notice notice : List.copyOf(pending.values())) {
			if (notice.enrolled.getAsBoolean()) matches.computeIfAbsent(notice.matchId, unused -> new ArrayList<>()).add(notice);
			else remove(notice.connection);
		}
		var family = V2PublicationAuthorization.Family.STATE;
		for (var entry : matches.entrySet()) {
			List<Notice> notices = entry.getValue();
			try {
				var grant = access.publication(entry.getKey(), family, notices.stream().map(Notice::target).toList());
				for (int slot = 0; slot < notices.size(); slot++) {
					Notice notice = notices.get(slot);
					try { notice.deliver.accept(grant, slot); }
					catch (V2MatchAccess.PublicationDeferred spent) { return; }
					catch (RuntimeException deniedOrDisconnected) {
						notice.unavailable.accept(PublicationDenial.reasonFor(deniedOrDisconnected));
					}
					remove(notice.connection);
				}
			} catch (SQLException unavailable) {
				// No authorization decision was made. Keep these notices for a fresh read.
			} catch (V2MatchAccess.PublicationDeferred spent) { return; }
		}
	}
}
