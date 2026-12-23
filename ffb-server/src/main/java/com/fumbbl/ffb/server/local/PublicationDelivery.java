package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.db.JdbcConnections;
import com.fumbbl.ffb.server.match.V2MatchAccess;
import com.fumbbl.ffb.server.match.V2MatchAccess.PublicationDenial;
import com.fumbbl.ffb.server.match.V2PublicationAuthorization;
import com.fumbbl.ffb.server.match.worker.WorkerDeadline;
import com.fumbbl.ffb.server.match.worker.WorkerTask;
import com.fumbbl.ffb.server.match.worker.WorkerTiming;

import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Worker-owned, bounded catch-up ordered within each match. Only enrolled recipients are retried. */
final class PublicationDelivery {
	static final int MAX_PENDING = 64;
	static final int MAX_DEFERRALS = 3;
	static final long MIN_COUNTED_ALLOWANCE_NANOS = 500_000_000L;
	static final int MAX_RETAINED_CHARACTERS = 4 * 1024 * 1024;
	interface Recipient {
		boolean enrolled();
		V2PublicationAuthorization.Target target();
		void send(V2PublicationAuthorization.Snapshot authorization, int slot) throws SQLException;
		void unavailable(PublicationDenial reason);
		default boolean retainOnReadFailure() { return false; }
		default void discarded(boolean replaced) {
			if (!replaced) unavailable(PublicationDenial.VIEW_UNAVAILABLE);
		}
		void delayed(V2PublicationAuthorization.Snapshot authorization, int slot, V2PublicationAuthorization.Family family);
	}
	private static final class Pending {
		final String matchId;
		final V2PublicationAuthorization.Family family;
		final List<Recipient> recipients;
		final int characters;
		int deferrals;
		boolean notifyDue;
		Pending(String matchId, V2PublicationAuthorization.Family family, List<Recipient> recipients, int characters, int deferrals) {
			this.matchId = matchId; this.family = family; this.recipients = new ArrayList<>(recipients);
			this.characters = characters; this.deferrals = deferrals; this.notifyDue = deferrals >= MAX_DEFERRALS;
		}
	}
	private final V2MatchAccess access;
	private final Map<String, Deque<Pending>> pending = new LinkedHashMap<>();
	private int retainedCharacters;
	private int pendingCount;
	private volatile boolean hasPending;
	PublicationDelivery(V2MatchAccess access) { this.access = access; }

	/** A scheduling hint only; the watchdog never reads worker-owned collections. */
	boolean hasPending() { return hasPending; }

	void publish(String matchId, V2PublicationAuthorization.Family family, List<Recipient> recipients, int characters) {
		Deque<Pending> lane = pending.get(matchId);
		int deferrals = 0;
		// Full-state recipients can coalesce. Delta recipients remember the missing base.
		// Supersession must not reset the failed delivery chain's retry allowance.
		if (family == V2PublicationAuthorization.Family.STATE && lane != null) {
			for (Pending previous : new ArrayList<>(lane)) if (previous.family == family) {
				deferrals = Math.max(deferrals, previous.deferrals);
				discard(previous, true);
				removed(previous);
			}
		}
		if (recipients.isEmpty()) return;
		Pending publication = new Pending(matchId, family, recipients, characters, deferrals);
		if (recipients.size() > V2PublicationAuthorization.MAX_TARGETS) {
			retire(publication, PublicationDenial.VIEW_UNAVAILABLE);
			return;
		}
		// Use only the caller's remaining deadline; do not wait for the watchdog when work can proceed.
		drain(matchId, false);
		if (!pending.containsKey(matchId) && attempt(publication, false)) return;
		if (pendingCount >= MAX_PENDING || characters < 0 || characters > MAX_RETAINED_CHARACTERS - retainedCharacters) {
			discard(publication, false); return;
		}
		enqueue(publication);
	}

	/** Each match gets one turn per control task; deferred matches rotate behind their peers. */
	void retry() {
		for (String matchId : new ArrayList<>(pending.keySet())) {
			if (!hasBudget()) break;
			drain(matchId, true);
			Deque<Pending> lane = pending.remove(matchId);
			if (lane != null) pending.put(matchId, lane);
		}
	}

	private void drain(String matchId, boolean allowNotices) {
		Deque<Pending> lane = pending.get(matchId);
		while (lane != null && !lane.isEmpty()) {
			Pending publication = lane.getFirst();
			if (!attempt(publication, allowNotices)) return;
			removed(publication);
		}
	}

	private void enqueue(Pending publication) {
		pending.computeIfAbsent(publication.matchId, ignored -> new ArrayDeque<>()).addLast(publication);
		pendingCount++; retainedCharacters += publication.characters; hasPending = true;
	}

	private void removed(Pending publication) {
		Deque<Pending> lane = pending.get(publication.matchId);
		lane.remove(publication);
		if (lane.isEmpty()) pending.remove(publication.matchId);
		pendingCount--; retainedCharacters -= publication.characters; hasPending = pendingCount != 0;
	}

	private boolean hasBudget() {
		return !WorkerTask.expired();
	}

	private boolean attempt(Pending publication, boolean allowNotices) {
		publication.recipients.removeIf(recipient -> !recipient.enrolled());
		if (publication.recipients.isEmpty()) return true;
		if (!hasBudget()) return false;
		WorkerDeadline budget = WorkerTask.deadline();
		boolean counted = budget == null || budget.remainingNanos() >= MIN_COUNTED_ALLOWANCE_NANOS;
		try (var ignored = WorkerTask.timing().span(WorkerTiming.Phase.PUBLICATION)) {
			if (publication.notifyDue) return allowNotices && notifyDelayed(publication);
			if (deliver(publication)) return true;
			if (counted && ++publication.deferrals >= MAX_DEFERRALS) publication.notifyDue = true;
			return false; // Notice authorization belongs to a later control task, never this failed payload task.
		}
	}

	private boolean notifyDelayed(Pending publication) {
		// Invalidation reveals match activity, so it needs its own current local grant.
		V2PublicationAuthorization.Snapshot authorization;
		try {
			authorization = access.publication(publication.matchId, publication.family,
				publication.recipients.stream().map(Recipient::target).toList());
		} catch (SQLException | RuntimeException failure) {
			return handleAuthorizationFailure(publication, failure);
		}
		int slot = 0;
		while (!publication.recipients.isEmpty()) {
			Recipient recipient = publication.recipients.getFirst();
			try { if (recipient.enrolled()) recipient.delayed(authorization, slot, publication.family); }
			catch (RuntimeException failure) {
				if (deferred(failure)) return false;
				unavailable(recipient, access.publicationDenial(failure));
			}
			publication.recipients.removeFirst(); slot++;
		}
		return true;
	}

	private boolean deliver(Pending publication) {
		V2PublicationAuthorization.Snapshot authorization;
		try {
			authorization = access.publication(publication.matchId, publication.family,
				publication.recipients.stream().map(Recipient::target).toList());
		} catch (SQLException | RuntimeException failure) {
			return handleAuthorizationFailure(publication, failure);
		}
		int slot = 0;
		while (!publication.recipients.isEmpty()) {
			Recipient recipient = publication.recipients.getFirst();
			try { recipient.send(authorization, slot); }
			catch (SQLException | RuntimeException failure) {
				if (deferred(failure)) return false;
				if (failure instanceof SQLException) {
					if (recipient.retainOnReadFailure()) return false;
					discard(recipient, false);
				} else unavailable(recipient, access.publicationDenial(failure));
			}
			publication.recipients.removeFirst(); slot++;
		}
		return true;
	}
	private boolean handleAuthorizationFailure(Pending publication, Exception failure) {
		if (deferred(failure)) return false;
		if (!(failure instanceof SQLException)) {
			retire(publication, access.publicationDenial(failure));
			return true;
		}
		// A read failed before there was an authorization decision. Recipients can retain
		// the payload for another attempt or handle its discard without the payload.
		publication.recipients.removeIf(recipient -> {
			if (recipient.retainOnReadFailure()) return false;
			discard(recipient, false);
			return true;
		});
		return publication.recipients.isEmpty();
	}

	private boolean deferred(Exception failure) {
		return failure instanceof V2MatchAccess.PublicationDeferred || failure instanceof JdbcConnections.NotStarted
			|| failure instanceof JdbcConnections.DeadlineExpired;
	}
	private void discard(Pending publication, boolean replaced) {
		for (Recipient recipient : publication.recipients) discard(recipient, replaced);
		publication.recipients.clear();
	}
	private void discard(Recipient recipient, boolean replaced) {
		try { if (recipient.enrolled()) recipient.discarded(replaced); }
		catch (RuntimeException disconnected) { /* Other viewers still need their notices. */ }
	}
	private void retire(Pending publication, PublicationDenial reason) {
		publication.recipients.forEach(recipient -> unavailable(recipient, reason));
		publication.recipients.clear();
	}
	private void unavailable(Recipient recipient, PublicationDenial reason) {
		try { if (recipient.enrolled()) recipient.unavailable(reason); }
		catch (RuntimeException disconnected) { /* One failed transport cannot prevent cleanup of its peers. */ }
	}
}
