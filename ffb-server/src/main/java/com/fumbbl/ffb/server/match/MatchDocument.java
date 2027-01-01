package com.fumbbl.ffb.server.match;

/** Versioned durable preparation document. Membership, rather than a credential label, assigns roles. */
public final class MatchDocument {
	public enum Lifecycle { WAITING_FOR_OPPONENT, AWAITING_SETUP, ACTIVATED, COMPLETED }
	public final String matchId, intendedOpponent;
	public final int documentVersion;
	public final Lifecycle lifecycle;
	public final Member home, away;
	/** Absent only for the original exhibition envelopes. */
	final MatchConfiguration configuration;
	public final java.util.Map<String, Request> requests;
	/** Private, durable terminal result. It is deliberately absent from public match projections. */
	final CompletedMatch completion;
	public final ComputerCoach computer;
	public MatchDocument(String matchId, int documentVersion, String intendedOpponent, Lifecycle lifecycle, Member home, Member away) { this(matchId,documentVersion,intendedOpponent,lifecycle,home,away,new java.util.LinkedHashMap<String,Request>()); }
	public MatchDocument(String matchId, int documentVersion, String intendedOpponent, Lifecycle lifecycle, Member home, Member away, java.util.Map<String,Request> requests) {
		this(matchId, documentVersion, intendedOpponent, lifecycle, home, away, requests, null);
	}
	public MatchDocument(String matchId, int documentVersion, String intendedOpponent, Lifecycle lifecycle, Member home, Member away, java.util.Map<String,Request> requests, CompletedMatch completion) {
		this(matchId, documentVersion, intendedOpponent, lifecycle, home, away, requests, completion, null);
	}
	public MatchDocument(String matchId, int documentVersion, String intendedOpponent, Lifecycle lifecycle, Member home, Member away, java.util.Map<String,Request> requests, CompletedMatch completion, ComputerCoach computer) {
		this(matchId, documentVersion, intendedOpponent, lifecycle, home, away, requests, completion, computer, null);
	}
	private MatchDocument(String matchId, int documentVersion, String intendedOpponent, Lifecycle lifecycle, Member home,
		Member away, java.util.Map<String,Request> requests, CompletedMatch completion, ComputerCoach computer, MatchConfiguration configuration) {
		this.configuration = configuration;
		if (configuration != null) {
			configuration.competition().verify(home.team);
			if (away != null) configuration.competition().verify(away.team);
		}
		this.matchId=matchId; this.documentVersion=documentVersion; this.intendedOpponent=intendedOpponent; this.lifecycle=lifecycle; this.home=home; this.away=away;
		this.requests=java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<String,Request>(requests));
		this.completion=completion;
		this.computer=computer;
	}
	MatchDocument configured(MatchConfiguration selection) {
		if (configuration != null) throw new IllegalStateException("Already configured");
		return new MatchDocument(matchId, documentVersion, intendedOpponent, lifecycle, home, away, requests, completion, computer, selection);
	}
	public MatchDocument withComputer(ComputerCoach coach) {
		return new MatchDocument(matchId, documentVersion, intendedOpponent, lifecycle, home, away, requests, completion, coach, configuration);
	}
	public MatchDocument completed(CompletedMatch result) {
		if (lifecycle != Lifecycle.ACTIVATED || documentVersion != 3) throw new IllegalStateException("Match is not activated");
		return new MatchDocument(matchId, 4, intendedOpponent, Lifecycle.COMPLETED, home, away, requests, result, computer, configuration);
	}
	public MatchDocument joined(Member opponent, String requestKey, String fingerprint) {
		if (away != null) throw new IllegalStateException("Seat occupied");
		java.util.Map<String,Request> next=new java.util.LinkedHashMap<String,Request>(requests); next.put(requestKey,new Request(fingerprint));
		return new MatchDocument(matchId, documentVersion + 1, intendedOpponent, Lifecycle.AWAITING_SETUP, home, opponent,next, null, computer, configuration);
	}
	public MatchDocument activated(String requestKey, String fingerprint) {
		if (away == null || lifecycle != Lifecycle.AWAITING_SETUP) throw new IllegalStateException("Match is not ready");
		java.util.Map<String,Request> next=new java.util.LinkedHashMap<String,Request>(requests); next.put(requestKey,new Request(fingerprint));
		return new MatchDocument(matchId, documentVersion + 1, intendedOpponent, Lifecycle.ACTIVATED, home, away,next, null, computer, configuration);
	}
	String roleOf(String owner) {
		if (owner.equals(home.owner)) return "home";
		return away != null && owner.equals(away.owner) ? "away" : null;
	}

	public Request request(String owner,String requestId) { return requests.get(owner + "\n" + requestId); }
	public static final class Request { public final String fingerprint; public Request(String fingerprint){this.fingerprint=fingerprint;} }
	public static final class Member {
		public final String role, owner;
		public final FrozenTeam team;
		public Member(String role, String owner, FrozenTeam team) { this.role=role; this.owner=owner; this.team=team; }
	}
}
