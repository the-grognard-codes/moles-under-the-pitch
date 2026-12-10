package com.fumbbl.ffb.server.local;

import com.fumbbl.ffb.server.match.AuthenticatedPrincipal;
import com.fumbbl.ffb.server.match.MatchService;
import com.fumbbl.ffb.server.match.PublicMatchView;
import com.fumbbl.ffb.server.match.SetupApplication;
import com.fumbbl.ffb.server.match.V2MatchAccess;
import com.fumbbl.ffb.server.match.V2PublicationAuthorization;

import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonValue;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Live v2 match viewers and their best-effort, recipient-specific updates. Runs on the protocol worker. */
final class ActiveMatchPublisher {
	private final BrowserRequestTiming timing = new BrowserRequestTiming();
	private final V2MatchAccess access;
	private final SetupApplication setup;
	private final PublicationDelivery delivery;
	private final Map<BrowserConnection, Viewer> viewers = new LinkedHashMap<>();
	private final MatchRepairNotices repairs;
	private final MatchDriftReports drift;
	private final Set<BrowserConnection> coachChanges = new HashSet<>();
	private final Set<BrowserConnection> liveTranscriptConnections = new HashSet<>();

	ActiveMatchPublisher(V2MatchAccess access, SetupApplication setup) {
		this(access, setup, new PublicationDelivery(access));
	}

	ActiveMatchPublisher(V2MatchAccess access, SetupApplication setup, PublicationDelivery delivery) {
		this(access, setup, delivery, new MatchDriftReports(System::nanoTime));
	}

	ActiveMatchPublisher(V2MatchAccess access, SetupApplication setup, PublicationDelivery delivery, MatchDriftReports drift) {
		this.access = access;
		this.setup = setup;
		this.delivery = delivery;
		this.repairs = new MatchRepairNotices(access);
		this.drift = drift;
	}

	JsonObject watch(BrowserConnection connection, AuthenticatedPrincipal principal,
		String matchId, String requestId) throws SQLException {
		return watch(connection, principal, matchId, requestId, false);
	}

	JsonObject watch(BrowserConnection connection, AuthenticatedPrincipal principal,
		String matchId, String requestId, boolean changes) throws SQLException {
		Viewer previous = viewers.get(connection);
		if (changes && previous != null && previous.spectatorDelivery && previous.matchId.equals(matchId)
			&& previous.principal == principal && previous.terminalRevision >= 0) {
			// Live watch ends at full time. A deferred viewer may still read the public terminal record.
			try { access.spectatorTranscript(principal, matchId); }
			catch (MatchService.Failure denied) {
				remove(connection);
				throw denied;
			}
			try {
				JsonObject page = setup.usesCompactStorage(matchId)
					? setup.authorizedTranscriptPage(matchId, previous.terminalRevision, 1, () -> access.spectatorTranscript(principal, matchId))
					: setup.transcriptPage(matchId, previous.terminalRevision, 1);
				if (page != null && page.get("records") instanceof JsonArray records && records.size() == 1
					&& records.get(0) instanceof JsonObject record && record.get("state") instanceof JsonObject state
					&& matchId.equals(state.getString("matchId", "")) && state.getInt("revision", -1) == previous.terminalRevision
					&& "FULL_TIME".equals(state.getString("phase", ""))) {
					return spectatorSnapshot(requestId, new PublicMatchView().live(state, "spectator"), previous);
				}
			} catch (MatchService.Failure denied) {
				remove(connection);
				throw denied;
			} catch (RuntimeException unavailable) {
				// An unreadable terminal record leaves no public snapshot.
			}
			remove(connection);
			throw new MatchService.Failure("VIEW_UNAVAILABLE");
		}
		try { access.spectatorSnapshot(principal, matchId); }
		catch (MatchService.Failure denied) {
			authorizationDenied(connection, matchId, V2PublicationAuthorization.Audience.SPECTATOR, denied.code);
			throw denied;
		}
		JsonObject view = setup.spectatorView(matchId);
		enroll(connection, new Viewer(principal, matchId, true));
		Viewer viewer = viewers.get(connection);
		viewer.spectatorDelivery = changes && liveTranscriptConnections.contains(connection) && setup.supportsSpectatorChanges(matchId);
		return spectatorSnapshot(requestId, view, viewer);
	}

	private JsonObject spectatorSnapshot(String requestId, JsonObject view, Viewer viewer) {
		JsonObject response = state(requestId, view);
		if (viewer.spectatorDelivery) {
			response.add("spectatorChanges", true);
			try {
				JsonValue watermark = view.get("chatWatermark");
				response.add("chatTotal", watermark == null ? setup.chatWatermark(viewer.matchId) : watermark.asInt());
			} catch (SQLException | RuntimeException unavailable) {
				// A repair without a watermark prompts a bounded chat read.
			}
		}
		return response;
	}

	void sendWatchSnapshot(BrowserConnection connection, String matchId, JsonObject response, int repairBase) throws SQLException {
		LiveMatchTranscript transcript = transcript(matchId, response.get("state").asObject());
		Viewer viewer = viewers.get(connection);
		if (!viewer.spectatorDelivery) {
			sendState(connection, response, transcript);
			return;
		}
		var target = new V2PublicationAuthorization.Target(viewer.principal, viewer.audience());
		try {
			var grant = access.publication(matchId, V2PublicationAuthorization.Family.STATE, List.of(target));
			boolean current = sendRepairOrState(connection, repairBase, response, transcript, () -> access.publicationRole(grant, target, 0));
			repairs.remove(connection);
			if (current && viewer.terminalRevision >= 0) remove(connection);
		} catch (MatchService.Failure denied) {
			remove(connection);
			throw denied;
		} catch (V2MatchAccess.PublicationDeferred deferred) {
			if (viewer.terminalRevision < 0) remove(connection);
			throw new MatchService.Failure("RATE_LIMITED");
		} catch (SQLException unavailable) {
			if (viewer.terminalRevision < 0) remove(connection);
			throw unavailable;
		}
	}

	void enrollPlayer(BrowserConnection connection, AuthenticatedPrincipal principal, String matchId) {
		enroll(connection, new Viewer(principal, matchId, false));
	}

	void enrollComputer(BrowserConnection connection, String matchId, boolean supportsProbes) {
		enroll(connection, new Viewer(null, matchId, false, supportsProbes, new Object()));
	}

	boolean supportsComputerProbes(BrowserConnection connection, String matchId) {
		Viewer viewer = viewers.get(connection);
		return viewer != null && viewer.supportsProbes && viewer.matchId.equals(matchId);
	}

	private void enroll(BrowserConnection connection, Viewer viewer) {
		if (!viewers.containsKey(connection) && viewers.size() >= V2PublicationAuthorization.MAX_TARGETS) throw new MatchService.Failure("VIEW_UNAVAILABLE");
		Viewer previous = viewers.get(connection);
		if (previous != null && previous.principal == viewer.principal && previous.spectator == viewer.spectator && previous.matchId.equals(viewer.matchId)) {
			viewer = new Viewer(viewer.principal, viewer.matchId, viewer.spectator, viewer.supportsProbes, previous.enrollment);
			viewer.coachDelivery = previous.coachDelivery;
		}
		viewers.put(connection, viewer);
		drift.select(connection, viewer.matchId, viewer.spectator);
	}

	void remove(BrowserConnection connection) {
		viewers.remove(connection);
		repairs.remove(connection);
	}


	void authorizationDenied(BrowserConnection connection, String matchId, V2PublicationAuthorization.Audience audience, String code) {
		Viewer viewer = viewers.get(connection);
		if (viewer == null || !viewer.matchId.equals(matchId)) return;
		if ("AUTHENTICATION_REQUIRED".equals(code)
			|| (viewer.audience() == audience && ("AUTHORIZATION".equals(code) || "NOT_FOUND".equals(code)))) {
			remove(connection);
		}
	}

	void liveTranscript(BrowserConnection connection, boolean enabled) {
		coachChanges.remove(connection);
		Viewer viewer = viewers.get(connection);
		if (viewer != null) {
			viewer.coachDelivery = false;
			viewer.spectatorDelivery = false;
		}
		if (enabled) liveTranscriptConnections.add(connection);
		else liveTranscriptConnections.remove(connection);
	}

	void sendCoachSnapshot(BrowserConnection connection, String matchId, JsonObject response, LiveMatchTranscript transcript, int repairBase) {
		if ("ACCEPTED".equals(response.getString("code", "")) && enrollCoachChanges(connection, matchId)) {
			response.add("coachChanges", true);
			try {
				JsonValue watermark = response.get("state").asObject().get("chatWatermark");
				response.set("chatTotal", watermark == null ? setup.chatWatermark(matchId) : watermark.asInt());
			} catch (SQLException | RuntimeException unavailable) {
				// The client reads from its own chat cursor when the watermark is unavailable.
			}
		}
		sendRepairOrState(connection, repairBase, response, transcript, () -> { });
		if ("ACCEPTED".equals(response.getString("code", ""))) repairs.remove(connection);
	}

	/** A partial repair keeps a terminal spectator enrolled until the current status is delivered. */
	private boolean sendRepairOrState(BrowserConnection connection, int base, JsonObject response, LiveMatchTranscript transcript, Runnable admission) {
		if (base >= 0 && (response.getBoolean("spectatorChanges", false) || response.getBoolean("coachChanges", false))) {
			JsonObject page;
			try { page = setup.repairPage(base, response.get("state").asObject()); }
			catch (RuntimeException unavailable) { page = null; }
			if (page != null) {
				var repair = new JsonObject(response).remove("state").set("type", "matchRepair").add("page", page);
				if (repair.toString().getBytes(StandardCharsets.UTF_8).length + 16 <= BrowserMatchTransport.MAX_LIVE_TRANSCRIPT_BYTES) {
					send(connection, repair, admission);
					return !page.get("offer").isNull();
				}
			}
		}
		sendState(connection, response, transcript, admission, true);
		return true;
	}

	void enableCoachChanges(BrowserConnection connection) { coachChanges.add(connection); }

	boolean usesLiveTranscript(BrowserConnection connection) { return liveTranscriptConnections.contains(connection); }

	boolean usesCoachChanges(BrowserConnection connection) { return coachChanges.contains(connection); }

	boolean enrollCoachChanges(BrowserConnection connection, String matchId) {
		Viewer viewer = viewers.get(connection);
		if (!usesCoachChanges(connection) || viewer == null || viewer.audience() != V2PublicationAuthorization.Audience.PLAYER
			|| !viewer.matchId.equals(matchId)) return false;
		if (viewer.coachDelivery || setup.supportsCoachChanges(matchId)) viewer.coachDelivery = true;
		return viewer.coachDelivery;
	}

	void disconnect(BrowserConnection connection) {
		remove(connection);
		liveTranscript(connection, false);
		drift.disconnect(connection);
	}

	LiveMatchTranscript transcript(String matchId, JsonObject state) {
		return new LiveMatchTranscript(setup, matchId, state);
	}

	void sendState(BrowserConnection connection, JsonObject response, LiveMatchTranscript transcript) {
		sendState(connection, response, transcript, () -> { }, true);
	}
	void acknowledgeCommit(BrowserConnection connection, JsonObject response, LiveMatchTranscript transcript) {
		Viewer viewer = viewers.get(connection);
		if (viewer == null || !viewer.coachDelivery) {
			sendState(connection, response, transcript);
			return;
		}
		V2PublicationAuthorization.Target target = new V2PublicationAuthorization.Target(viewer.principal, viewer.audience());
		try {
			var grant = access.publication(viewer.matchId, V2PublicationAuthorization.Family.STATE, List.of(target));
			Runnable admission = () -> {
				String currentRole = access.publicationRole(grant, target, 0);
				if (!currentRole.equals(response.get("state").asObject().getString("callerRole", "")))
					throw new MatchService.Failure("VIEW_UNAVAILABLE");
			};
			admission.run();
			sendCoachChange(connection, response, transcript, admission);
		} catch (SQLException | V2MatchAccess.PublicationDeferred | MatchService.Failure unavailable) {
			// The move is durable. Its receipt can settle the intent without disclosing the board or role.
			send(connection, new JsonObject().add("type", "coachReceipt").add("requestId", response.get("requestId"))
				.add("code", "ACCEPTED"));
		}
	}

	void sendCoachChange(BrowserConnection connection, JsonObject response, LiveMatchTranscript transcript, Runnable admission) {
		try (var ignored = timing.span(BrowserRequestTiming.Phase.LIVE_DELIVERY)) {
			JsonObject state = response.get("state").asObject();
			var record = transcript.publicRecord(drift.enabled(connection));
			JsonObject offer = transcript.offer(response, state);
			String encoded = offer.toString();
			if (encoded.getBytes(StandardCharsets.UTF_8).length > BrowserMatchTransport.MAX_LIVE_TRANSCRIPT_BYTES) {
				encoded = offer.set("patch", JsonValue.NULL).toString();
			}
			String mandatory = encoded;
			timing.reply(connection, response, () -> {
				admission.run();
				connection.sendWithOptionalPredecessor(record == null ? null : record.text(), mandatory);
				noteKeyframe(connection, state.getString("matchId", ""), transcript, record);
			});
		}
	}

	private void noteKeyframe(BrowserConnection connection, String matchId, LiveMatchTranscript transcript,
		LiveMatchTranscript.ChangeFrame frame) {
		if (frame != null && frame.keyframe()) drift.published(connection, matchId, transcript.revision());
	}
	private void sendState(BrowserConnection connection, JsonObject response, LiveMatchTranscript transcript, Runnable admission, boolean transcriptReserved) {
		if (transcriptReserved && liveTranscriptConnections.contains(connection) && "ACCEPTED".equals(response.getString("code", ""))
			&& response.get("state") != null && response.get("state").isObject()) {
			String frame;
			try (BrowserRequestTiming.Scope ignored = timing.span(BrowserRequestTiming.Phase.RESPONSE_SERIALIZE)) { frame = transcript.frame(response.get("state").asObject()); }
			if (frame != null) {
				String mandatory;
				try (BrowserRequestTiming.Scope ignored = timing.span(BrowserRequestTiming.Phase.RESPONSE_SERIALIZE)) { mandatory = response.set("version", 2).toString(); }
				timing.reply(connection, response, () -> { admission.run(); connection.sendWithOptionalPredecessor(frame, mandatory); });
				return;
			}
		}
		send(connection, response, admission);
	}

	int spectatorCount(String matchId) {
		int count = 0;
		for (Viewer viewer : viewers.values()) if (viewer.spectator && matchId.equals(viewer.matchId)) count++;
		return count;
	}

	boolean hasPending() { return delivery.hasPending() || repairs.hasPending(); }

	void retryPublications() {
		delivery.retry();
		repairs.retry();
	}

	/** Publish a match-local stop through the same bounded, locally authorized delivery path. */
	void publishStopped(String matchId, BrowserConnection source, String code) {
		if (!"MATCH_SIZE_LIMIT".equals(code) && !"MATCH_QUARANTINED".equals(code)) return;
		List<PublicationDelivery.Recipient> targets = new ArrayList<>();
		for (Recipient recipient : recipients(matchId, source, false)) targets.add(new DeliveryRecipient(recipient) {
			@Override public void send(V2PublicationAuthorization.Snapshot authorization, int slot) {
				access.publicationRole(authorization, target(), slot);
				ActiveMatchPublisher.this.send(recipient.connection, setup.failure(null, code),
					() -> access.publicationRole(authorization, target(), slot));
			}
		});
		delivery.publish(matchId, V2PublicationAuthorization.Family.STATE, targets, 256);
	}

	/**
	 * Best-effort broadcast using the current worker-local enrollment. Successful watch and match requests
	 * authorize enrollment. Observed authorization denials and provider revocations remove it.
	 */
	void publishPlacement(String matchId, BrowserConnection source, JsonObject placement) {
		if (placement == null) return;
		List<Recipient> recipients = recipients(matchId, source, false);
		if (recipients.isEmpty()) return;
		try (BrowserRequestTiming.Scope ignored = timing.span(BrowserRequestTiming.Phase.PUBLICATION)) {
			String frame = placement.toString();
			for (Recipient recipient : recipients) {
				try {
					access.requireStagedPublication(recipient.target);
					recipient.connection.send(frame);
				} catch (V2MatchAccess.PublicationDeferred budgetSpent) {
					// The next stage message, confirm or reload repairs a missed placement.
					return;
				} catch (MatchService.Failure unauthorized) {
					unavailable(recipient);
				} catch (RuntimeException disconnected) {
					disconnect(recipient.connection);
				}
			}
		}
	}

	void publishChat(String matchId, BrowserConnection source, JsonObject page) {
		String retainedPage = page.toString();
		List<PublicationDelivery.Recipient> targets = new ArrayList<>();
		for (Recipient recipient : recipients(matchId, source, true)) targets.add(new DeliveryRecipient(recipient) {
			@Override public boolean enrolled() {
				Viewer current = viewers.get(recipient.connection);
				return current != null && current.enrollment == recipient.viewer.enrollment;
			}
			@Override public void send(V2PublicationAuthorization.Snapshot authorization, int slot) {
				access.publicationRole(authorization, target(), slot);
				ActiveMatchPublisher.this.send(recipient.connection, new JsonObject().add("type", "matchChat").add("requestId", JsonValue.NULL)
					.add("code", "ACCEPTED").add("matchId", matchId).add("duplicate", false).add("page", JsonObject.readFrom(retainedPage)),
					() -> access.publicationRole(authorization, target(), slot));
			}
		});
		delivery.publish(matchId, V2PublicationAuthorization.Family.CHAT, targets, retainedPage.length());
	}

	void publish(String matchId, BrowserConnection source, JsonObject publicState) {
		publish(matchId, source, publicState, transcript(matchId, publicState));
	}

	void publish(String matchId, BrowserConnection source, JsonObject publicState, LiveMatchTranscript transcript) {
		publish(matchId, source, publicState, transcript, null);
	}

	void publishAbandonment(String matchId, JsonObject homeState, JsonObject awayState) {
		publish(matchId, null, homeState, transcript(matchId, homeState), awayState.toString());
	}

	private void publish(String matchId, BrowserConnection source, JsonObject publicState, LiveMatchTranscript transcript,
		String retainedAbandonedAwayState) {
		List<Recipient> recipients = recipients(matchId, source, false);
		boolean terminal = "FULL_TIME".equals(publicState.getString("phase", ""));
		PublicMatchView projection = new PublicMatchView();
		boolean spectators = recipients.stream().anyMatch(r -> r.viewer.spectator);
		boolean spectatorChanges = !terminal && recipients.stream().anyMatch(r -> r.viewer.spectatorDelivery);
		boolean keyframes = transcript.keyframeRevision() && recipients.stream()
			.anyMatch(r -> (r.viewer.coachDelivery || r.viewer.spectatorDelivery) && drift.enabled(r.connection));
		SpectatorFrames spectator;
		String terminalHomeState;
		String terminalAwayState;
		String retainedAbandonedHomeState;
		try (var ignored = timing.span(BrowserRequestTiming.Phase.LIVE_DELIVERY)) {
			spectator = spectators ? new SpectatorFrames(projection.live(publicState, "spectator")) : null;
			terminalHomeState = terminal ? projection.live(publicState, "home").toString() : "";
			terminalAwayState = terminal ? projection.live(publicState, "away").toString() : "";
			retainedAbandonedHomeState = retainedAbandonedAwayState == null ? "" : publicState.toString();
		}
		boolean liveTranscript = recipients.stream()
			.anyMatch(recipient -> liveTranscriptConnections.contains(recipient.connection));
		List<PublicationDelivery.Recipient> targets = new ArrayList<>();
		for (Recipient recipient : recipients) {
			if (terminal && recipient.viewer.spectatorDelivery) recipient.viewer.terminalRevision = publicState.getInt("revision", -1);
			boolean transcriptReserved = liveTranscriptConnections.contains(recipient.connection);
			targets.add(new DeliveryRecipient(recipient) {
				@Override public boolean repairOnReadFailure() { return recipient.viewer.coachDelivery || recipient.viewer.spectatorDelivery; }
				@Override public void discarded(boolean replaced) {
					if (!repairOnReadFailure()) {
						if (!replaced) unavailable();
						return;
					}
					scheduleRepair(recipient);
				}
				@Override public void send(V2PublicationAuthorization.Snapshot authorization, int slot) throws SQLException {
					String role = access.publicationRole(authorization, target(), slot);
					if (recipient.viewer.spectator) {
						try (var ignored = timing.span(BrowserRequestTiming.Phase.LIVE_DELIVERY)) {
							boolean viewerKeyframes = keyframes && drift.enabled(recipient.connection);
							if (recipient.viewer.spectatorDelivery && !terminal) {
								var change = spectator.change(transcript, viewerKeyframes);
								if (change == null) delayed(authorization, slot, V2PublicationAuthorization.Family.STATE);
								else {
									access.publicationRole(authorization, target(), slot);
									recipient.connection.send(change.text());
									noteKeyframe(recipient.connection, matchId, transcript, change);
								}
							} else {
								var change = recipient.viewer.spectatorDelivery && viewerKeyframes ? spectator.change(transcript, true) : null;
								boolean framed = change != null && change.keyframe();
								String history = framed ? change.text() : transcriptReserved && liveTranscriptConnections.contains(recipient.connection)
									? transcript.frame(spectator.view) : null;
								String snapshot = spectator.snapshot();
								access.publicationRole(authorization, target(), slot);
								if (history != null) recipient.connection.sendWithOptionalPredecessor(history, snapshot);
								else recipient.connection.send(snapshot);
								if (framed) noteKeyframe(recipient.connection, matchId, transcript, change);
							}
						}
						if (terminal) remove(recipient.connection);
					} else if (recipient.viewer.coachDelivery) {
						JsonObject response;
						if (terminal) response = state(null, JsonObject.readFrom("home".equals(role) ? terminalHomeState : terminalAwayState));
						else if (retainedAbandonedAwayState != null) response = state(null,
							JsonObject.readFrom("away".equals(role) ? retainedAbandonedAwayState : retainedAbandonedHomeState));
						else response = setup.residentPublication(matchId, role, false);
						if (response == null) {
							delayed(authorization, slot, V2PublicationAuthorization.Family.STATE);
							return;
						}
						response.set("requestId", JsonValue.NULL);
						sendCoachChange(recipient.connection, response, transcript, () -> access.publicationRole(authorization, target(), slot));
						if (terminal) remove(recipient.connection);
					} else if (terminal) {
						String snapshot = "home".equals(role) ? terminalHomeState : terminalAwayState;
						JsonObject state = JsonObject.readFrom(snapshot);
						sendState(recipient.connection, state(null, state), transcript, () -> access.publicationRole(authorization, target(), slot), transcriptReserved);
						remove(recipient.connection);
					} else if (retainedAbandonedAwayState != null) {
						JsonObject state = JsonObject.readFrom("away".equals(role) ? retainedAbandonedAwayState : retainedAbandonedHomeState);
						sendState(recipient.connection, state(null, state), transcript,
							() -> access.publicationRole(authorization, target(), slot), transcriptReserved);
					} else {
						JsonObject load = new JsonObject().add("version", 1).add("type", "setup")
							.add("operation", "load").add("requestId", "broadcast").add("matchId", matchId);
						JsonObject response = setup.publishedState(matchId, role, recipient.viewer.principal == null);
						if (response == null) response = recipient.viewer.principal == null
							? setup.handleComputerWithOutcome(role, load).response() : setup.handle(role, load);
						if (!recipient.viewer.supportsProbes) response.remove("storageGeneration");
						if (response.get("state") instanceof JsonObject view) projection.carryChatWatermark(publicState, view);
						response.set("requestId", JsonValue.NULL);
						sendState(recipient.connection, response, transcript, () -> access.publicationRole(authorization, target(), slot), transcriptReserved);
					}
				}
			});
		}
		int reservation;
		try (var ignored = timing.span(BrowserRequestTiming.Phase.LIVE_DELIVERY)) {
			int retainedCharacters = (spectator == null ? 0 : spectator.reservation(spectatorChanges, keyframes))
				+ terminalHomeState.length() + terminalAwayState.length() + retainedAbandonedHomeState.length()
				+ (retainedAbandonedAwayState == null ? 0 : retainedAbandonedAwayState.length());
			reservation = retainedCharacters + Math.max(transcript.retainedCharacters(),
				(liveTranscript ? BrowserMatchTransport.MAX_LIVE_TRANSCRIPT_BYTES : 0)
				+ (spectatorChanges || keyframes || recipients.stream().anyMatch(r -> r.viewer.coachDelivery)
					? 2 * BrowserMatchTransport.MAX_LIVE_TRANSCRIPT_BYTES : 0)
				+ (keyframes ? BrowserMatchTransport.MAX_LIVE_TRANSCRIPT_BYTES : 0));
		}
		delivery.publish(matchId, V2PublicationAuthorization.Family.STATE, targets, reservation);
	}

	/** Shared immutable public input; history reads and encoding wait for the first authorized recipient. */
	private final class SpectatorFrames {
		private final JsonObject view;
		private String snapshot;
		private LiveMatchTranscript.ChangeFrame change;
		private LiveMatchTranscript.ChangeFrame keyframedChange;
		private boolean loaded;
		private boolean loadedKeyframe;

		SpectatorFrames(JsonObject view) { this.view = view; }

		LiveMatchTranscript.ChangeFrame change(LiveMatchTranscript transcript, boolean keyframe) {
			if (keyframe) {
				if (!loadedKeyframe) {
					keyframedChange = transcript.spectatorChange(view, true);
					loadedKeyframe = true;
				}
				return keyframedChange;
			}
			if (!loaded) {
				change = transcript.spectatorChange(view, false);
				loaded = true;
			}
			return change;
		}

		String snapshot() {
			if (snapshot == null) snapshot = state(null, view).add("version", 2).toString();
			return snapshot;
		}

		int reservation(boolean changes, boolean keyframes) {
			int length = view.toString().length();
			return 2 * length + 128 + ((changes ? 1 : 0) + (keyframes ? 1 : 0)) * BrowserMatchTransport.MAX_LIVE_TRANSCRIPT_BYTES;
		}
	}

	private abstract class DeliveryRecipient implements PublicationDelivery.Recipient {
		private final Recipient recipient;
		DeliveryRecipient(Recipient recipient) { this.recipient = recipient; }
		@Override public boolean enrolled() { return viewers.get(recipient.connection) == recipient.viewer; }
		@Override public V2PublicationAuthorization.Target target() { return recipient.target; }
		@Override public void unavailable() { ActiveMatchPublisher.this.unavailable(recipient); }
		@Override public void delayed(V2PublicationAuthorization.Snapshot authorization, int slot, V2PublicationAuthorization.Family family) {
			sendDelayed(recipient, authorization, slot, family);
		}
	}

	private void scheduleRepair(Recipient recipient) {
		repairs.schedule(new MatchRepairNotices.Notice(recipient.viewer.matchId, recipient.connection, recipient.target, () -> {
			Viewer current = viewers.get(recipient.connection);
			return current != null && current.enrollment == recipient.viewer.enrollment;
		}, (grant, slot) -> sendDelayed(recipient, grant, slot, V2PublicationAuthorization.Family.STATE),
			() -> unavailable(recipient)));
	}

	private void sendDelayed(Recipient recipient, V2PublicationAuthorization.Snapshot grant, int slot, V2PublicationAuthorization.Family family) {
		access.publicationRole(grant, recipient.target, slot);
		send(recipient.connection, new JsonObject().add("type", "publicationDelayed").add("requestId", JsonValue.NULL)
			.add("code", "PUBLICATION_DELAYED").add("matchId", recipient.viewer.matchId).add("family", family.name()),
			() -> access.publicationRole(grant, recipient.target, slot));
	}

	private record Recipient(BrowserConnection connection, Viewer viewer, V2PublicationAuthorization.Target target) { }
	private List<Recipient> recipients(String matchId, BrowserConnection source, boolean chat) {
		List<Recipient> recipients = new ArrayList<>();
		for (Map.Entry<BrowserConnection, Viewer> entry : viewers.entrySet()) {
			Viewer viewer = entry.getValue();
			if (entry.getKey() == source || !matchId.equals(viewer.matchId) || chat && viewer.principal == null) continue;
			recipients.add(new Recipient(entry.getKey(), viewer, new V2PublicationAuthorization.Target(viewer.principal, viewer.audience())));
		}
		return recipients;
	}
	private void unavailable(Recipient recipient) {
		remove(recipient.connection);
		try { send(recipient.connection, new JsonObject().add("type", "error").add("requestId", JsonValue.NULL).add("code", "VIEW_UNAVAILABLE")); }
		catch (RuntimeException disconnected) { /* One disconnected recipient cannot undo delivery to its peers. */ }
	}

	private JsonObject state(String requestId, JsonObject view) {
		return new JsonObject().add("type", "setupState")
			.add("requestId", requestId == null ? JsonValue.NULL : JsonValue.valueOf(requestId))
			.add("code", "ACCEPTED").add("duplicate", false).add("state", view);
	}

	private void send(BrowserConnection connection, JsonObject response) {
		send(connection, response, () -> { });
	}
	private void send(BrowserConnection connection, JsonObject response, Runnable admission) {
		String message;
		try (BrowserRequestTiming.Scope ignored = timing.span(BrowserRequestTiming.Phase.RESPONSE_SERIALIZE)) { message = response.set("version", 2).toString(); }
		timing.reply(connection, response, () -> { admission.run(); connection.send(message); });
	}

	private static final class Viewer {
		final AuthenticatedPrincipal principal;
		final String matchId;
		final boolean spectator;
		final Object enrollment;
		final boolean supportsProbes;
		boolean coachDelivery;
		boolean spectatorDelivery;
		int terminalRevision = -1;
		Viewer(AuthenticatedPrincipal principal, String matchId, boolean spectator) {
			this(principal, matchId, spectator, false, new Object());
		}
		Viewer(AuthenticatedPrincipal principal, String matchId, boolean spectator, boolean supportsProbes, Object enrollment) {
			this.supportsProbes = supportsProbes;
			this.enrollment = enrollment;
			this.principal = principal;
			this.matchId = matchId;
			this.spectator = spectator;
		}

		V2PublicationAuthorization.Audience audience() {
			if (spectator) return V2PublicationAuthorization.Audience.SPECTATOR;
			return principal == null ? V2PublicationAuthorization.Audience.COMPUTER : V2PublicationAuthorization.Audience.PLAYER;
		}
	}
}
