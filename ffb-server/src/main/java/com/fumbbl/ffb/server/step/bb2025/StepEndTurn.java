package com.fumbbl.ffb.server.step.bb2025;

import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.HeatExhaustion;
import com.fumbbl.ffb.KnockoutRecovery;
import com.fumbbl.ffb.PlayerChoiceMode;
import com.fumbbl.ffb.PlayerState;
import com.fumbbl.ffb.ReRollSources;
import com.fumbbl.ffb.ReRolledActions;
import com.fumbbl.ffb.RulesCollection;
import com.fumbbl.ffb.SendToBoxReason;
import com.fumbbl.ffb.SkillUse;
import com.fumbbl.ffb.SoundId;
import com.fumbbl.ffb.TurnMode;
import com.fumbbl.ffb.Weather;
import com.fumbbl.ffb.dialog.DialogArgueTheCallParameter;
import com.fumbbl.ffb.dialog.DialogBriberyAndCorruptionParameter;
import com.fumbbl.ffb.dialog.DialogBribesParameter;
import com.fumbbl.ffb.dialog.DialogPlayerChoiceParameter;
import com.fumbbl.ffb.dialog.DialogSkillUseParameter;
import com.fumbbl.ffb.factory.IFactorySource;
import com.fumbbl.ffb.factory.MechanicsFactory;
import com.fumbbl.ffb.inducement.BriberyAndCorruptionAction;
import com.fumbbl.ffb.inducement.Inducement;
import com.fumbbl.ffb.inducement.InducementDuration;
import com.fumbbl.ffb.inducement.InducementPhase;
import com.fumbbl.ffb.inducement.InducementType;
import com.fumbbl.ffb.inducement.Prayer;
import com.fumbbl.ffb.inducement.Usage;
import com.fumbbl.ffb.json.UtilJson;
import com.fumbbl.ffb.kickoff.bb2025.KickoffResult;
import com.fumbbl.ffb.mechanics.GameMechanic;
import com.fumbbl.ffb.mechanics.Mechanic;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.GameResult;
import com.fumbbl.ffb.model.InducementSet;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.model.PlayerResult;
import com.fumbbl.ffb.model.Team;
import com.fumbbl.ffb.model.TeamResult;
import com.fumbbl.ffb.model.TurnData;
import com.fumbbl.ffb.model.ZappedPlayer;
import com.fumbbl.ffb.model.property.NamedProperties;
import com.fumbbl.ffb.model.skill.Skill;
import com.fumbbl.ffb.net.commands.ClientCommandArgueTheCall;
import com.fumbbl.ffb.net.commands.ClientCommandPlayerChoice;
import com.fumbbl.ffb.net.commands.ClientCommandUseInducement;
import com.fumbbl.ffb.net.commands.ClientCommandUseReRoll;
import com.fumbbl.ffb.net.commands.ClientCommandUseSkill;
import com.fumbbl.ffb.option.GameOptionBoolean;
import com.fumbbl.ffb.option.GameOptionId;
import com.fumbbl.ffb.option.UtilGameOption;
import com.fumbbl.ffb.report.ReportBribesRoll;
import com.fumbbl.ffb.report.ReportSecretWeaponBan;
import com.fumbbl.ffb.report.ReportSkillUse;
import com.fumbbl.ffb.report.bb2025.ReportArgueTheCallRoll;
import com.fumbbl.ffb.report.bb2025.ReportBriberyAndCorruptionReRoll;
import com.fumbbl.ffb.report.bb2025.ReportBrilliantCoachingReRollsLost;
import com.fumbbl.ffb.report.bb2025.ReportPrayerEnd;
import com.fumbbl.ffb.report.bb2025.ReportPumpUpTheCrowdReRollsLost;
import com.fumbbl.ffb.report.bb2025.ReportShowStarReRoll;
import com.fumbbl.ffb.report.bb2025.ReportShowStarReRollsLost;
import com.fumbbl.ffb.report.bb2025.ReportTurnEnd;
import com.fumbbl.ffb.server.DiceInterpreter;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.IServerJsonOption;
import com.fumbbl.ffb.server.factory.SequenceGeneratorFactory;
import com.fumbbl.ffb.server.factory.bb2025.PrayerHandlerFactory;
import com.fumbbl.ffb.server.mechanic.StateMechanic;
import com.fumbbl.ffb.server.net.ReceivedCommand;
import com.fumbbl.ffb.server.step.AbstractStep;
import com.fumbbl.ffb.server.step.StepAction;
import com.fumbbl.ffb.server.step.StepCommandStatus;
import com.fumbbl.ffb.server.step.StepId;
import com.fumbbl.ffb.server.step.StepParameter;
import com.fumbbl.ffb.server.step.StepParameterKey;
import com.fumbbl.ffb.server.step.UtilServerSteps;
import com.fumbbl.ffb.server.step.generator.EndGame;
import com.fumbbl.ffb.server.step.generator.Kickoff;
import com.fumbbl.ffb.server.step.generator.SequenceGenerator;
import com.fumbbl.ffb.server.step.generator.common.Inducement.SequenceParams;
import com.fumbbl.ffb.server.util.UtilServerDialog;
import com.fumbbl.ffb.server.util.UtilServerGame;
import com.fumbbl.ffb.server.util.UtilServerInducementUse;
import com.fumbbl.ffb.server.util.UtilServerTimer;
import com.fumbbl.ffb.util.ArrayTool;
import com.fumbbl.ffb.util.StringTool;
import com.fumbbl.ffb.util.UtilBox;
import com.fumbbl.ffb.util.UtilCards;
import com.fumbbl.ffb.util.UtilPlayer;

import com.eclipsesource.json.JsonObject;
import com.eclipsesource.json.JsonArray;
import com.eclipsesource.json.JsonValue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
/**
 * Step in any sequence to end a turn.
 * <p>
 * May push another sequence on the stack (endGame, startGame or kickoff)
 *
 * @author Kalimar
 */
@RulesCollection(RulesCollection.Rules.BB2025)
public class StepEndTurn extends AbstractStep {

	private Boolean fTouchdown;
	private Boolean fBribesChoiceHome;
	private Boolean fBribesChoiceAway;
	private Boolean fArgueTheCallChoiceHome;
	private Boolean fArgueTheCallChoiceAway;
	private Boolean useStarOfTheShow;
	// Present only between scoring and the drive transition. Off-turn scores have already switched the acting team.
	private Boolean touchdownTurnEndingHome;
	private boolean fNextSequencePushed;
	private boolean fRemoveUsedSecretWeapons;
	private boolean fNewHalf;
	private boolean fEndGame;
	private boolean fWithinSecretWeaponHandling;
	private int turnNr, half;
	private List<String> playerIdsNaturalOnes = new ArrayList<>();
	private Set<String> playerIdsFailedBribes = new HashSet<>();
	private Set<String> playerIdsArgued = new HashSet<>();
	private String touchdownPlayerId;
	// Missing on older checkpoints: retain their already-started phase ordering.
	private boolean sequentialSendOffs = true;
	private String sendOffPlayerId;
	private final Set<String> resolvedSendOffs = new HashSet<>();

	public StepEndTurn(GameState pGameState) {
		super(pGameState);
	}

	public StepId getId() {
		return StepId.END_TURN;
	}

	/**
	 * @return whether the ending team is home while a settled touchdown awaits the
	 * Star of the Show response, or null when there is no such pending offer
	 */
	public Boolean getHomeTurnEndingBeforeStarOfTheShow() {
		return useStarOfTheShow == null ? touchdownTurnEndingHome : null;
	}

	/** Whether a half-ending touchdown has settled and is still in drive cleanup. */
	public boolean isFinishingHalfAfterTouchdown() {
		return fNextSequencePushed && fNewHalf && Boolean.TRUE.equals(fTouchdown);
	}

	@Override
	public void start() {
		super.start();
		executeStep();
	}

	@Override
	public StepCommandStatus handleCommand(ReceivedCommand pReceivedCommand) {
		StepCommandStatus commandStatus = super.handleCommand(pReceivedCommand);
		if (commandStatus == StepCommandStatus.UNHANDLED_COMMAND) {
			Game game = getGameState().getGame();
			Team team = UtilServerSteps.checkCommandIsFromHomePlayer(getGameState(), pReceivedCommand) ? game.getTeamHome()
				: game.getTeamAway();
			boolean friendsWithTheRef = getGameState().getPrayerState().isFriendsWithRef(team);
			TurnData turnData = team == game.getTeamHome() ? game.getTurnDataHome() : game.getTurnDataAway();
			Optional<InducementType> briberyReRoll = turnData.getInducementSet().getInducementMapping().keySet()
				.stream().filter(key -> key.hasUsage(Usage.REROLL_ARGUE)).findFirst();
			boolean canUseReRoll = briberyReRoll.isPresent() && turnData.getInducementSet().hasUsesLeft(briberyReRoll.get());

			switch (pReceivedCommand.getId()) {
				case CLIENT_PLAYER_CHOICE:
					ClientCommandPlayerChoice playerChoiceCommand = (ClientCommandPlayerChoice) pReceivedCommand.getCommand();
					if (sequentialSendOffs && playerChoiceCommand.getPlayerChoiceMode() == PlayerChoiceMode.SECRET_WEAPON) {
                        if (!(game.getDialogParameter() instanceof DialogPlayerChoiceParameter offered)
                            || offered.getPlayerChoiceMode() != PlayerChoiceMode.SECRET_WEAPON
                            || !team.getId().equals(offered.getTeamId())
                            || playerChoiceCommand.getPlayerIds().length != 1
                            || !Arrays.asList(offered.getPlayerIds()).contains(playerChoiceCommand.getPlayerId())) break;
                        sendOffPlayerId = playerChoiceCommand.getPlayerId();
                        fWithinSecretWeaponHandling = true;
                        commandStatus = StepCommandStatus.EXECUTE_STEP;
                    } else if (playerChoiceCommand.getPlayerChoiceMode() == PlayerChoiceMode.BRIBERY_AND_CORRUPTION) {
						String playerId = playerChoiceCommand.getPlayerId();
						playerIdsNaturalOnes.clear();

						if (canUseReRoll && StringTool.isProvided(playerId)) {
							reRollArgue(team, friendsWithTheRef, playerId, turnData, briberyReRoll.get());
						}
						commandStatus = StepCommandStatus.EXECUTE_STEP;
					}
					break;
				case CLIENT_USE_RE_ROLL:
					ClientCommandUseReRoll useReRollCommand = (ClientCommandUseReRoll) pReceivedCommand.getCommand();
					if (useReRollCommand.getReRolledAction() == ReRolledActions.ARGUE_THE_CALL) {
                        if (playerIdsNaturalOnes.isEmpty()
                            || !(game.getDialogParameter() instanceof DialogBriberyAndCorruptionParameter offered)
                            || !team.getId().equals(offered.getTeamId())
                            || useReRollCommand.getReRollSource() != null
                                && (useReRollCommand.getReRollSource() != ReRollSources.BRIBERY_AND_CORRUPTION || !canUseReRoll)) break;
						String playerId = playerIdsNaturalOnes.get(0);
						playerIdsNaturalOnes.clear();

						if (useReRollCommand.getReRollSource() == ReRollSources.BRIBERY_AND_CORRUPTION && canUseReRoll) {
							reRollArgue(team, friendsWithTheRef, playerId, turnData, briberyReRoll.get());
						}

						commandStatus = StepCommandStatus.EXECUTE_STEP;
					}
					break;
				case CLIENT_ARGUE_THE_CALL:
					ClientCommandArgueTheCall argueTheCallCommand = (ClientCommandArgueTheCall) pReceivedCommand.getCommand();
					if (sequentialSendOffs) {
                        if (!(game.getDialogParameter() instanceof DialogArgueTheCallParameter offered)
                            || !team.getId().equals(offered.getTeamId()) || sendOffPlayerId == null
                            || argueTheCallCommand.getPlayerIds().length > 1
                            || Arrays.stream(argueTheCallCommand.getPlayerIds()).anyMatch(id -> !id.equals(sendOffPlayerId))) break;
                        playerIdsArgued.add(sendOffPlayerId);
                    }
                    argueTheCall(team, argueTheCallCommand.getPlayerIds(), friendsWithTheRef);
					fWithinSecretWeaponHandling = true;
					commandStatus = StepCommandStatus.EXECUTE_STEP;
					break;
				case CLIENT_USE_INDUCEMENT:
					ClientCommandUseInducement inducementCommand = (ClientCommandUseInducement) pReceivedCommand.getCommand();
					if (inducementCommand.getInducementType().hasUsage(Usage.AVOID_BAN)) {
						if (sequentialSendOffs) {
                            if (!(game.getDialogParameter() instanceof DialogBribesParameter offered)
                                || !team.getId().equals(offered.getTeamId()) || sendOffPlayerId == null
                                || inducementCommand.getPlayerIds().length > 1
                                || Arrays.stream(inducementCommand.getPlayerIds()).anyMatch(id -> !id.equals(sendOffPlayerId))) break;
                            if (inducementCommand.getPlayerIds().length == 0) playerIdsFailedBribes.add(sendOffPlayerId);
                        }
                        fWithinSecretWeaponHandling = true;
                        useSecretWeaponBribes(team, inducementCommand.getPlayerIds());
					}
					commandStatus = StepCommandStatus.EXECUTE_STEP;
					break;
				case CLIENT_USE_SKILL:
					ClientCommandUseSkill useSkillCommand = (ClientCommandUseSkill) pReceivedCommand.getCommand();
					Player<?> player = game.getPlayerById(useSkillCommand.getPlayerId());
					Skill skill = useSkillCommand.getSkill();
					if (player.hasUnused(skill) && skill.hasSkillProperty(NamedProperties.canGrantReRollAfterTouchdown)) {
						useStarOfTheShow = useSkillCommand.isSkillUsed();
						if (useStarOfTheShow) {
							player.markUsed(skill, game);
						}
						commandStatus = StepCommandStatus.EXECUTE_STEP;
					}
					break;
				default:
					break;
			}
		}
		if (commandStatus == StepCommandStatus.EXECUTE_STEP) {
			executeStep();
		}
		return commandStatus;
	}

	private void reRollArgue(Team team, boolean friendsWithTheRef, String playerId, TurnData turnData,
	                         InducementType briberyReRoll) {
		Inducement inducement = turnData.getInducementSet().getInducementMapping().get(briberyReRoll);
		inducement.setUses(inducement.getUses() + 1);
		turnData.getInducementSet().addInducement(inducement);
		getResult().addReport(new ReportBriberyAndCorruptionReRoll(team.getId(), BriberyAndCorruptionAction.USED));
		argueTheCall(team, new String[]{playerId}, friendsWithTheRef);
	}

	private void executeStep() {

		Game game = getGameState().getGame();
		boolean isHomeTurnEnding = touchdownTurnEndingHome == null ? game.isHomePlaying() : touchdownTurnEndingHome;
		Team endingTeam = isHomeTurnEnding ? game.getTeamHome() : game.getTeamAway();
		TurnData endingTurnData = isHomeTurnEnding ? game.getTurnDataHome() : game.getTurnDataAway();
		game.getFieldModel().clearMultiBlockTargets();
		UtilServerDialog.hideDialog(getGameState());
		getGameState().getPassState().reset();
		if (game.getTurnMode() == TurnMode.REGULAR || game.getTurnMode() == TurnMode.BLITZ) {
			getGameState().removeAdditionalAssist(endingTeam.getId());
			endingTurnData.setCheeringFansBlockAssist(getGameState().getAdditionalAssist(endingTeam.getId()));
			getGameState().resetStalling();
		}

		getGameState().resetShadowers();

		if (turnNr == 0) {
			// work around as UtilServer#startHalf is currently called before weapons are removed, and we need these values for sendToBoxReason
			turnNr = endingTurnData.getTurnNr();
			half = game.getHalf();
		}

		SequenceGeneratorFactory factory = game.getFactory(FactoryType.Factory.SEQUENCE_GENERATOR);
		Kickoff kickoffGenerator = (Kickoff) factory.forName(SequenceGenerator.Type.Kickoff.name());
		EndGame endGenerator = (EndGame) factory.forName(SequenceGenerator.Type.EndGame.name());
		MechanicsFactory mechanicsFactory = game.getFactory(FactoryType.Factory.MECHANIC);
		StateMechanic stateMechanic = (StateMechanic) mechanicsFactory.forName(Mechanic.Type.STATE.name());

		if (!fWithinSecretWeaponHandling) {

			if ((game.getTurnMode() == TurnMode.BLITZ) || (game.getTurnMode() == TurnMode.KICKOFF_RETURN)
				|| (game.getTurnMode() == TurnMode.PASS_BLOCK) || (game.getTurnMode() == TurnMode.ILLEGAL_SUBSTITUTION)
				|| game.getTurnMode() == TurnMode.SWARMING) {
				publishParameter(new StepParameter(StepParameterKey.END_TURN, true));
				getResult().setNextAction(StepAction.NEXT_STEP);
				return;
			}

			if (fTouchdown == null) {
				fTouchdown = UtilServerSteps.checkTouchdown(getGameState());
			}

			if (fTouchdown && !fNextSequencePushed) {
				Player<?> touchdownPlayer;
				if (touchdownTurnEndingHome == null) {
					touchdownPlayer = game.getFieldModel().getPlayer(game.getFieldModel().getBallCoordinate());
					applyTouchdown(game, touchdownPlayer);
				} else {
					touchdownPlayer = game.getPlayerById(touchdownPlayerId);
				}
				if (useStarOfTheShow == null) {
					Optional<Skill> skill =
						UtilCards.getUnusedSkillWithProperty(touchdownPlayer, NamedProperties.canGrantReRollAfterTouchdown);
					if (skill.isPresent()) {
						UtilServerDialog.showDialog(getGameState(),
							new DialogSkillUseParameter(touchdownPlayerId, skill.get(), 0), false);
						getResult().setNextAction(StepAction.CONTINUE);
						return;
					}
					useStarOfTheShow = false;
				}
			} else if (!fTouchdown) {
				useStarOfTheShow = false;
			}

			markPlayedAndSecretWeapons(endingTeam);

			fEndGame = false;

			if (!fNextSequencePushed) {
				if (game.getTurnMode() == TurnMode.REGULAR) {
					new StunnedPlayerRecovery().endTurn(game, endingTeam);
				}

				fNextSequencePushed = true;
				touchdownTurnEndingHome = null;

				if (fTouchdown) {
					game.setTurnMode(TurnMode.SETUP);
					game.setSetupOffense(false);

				} else {
					fNewHalf = UtilServerSteps.checkEndOfHalf(getGameState());
					getGameState().observeTurnEnd(null, fNewHalf);

					switch (game.getTurnMode()) {
						case KICKOFF:
							game.setHomePlaying(!game.isHomePlaying());
							game.getTurnData().setTurnNr(game.getTurnData().getTurnNr() + 1);
							game.getTurnData().setTurnStarted(false);
							game.getTurnData().setFirstTurnAfterKickoff(true);
							game.setTurnMode(TurnMode.REGULAR);
							break;
						case REGULAR:
							if (fNewHalf) {
								game.setTurnMode(TurnMode.SETUP);
								game.setSetupOffense(false);
							} else {
								game.setHomePlaying(!game.isHomePlaying());
								game.getTurnData().setTurnNr(game.getTurnData().getTurnNr() + 1);
							}
							game.getTurnData().setTurnStarted(false);
							game.getTurnData().setFirstTurnAfterKickoff(false);
							break;
						default:
							break;
					}

				}

				UtilPlayer.refreshPlayersForTurnStart(game, false);
				if (game.getTurnMode() == TurnMode.REGULAR) {
					new StunnedPlayerRecovery().startTurn(game);
				}
				game.getFieldModel().clearMoveSquares();
				game.getFieldModel().clearTrackNumbers();
				game.getFieldModel().clearDiceDecorations();

				if (fNewHalf) {
					if (game.getHalf() > 2) {
						fEndGame = true;
					} else if (game.getHalf() > 1) {
						GameResult gameResult = game.getGameResult();
						if (UtilGameOption.isOptionEnabled(game, GameOptionId.OVERTIME)
							&& (gameResult.getTeamResultHome().getScore() == gameResult.getTeamResultAway().getScore())) {
							kickoffGenerator.pushSequence(new Kickoff.SequenceParams(getGameState(), true));
							fRemoveUsedSecretWeapons = true;
						} else {
							fEndGame = true;
						}
					} else {
						kickoffGenerator.pushSequence(new Kickoff.SequenceParams(getGameState(), false));
						fRemoveUsedSecretWeapons = true;
					}
					getResult().setSound(SoundId.WHISTLE);
				} else if (fTouchdown) {
					game.getFieldModel().setBallCoordinate(null);
					game.getFieldModel().setBallInPlay(false);
					getGameState().getServer().getCommunication().sendSound(getGameState(), SoundId.TOUCHDOWN);
					getResult().setSound(SoundId.WHISTLE);
					GameMechanic mechanic =
						(GameMechanic) game.getFactory(FactoryType.Factory.MECHANIC).forName(Mechanic.Type.GAME.name());

					stateMechanic.resetSpecialSkillAtEndOfDrive(game);

					if (mechanic.touchdownEndsGame(game)) {
						endGenerator.pushSequence(new EndGame.SequenceParams(getGameState(), false));
					} else {
						kickoffGenerator.pushSequence(new Kickoff.SequenceParams(getGameState(), false));
						fRemoveUsedSecretWeapons = true;
					}
				} else if (game.getTurnMode() != TurnMode.REGULAR) {
					UtilBox.refreshBoxes(game);
					getResult().setSound(SoundId.DING);
					kickoffGenerator.pushSequence(new Kickoff.SequenceParams(getGameState(), false));
					fRemoveUsedSecretWeapons = true;
				} else {
					getResult().setSound(SoundId.DING);
					((com.fumbbl.ffb.server.step.generator.common.Inducement) factory.forName(
						SequenceGenerator.Type.Inducement.name()))
						.pushSequence(new SequenceParams(getGameState(), InducementPhase.START_OF_OWN_TURN,
							game.isHomePlaying()));
				}

				if (game.isTurnTimeEnabled()) {
					UtilServerTimer.stopTurnTimer(getGameState(), System.currentTimeMillis());
					game.setTurnTime(0);
				}

				if (fNewHalf || fTouchdown) {
					reportSecretWeaponsUsed();
				}

			}

		}

        if (sequentialSendOffs) {
            if (!fEndGame && (fNewHalf || fTouchdown) && resolveSendOffs(game)) return;
            fArgueTheCallChoiceHome = fArgueTheCallChoiceAway = fBribesChoiceHome = fBribesChoiceAway = false;
        } else {
		if (fArgueTheCallChoiceAway == null) {
			fArgueTheCallChoiceAway = false;
			boolean friendsWithTheRef = getGameState().getPrayerState().isFriendsWithRef(game.getTeamAway());

			if (!fEndGame && (fNewHalf || fTouchdown) &&
				askForArgueTheCall(game.getTeamAway(), friendsWithTheRef, game.getTurnDataAway().getInducementSet())) {
				fArgueTheCallChoiceAway = null;
			}
		}


		if (reRollArgueFailures(game)) {
			return;
		}

		if (fArgueTheCallChoiceHome == null && fArgueTheCallChoiceAway != null) {
			fArgueTheCallChoiceHome = false;
			boolean friendsWithTheRef = getGameState().getPrayerState().isFriendsWithRef(game.getTeamHome());

			if (!fEndGame && (fNewHalf || fTouchdown) &&
				askForArgueTheCall(game.getTeamHome(), friendsWithTheRef, game.getTurnDataHome().getInducementSet())) {
				fArgueTheCallChoiceHome = null;
			}
		}

		if (reRollArgueFailures(game)) {
			return;
		}


		if (fBribesChoiceAway == null && fArgueTheCallChoiceHome != null && fArgueTheCallChoiceAway != null) {
			fBribesChoiceAway = false;
			if (!fEndGame && (fNewHalf || fTouchdown) && askForSecretWeaponBribes(game.getTeamAway())) {
				fBribesChoiceAway = null;
			}
		}

		if (fBribesChoiceHome == null && fBribesChoiceAway != null && fArgueTheCallChoiceHome != null &&
			fArgueTheCallChoiceAway != null) {
			fBribesChoiceHome = false;
			if (!fEndGame && (fNewHalf || fTouchdown) && askForSecretWeaponBribes(game.getTeamHome())) {
				fBribesChoiceHome = null;
			}
		}

        }

		if (fEndGame || ((fArgueTheCallChoiceHome != null) && (fArgueTheCallChoiceAway != null)
			&& (fBribesChoiceHome != null) && (fBribesChoiceAway != null))) {

			if (fNewHalf || fTouchdown) getGameState().observeDriveEnd();

			if (!fEndGame && fRemoveUsedSecretWeapons) {
				removeUsedSecretWeapons();
			}

			List<KnockoutRecovery> knockoutRecoveries = new ArrayList<>();
			List<HeatExhaustion> heatExhaustions = new ArrayList<>();
			List<Player<?>> unzappedPlayers = new ArrayList<>();

			int faintingCount = getFaintingCount(game, knockoutRecoveries, heatExhaustions, unzappedPlayers);

			KnockoutRecovery[] knockoutRecoveryArray = knockoutRecoveries.toArray(new KnockoutRecovery[0]);
			HeatExhaustion[] heatExhaustionArray = heatExhaustions.toArray(new HeatExhaustion[0]);

			getResult().addReport(
				new ReportTurnEnd(touchdownPlayerId, knockoutRecoveryArray, heatExhaustionArray, unzappedPlayers,
					faintingCount));

			deactivateEffectsAndPrayers(InducementDuration.UNTIL_END_OF_TURN, isHomeTurnEnding);
			deactivateEffectsAndPrayers(InducementDuration.UNTIL_END_OF_OPPONENTS_TURN, isHomeTurnEnding);

			if (fNewHalf || fTouchdown) {
				deactivateEffectsAndPrayers(InducementDuration.UNTIL_END_OF_DRIVE, isHomeTurnEnding);
				Arrays.stream(game.getPlayers())
					.filter(player -> player.hasActiveEnhancement(KickoffResult.DODGY_SNACK.getName()))
					.forEach(player -> {
						game.getFieldModel().removeSkillEnhancements(player, KickoffResult.DODGY_SNACK.getName());
					});
				removeReRollsLastingForDrive(true);
				removeReRollsLastingForDrive(false);
				UtilServerGame.prepareForSetup(game);
			}

			if (fNewHalf) {
				if (game.getHalf() <= 1) {
					UtilServerGame.updatePlayerStateDependentProperties(this);
				}
				deactivateEffectsAndPrayers(InducementDuration.UNTIL_END_OF_HALF, isHomeTurnEnding);
				GameResult gameResult = game.getGameResult();
				boolean drawWithOvertime = UtilGameOption.isOptionEnabled(game, GameOptionId.OVERTIME)
					&& (gameResult.getTeamResultHome().getScore() == gameResult.getTeamResultAway().getScore());
				if (game.getHalf() == 1 || (game.getHalf() == 2 && drawWithOvertime)) {
					stateMechanic.startHalf(this, game.getHalf() + 1);
				}
			}

			if ((fNewHalf || fTouchdown) && useStarOfTheShow) {
				Player<?> scorer = game.getPlayerById(touchdownPlayerId);
				TurnData scoringTurnData = game.getTeamHome().hasPlayer(scorer) ? game.getTurnDataHome() : game.getTurnDataAway();
				scoringTurnData.setReRolls(scoringTurnData.getReRolls() + 1);
				scoringTurnData.setReRollShowStarOneDrive(scoringTurnData.getReRollShowStarOneDrive() + 1);
				getResult().addReport(new ReportShowStarReRoll(touchdownPlayerId));
			}
			if (fNewHalf) {
				// Stage halftime after applying the Star of the Show reward, before the final model sync.
				getGameState().observeHalfEnd();
			}

			if (!fNewHalf && !fTouchdown && game.getTurnMode() == TurnMode.REGULAR)
				getGameState().observeTurnStarting();
			game.startTurn();

			if (fEndGame) {
				endGenerator.pushSequence(new EndGame.SequenceParams(getGameState(), false));
			}

			if (!fEndGame && game.isTurnTimeEnabled()) {
				UtilServerTimer.startTurnTimer(getGameState(), System.currentTimeMillis());
			}


			getResult().setNextAction(StepAction.NEXT_STEP);

		}

	}

	private void applyTouchdown(Game game, Player<?> scorer) {
		touchdownPlayerId = scorer.getId();
		touchdownTurnEndingHome = game.isHomePlaying();
		GameResult gameResult = game.getGameResult();
		PlayerResult scorerResult = gameResult.getPlayerResult(scorer);
		scorerResult.setTouchdowns(scorerResult.getTouchdowns() + 1);

		boolean scorerHome = game.getTeamHome().hasPlayer(scorer);
		TeamResult scoringTeam = scorerHome ? gameResult.getTeamResultHome() : gameResult.getTeamResultAway();
		scoringTeam.setScore(scoringTeam.getScore() + 1);
		game.setHomePlaying(scorerHome);
		if (scorerHome != touchdownTurnEndingHome) {
			game.getTurnData().setTurnNr(game.getTurnData().getTurnNr() + 1);
		}
		fNewHalf = UtilServerSteps.checkEndOfHalf(getGameState());
		getGameState().observeTurnEnd(scorer, fNewHalf);
	}

    private boolean resolveSendOffs(Game game) {
        if (reRollArgueFailures(game)) return true;
        for (Team team : new Team[]{game.getTeamAway(), game.getTeamHome()}) {
            TurnData turnData = team == game.getTeamHome() ? game.getTurnDataHome() : game.getTurnDataAway();
            List<String> pending = getPlayerIds(team, game);
            pending.removeAll(resolvedSendOffs);
            if (sendOffPlayerId != null && team.hasPlayer(game.getPlayerById(sendOffPlayerId))) {
                if (pending.contains(sendOffPlayerId)) {
                    if (askForArgueTheCall(team, getGameState().getPrayerState().isFriendsWithRef(team), turnData.getInducementSet())) return true;
                    if (askForSecretWeaponBribes(team)) return true;
                    removeUsedSecretWeapon(game, game.getPlayerById(sendOffPlayerId));
                }
                resolvedSendOffs.add(sendOffPlayerId);
                pending.remove(sendOffPlayerId);
                sendOffPlayerId = null;
            }
            if (pending.isEmpty()) continue;
            boolean canArgue = !turnData.isCoachBanned() && UtilGameOption.isOptionEnabled(game, GameOptionId.ARGUE_THE_CALL);
            boolean canBribe = turnData.getInducementSet().getInducementTypes().stream()
                .anyMatch(type -> type.hasUsage(Usage.AVOID_BAN) && turnData.getInducementSet().hasUsesLeft(type));
            if (!canArgue && !canBribe) {
                for (String id : pending) { removeUsedSecretWeapon(game, game.getPlayerById(id)); resolvedSendOffs.add(id); }
                continue;
            }
            fWithinSecretWeaponHandling = true;
            if (pending.size() == 1) {
                sendOffPlayerId = pending.get(0);
                return resolveSendOffs(game);
            }
            UtilServerDialog.showDialog(getGameState(), new DialogPlayerChoiceParameter(team.getId(),
                PlayerChoiceMode.SECRET_WEAPON, pending.toArray(new String[0]), null, 1, 1), false);
            return true;
        }
        return false;
    }

	private boolean reRollArgueFailures(Game game) {
		boolean result = false;
		if (!playerIdsNaturalOnes.isEmpty()) {
			String playerId = playerIdsNaturalOnes.get(0);
			Team team = game.findTeam(game.getPlayerById(playerId));
			TurnData turnData = team == game.getTeamHome() ? game.getTurnDataHome() : game.getTurnDataAway();
			Optional<InducementType> briberyReRoll = turnData.getInducementSet().getInducementMapping().keySet()
				.stream().filter(key -> key.hasUsage(Usage.REROLL_ARGUE)).findFirst();
			boolean rollWasModified = turnData.getInducementSet().getInducementTypes().stream()
				.anyMatch(type -> type.hasUsage(Usage.ADD_TO_ARGUE_ROLL));

			if (playerIdsNaturalOnes.size() == 1) {

				if (rollWasModified) {
					UtilServerDialog.showDialog(getGameState(), new DialogBriberyAndCorruptionParameter(team.getId()), false);
					result = true;
				} else {
					boolean friendsWithTheRef = getGameState().getPrayerState().isFriendsWithRef(team);
					briberyReRoll.ifPresent(
						inducementType -> reRollArgue(team, friendsWithTheRef, playerId, turnData, inducementType));
					playerIdsNaturalOnes.clear();
				}
			} else {
				String[] players = playerIdsNaturalOnes.toArray(new String[0]);
				UtilServerDialog.showDialog(getGameState(),
					new DialogPlayerChoiceParameter(team.getId(), PlayerChoiceMode.BRIBERY_AND_CORRUPTION, players,
						null, 1, rollWasModified ? 0 : 1), false);
				result = true;
				playerIdsNaturalOnes.clear();

			}
		}

		return result;
	}

	private int getFaintingCount(Game game, List<KnockoutRecovery> knockoutRecoveries,
	                             List<HeatExhaustion> heatExhaustions, List<Player<?>> unzappedPlayers) {
		int faintingCount = 0;
		if (fNewHalf || fTouchdown) {

			for (Player<?> player : game.getPlayers()) {
				Team team = game.findTeam(player);
				if (player instanceof ZappedPlayer) {
					getGameState().getServer().getCommunication().sendUnzapPlayer(getGameState(), (ZappedPlayer) player);
					player = ((ZappedPlayer) player).getOriginalPlayer();
					team.addPlayer(player);
					unzappedPlayers.add(player);
					getGameState().removeZappedPlayer(player);
				}
				PlayerState playerState = game.getFieldModel().getPlayerState(player);
				if (playerState.getBase() == PlayerState.KNOCKED_OUT) {
					List<KnockoutRecovery> playerRecoveries = new ArrayList<>();
					recoverKnockout(player, playerRecoveries);
					if (!playerRecoveries.isEmpty()) {
						knockoutRecoveries.addAll(playerRecoveries);
						if (playerRecoveries.stream().anyMatch(KnockoutRecovery::isRecovering)) {
							game.getFieldModel().setPlayerState(player, playerState.changeBase(PlayerState.RESERVE));
							UtilBox.putPlayerIntoBox(game, player);
						}
					}
				}
				if (playerState.getBase() == PlayerState.EXHAUSTED || playerState.getBase() == PlayerState.SETUP_PREVENTED) {
					game.getFieldModel().setPlayerState(player, playerState.changeBase(PlayerState.RESERVE));
				}
			}

			if (Weather.SWELTERING_HEAT == game.getFieldModel().getWeather()) {
				faintingCount = getGameState().getDiceRoller().rollDice(3);
				for (Team team : new Team[]{game.getTeamHome(), game.getTeamAway()}) {
					List<Player<?>> onPitch = Arrays.stream(team.getPlayers()).filter(player -> {
						FieldCoordinate playerCoordinate = game.getFieldModel().getPlayerCoordinate(player);
						return (playerCoordinate != null) && !playerCoordinate.isBoxCoordinate();
					}).collect(Collectors.toList());
					for (int i = 0; i < faintingCount && !onPitch.isEmpty(); i++) {
						int index = getGameState().getDiceRoller().rollDice(onPitch.size()) - 1;
						Player<?> player = onPitch.remove(index);
						PlayerState playerState = game.getFieldModel().getPlayerState(player);
						game.getFieldModel().setPlayerState(player, playerState.changeBase(PlayerState.EXHAUSTED));
						UtilBox.putPlayerIntoBox(game, player);
						heatExhaustions.add(new HeatExhaustion(player.getId(), true, 0));
					}
				}
			}

			UtilBox.putAllPlayersIntoBox(game);
		}
		return faintingCount;
	}


	private void removeReRollsLastingForDrive(boolean homeTeam) {
		String teamId;
		TurnData turnData;

		if (homeTeam) {
			teamId = getGameState().getGame().getTeamHome().getId();
			turnData = getGameState().getGame().getTurnDataHome();
		} else {
			teamId = getGameState().getGame().getTeamAway().getId();
			turnData = getGameState().getGame().getTurnDataAway();
		}

		int reRollsBrilliantCoaching = turnData.getReRollsBrilliantCoachingOneDrive();
		int reRollsPumpUpTheCrowd = turnData.getReRollsPumpUpTheCrowdOneDrive();
		int reRollsShowStar = turnData.getReRollShowStarOneDrive();
		int sumOfOneDriveReRolls = reRollsBrilliantCoaching + reRollsPumpUpTheCrowd + reRollsShowStar;
		if (sumOfOneDriveReRolls > 0) {
			if (reRollsBrilliantCoaching > 0) {
				turnData.setReRollsBrilliantCoachingOneDrive(0);
				getResult().addReport(new ReportBrilliantCoachingReRollsLost(teamId, reRollsBrilliantCoaching));
			}
			if (reRollsPumpUpTheCrowd > 0) {
				turnData.setReRollsPumpUpTheCrowdOneDrive(0);
				getResult().addReport(new ReportPumpUpTheCrowdReRollsLost(teamId, reRollsPumpUpTheCrowd));
			}
			if (reRollsShowStar > 0) {
				turnData.setReRollShowStarOneDrive(0);
				getResult().addReport(new ReportShowStarReRollsLost(teamId, reRollsShowStar));
			}
			if (!fNewHalf || getGameState().getGame().getHalf() > 1) {
				turnData.setReRolls(Math.max(turnData.getReRolls() - sumOfOneDriveReRolls, 0));
			}
		}

	}

	private void markPlayedAndSecretWeapons(Team endingTeam) {
		Game game = getGameState().getGame();
		if (game.getTurnMode() == TurnMode.REGULAR || game.getTurnMode() == TurnMode.KICKOFF) {
			for (Player<?> player : game.getPlayers()) {
				PlayerState playerState = game.getFieldModel().getPlayerState(player);
				PlayerResult playerResult = game.getGameResult().getPlayerResult(player);
				if (playerState.canBeSetUpNextDrive() && playerState.getBase() != PlayerState.RESERVE) {
					boolean hasSecretWeapon = player.hasSkillProperty(NamedProperties.getsSentOffAtEndOfDrive);
					if (!hasSecretWeapon && player instanceof ZappedPlayer) {
						hasSecretWeapon =
							(((ZappedPlayer) player).getOriginalPlayer()).hasSkillProperty(NamedProperties.getsSentOffAtEndOfDrive);
					}
					if (hasSecretWeapon) {
						playerResult.setHasUsedSecretWeapon(true);
					}
					if (game.getTurnMode() == TurnMode.REGULAR && endingTeam.hasPlayer(player)) {
						playerResult.setTurnsPlayed(playerResult.getTurnsPlayed() + 1);
					}
				}
			}
		}
	}

	private void reportSecretWeaponsUsed() {
		ReportSecretWeaponBan reportBan = new ReportSecretWeaponBan();
		Game game = getGameState().getGame();
		for (Player<?> player : game.getPlayers()) {
			PlayerResult playerResult = game.getGameResult().getPlayerResult(player);
			Skill skillRequiringPlayerToBeSentOff = player.getSkillWithProperty(NamedProperties.getsSentOffAtEndOfDrive);
			if (playerResult.hasUsedSecretWeapon() && skillRequiringPlayerToBeSentOff != null) {
				// special for stunty leeg -> roll for secret weapon ban
				int penalty = player.getSkillIntValue(skillRequiringPlayerToBeSentOff);
				if (penalty > 0) {
					int[] roll = getGameState().getDiceRoller().rollSecretWeapon();
					int total = roll[0] + roll[1];
					boolean banned = (total >= penalty);
					reportBan.add(player.getId(), total, banned);
					playerResult.setHasUsedSecretWeapon(banned);
					// secret weapon use (auto-ban)
				} else {
					reportBan.add(player.getId(), 0, true);
				}
			}
		}
		if (ArrayTool.isProvided(reportBan.getPlayerIds())) {
			getResult().addReport(reportBan);
		}
	}

	private void removeUsedSecretWeapons() {
		Game game = getGameState().getGame();
		for (Player<?> player : game.getPlayers()) {
			removeUsedSecretWeapon(game, player);
		}
	}

	private void removeUsedSecretWeapon(Game game, Player<?> player) {
		PlayerResult playerResult = game.getGameResult().getPlayerResult(player);
		if (playerResult.hasUsedSecretWeapon()) {
			PlayerState playerState = game.getFieldModel().getPlayerState(player);
			playerResult.setHasUsedSecretWeapon(false);
			if (!PlayerState.REMOVED_FROM_PLAY.contains(playerState.getBase())) {
				game.getFieldModel().setPlayerState(player, playerState.changeBase(PlayerState.BANNED));
				playerResult.setSendToBoxByPlayerId(null);
				playerResult.setSendToBoxReason(SendToBoxReason.SECRET_WEAPON_BAN);
				playerResult.setSendToBoxTurn(turnNr);
				playerResult.setSendToBoxHalf(half);
				UtilBox.putPlayerIntoBox(game, player);
			}
		}
	}

	private void recoverKnockout(Player<?> pPlayer, List<KnockoutRecovery> playerRecoveries) {
		if (pPlayer != null) {
			String playerId = pPlayer.getId();
			int recoveryRoll = getGameState().getDiceRoller().rollKnockoutRecovery();
			Game game = getGameState().getGame();
			InducementSet inducementSet = (pPlayer.getTeam() == game.getTeamHome())
				? game.getTurnDataHome().getInducementSet()
				: game.getTurnDataAway().getInducementSet();
			int bloodweiserKegValue = inducementSet.getInducementMapping().entrySet().stream()
				.filter(entry -> entry.getKey().hasUsage(Usage.KNOCKOUT_RECOVERY)).map(entry -> entry.getValue().getValue())
				.findFirst().orElse(0);
			int bugmansXXXXXXValue = inducementSet.value(Usage.ADD_TO_KO_RECOVERY);
			int knockoutRecoveryModifier = bloodweiserKegValue + bugmansXXXXXXValue;
			boolean isRecovering = DiceInterpreter.getInstance().isRecoveringFromKnockout(recoveryRoll, knockoutRecoveryModifier);

			playerRecoveries.add(new KnockoutRecovery(playerId, isRecovering, recoveryRoll, bloodweiserKegValue, bugmansXXXXXXValue, null));
		}
	}



	private void argueTheCall(Team pTeam, String[] pPlayerIds, boolean friendsWithTheRef) {
		Game game = getGameState().getGame();

		playerIdsArgued.addAll(Arrays.asList(pPlayerIds));
		List<String> playersForArgue = playersForArgue(pTeam, game);

		TurnData turnData;
		if (game.getTeamHome() == pTeam) {
			if (playersForArgue.isEmpty() || !ArrayTool.isProvided(pPlayerIds)) {
				fArgueTheCallChoiceHome = ArrayTool.isProvided(pPlayerIds);
				playersForArgue.clear();
			}
			turnData = game.getTurnDataHome();
		} else {
			if (playersForArgue.isEmpty() || !ArrayTool.isProvided(pPlayerIds)) {
				fArgueTheCallChoiceAway = ArrayTool.isProvided(pPlayerIds);
				playersForArgue.clear();
			}
			turnData = game.getTurnDataAway();
		}
		if (ArrayTool.isProvided(pPlayerIds)) {
			Optional<InducementType> briberyReRoll = turnData.getInducementSet().getInducementMapping().keySet().stream()
				.filter(inducement -> inducement.hasUsage(Usage.REROLL_ARGUE)).findFirst();

			for (String playerId : pPlayerIds) {
				Player<?> player = pTeam.getPlayerById(playerId);
				if ((player != null) && !turnData.isCoachBanned()) {
					int roll = getGameState().getDiceRoller().rollArgueTheCall();
					int modifiedRoll = friendsWithTheRef && roll > 1 ? roll + 1 : roll;

					int biasedRefBonus = turnData.getInducementSet().value(Usage.ADD_TO_ARGUE_ROLL);
					modifiedRoll += biasedRefBonus;

					boolean successful = DiceInterpreter.getInstance().isArgueTheCallSuccessful(modifiedRoll);
					boolean coachBanned = DiceInterpreter.getInstance().isCoachBanned(modifiedRoll);
					getResult().addReport(
						new ReportArgueTheCallRoll(player.getId(), successful, coachBanned, roll, false, friendsWithTheRef,
							biasedRefBonus));
					if (successful) {
						PlayerResult playerResult = game.getGameResult().getPlayerResult(player);
						playerResult.setHasUsedSecretWeapon(false);
					}
					boolean canBeReRolled =
						roll == 1 && briberyReRoll.isPresent() && turnData.getInducementSet().hasUsesLeft(briberyReRoll.get());

					if (canBeReRolled && coachBanned) {
						reRollArgue(pTeam, friendsWithTheRef, playerId, turnData, briberyReRoll.get());
					} else if (coachBanned) {
						turnData.setCoachBanned(true);
					} else {
						if (canBeReRolled) {
							playerIdsNaturalOnes.add(playerId);
						}

					}
				}

			}
		}
	}

	private void useSecretWeaponBribes(Team pTeam, String[] pPlayerIds) {
		Game game = getGameState().getGame();

		InducementSet inducementSet = (game.getTeamHome() == pTeam) ? game.getTurnDataHome().getInducementSet()
			: game.getTurnDataAway().getInducementSet();
		Optional<InducementType> bribesType =
			inducementSet.getInducementTypes().stream().filter(type -> type.hasUsage(Usage.AVOID_BAN)).findFirst();

		if (bribesType.isPresent() && ArrayTool.isProvided(pPlayerIds)
			&& UtilServerInducementUse.useInducement(getGameState(), pTeam, bribesType.get(), pPlayerIds.length)) {
			for (String playerId : pPlayerIds) {
				Player<?> player = pTeam.getPlayerById(playerId);
				if (player != null) {
					int roll = getGameState().getDiceRoller().rollBribes();
					boolean successful = DiceInterpreter.getInstance().isBribesSuccessful(roll);
					getResult().addReport(new ReportBribesRoll(player.getId(), successful, roll));
					if (successful) {
						PlayerResult playerResult = game.getGameResult().getPlayerResult(player);
						playerResult.setHasUsedSecretWeapon(false);
					} else {
						GameOptionBoolean bribeOption =
							(GameOptionBoolean) game.getOptions().getOptionWithDefault(GameOptionId.ONLY_ONE_BRIBE_PER_SEND_OFF);
						if (bribeOption.isEnabled()) {
							playerIdsFailedBribes.add(playerId);
						}
					}
				}
			}
		}

		if (playersForBribe(pTeam, game).isEmpty() || !ArrayTool.isProvided(pPlayerIds)) {
			if (game.getTeamHome() == pTeam) {
				fBribesChoiceHome = ArrayTool.isProvided(pPlayerIds);
				if (!sequentialSendOffs) playerIdsFailedBribes.clear();
			} else {
				fBribesChoiceAway = ArrayTool.isProvided(pPlayerIds);
				if (!sequentialSendOffs) playerIdsFailedBribes.clear();
			}
		}
	}

	private void deactivateEffectsAndPrayers(InducementDuration pDuration, boolean pIsHomeTurnEnding) {
		if (pDuration == null) {
			return;
		}
		deactivatePrayers(pDuration, pIsHomeTurnEnding);
	}

	private void deactivatePrayers(InducementDuration duration, boolean isHomeTurnEnding) {
		Game game = getGameState().getGame();
		for (Prayer prayer : new HashSet<>(game.getTurnDataHome().getInducementSet().getPrayers())) {
			if (duration == prayer.getDuration()) {
				if (duration == InducementDuration.UNTIL_END_OF_OPPONENTS_TURN && isHomeTurnEnding) {
					continue;
				}
				deactivatePrayer(prayer, game.getTurnDataHome().getInducementSet(), game.getTeamHome());
			}
		}
		for (Prayer prayer : new HashSet<>(game.getTurnDataAway().getInducementSet().getPrayers())) {
			if (duration == prayer.getDuration()) {
				if (duration == InducementDuration.UNTIL_END_OF_OPPONENTS_TURN && !isHomeTurnEnding) {
					continue;
				}
				deactivatePrayer(prayer, game.getTurnDataAway().getInducementSet(), game.getTeamAway());
			}
		}
	}

	private void deactivatePrayer(Prayer prayer, InducementSet inducementSet, Team team) {
		inducementSet.removePrayer(prayer);
		PrayerHandlerFactory handlerFactory = getGameState().getGame().getFactory(FactoryType.Factory.PRAYER_HANDLER);
		handlerFactory.forPrayer(prayer).ifPresent(handler -> handler.removeEffect(getGameState(), team));
		getResult().addReport(new ReportPrayerEnd(prayer));
	}

	private boolean askForSecretWeaponBribes(Team team) {
		Game game = getGameState().getGame();
		List<String> playerIds = playersForBribe(team, game);
		if (!playerIds.isEmpty()) {
			InducementSet inducementSet = (game.getTeamHome() == team) ? game.getTurnDataHome().getInducementSet()
				: game.getTurnDataAway().getInducementSet();
			Optional<InducementType> bribesType =
				inducementSet.getInducementTypes().stream().filter(type -> type.hasUsage(Usage.AVOID_BAN)).findFirst();
			if (bribesType.isPresent() && inducementSet.hasUsesLeft(bribesType.get())) {
				Inducement bribes = inducementSet.get(bribesType.get());
				DialogBribesParameter dialogParameter = new DialogBribesParameter(team.getId(), bribes.getUsesLeft());
				dialogParameter.addPlayerIds(playerIds.toArray(new String[0]));
				UtilServerDialog.showDialog(getGameState(), dialogParameter,
					(game.isHomePlaying() && (team != game.getTeamHome()))
						|| (!game.isHomePlaying() && (team != game.getTeamAway())));
				return true;
			}
		}
		return false;
	}

	private boolean askForArgueTheCall(Team team, boolean friendsWithTheRef, InducementSet inducementSet) {
		Game game = getGameState().getGame();
		if (!UtilGameOption.isOptionEnabled(game, GameOptionId.ARGUE_THE_CALL)) {
			return false;
		}
		List<String> playerIds = playersForArgue(team, game);
		if (!playerIds.isEmpty()) {
			TurnData turnData = (game.getTeamHome() == team) ? game.getTurnDataHome() : game.getTurnDataAway();
			if (!turnData.isCoachBanned()) {
				int biasedRefBonus = inducementSet.value(Usage.ADD_TO_ARGUE_ROLL);
				DialogArgueTheCallParameter dialogParameter =
					new DialogArgueTheCallParameter(team.getId(), false, friendsWithTheRef, biasedRefBonus);
				dialogParameter.addPlayerIds(playerIds.toArray(new String[0]));
				UtilServerDialog.showDialog(getGameState(), dialogParameter,
					(game.isHomePlaying() && (team != game.getTeamHome()))
						|| (!game.isHomePlaying() && (team != game.getTeamAway())));
				return true;
			}
		}
		return false;
	}

	private List<String> playersForArgue(Team team, Game game) {
		List<String> playerIds = getPlayerIds(team, game);
		playerIds.removeAll(playerIdsArgued);
        if (sequentialSendOffs) playerIds.removeIf(id -> !id.equals(sendOffPlayerId));
		return playerIds;
	}

	private List<String> playersForBribe(Team team, Game game) {
		List<String> playerIds = getPlayerIds(team, game);
		playerIds.removeAll(playerIdsFailedBribes);
        if (sequentialSendOffs) playerIds.removeIf(id -> !id.equals(sendOffPlayerId));
		return playerIds;
	}

	private List<String> getPlayerIds(Team team, Game game) {
		List<String> playerIds = new ArrayList<>();
		for (Player<?> player : team.getPlayers()) {
			PlayerResult playerResult = game.getGameResult().getPlayerResult(player);
			PlayerState playerState = game.getFieldModel().getPlayerState(player);
			if (playerResult.hasUsedSecretWeapon() && !PlayerState.REMOVED_FROM_PLAY.contains(playerState.getBase())) {
				Optional<Skill> ignoreSentOffSkill =
					UtilCards.getUnusedSkillWithProperty(player, NamedProperties.ignoreFirstSecretWeaponSentOff);
				if (ignoreSentOffSkill.isPresent()) {
					playerResult.setHasUsedSecretWeapon(false);
					player.markUsed(ignoreSentOffSkill.get(), game);
					getResult().addReport(
						new ReportSkillUse(player.getId(), ignoreSentOffSkill.get(), true, SkillUse.IGNORE_SENT_OFF));
				} else {
					playerIds.add(player.getId());
				}
			}
		}
		return playerIds;
	}

	// JSON serialization

	@Override
	public JsonObject toJsonValue() {
		JsonObject jsonObject = super.toJsonValue();
        // Recovery compares native snapshots exactly. Legacy steps must keep these fields absent.
        if (sequentialSendOffs) {
            jsonObject.add("sequentialSendOffs", true);
            if (sendOffPlayerId != null) jsonObject.add("sendOffPlayerId", sendOffPlayerId);
            JsonArray resolved = new JsonArray();
            resolvedSendOffs.stream().sorted().forEach(resolved::add);
            jsonObject.add("resolvedSendOffs", resolved);
        }
		IServerJsonOption.TOUCHDOWN.addTo(jsonObject, fTouchdown);
		IServerJsonOption.ARGUE_THE_CALL_CHOICE_HOME.addTo(jsonObject, fArgueTheCallChoiceHome);
		IServerJsonOption.ARGUE_THE_CALL_CHOICE_AWAY.addTo(jsonObject, fArgueTheCallChoiceAway);
		IServerJsonOption.BRIBES_CHOICE_HOME.addTo(jsonObject, fBribesChoiceHome);
		IServerJsonOption.BRIBES_CHOICE_AWAY.addTo(jsonObject, fBribesChoiceAway);
		IServerJsonOption.NEXT_SEQUENCE_PUSHED.addTo(jsonObject, fNextSequencePushed);
		IServerJsonOption.REMOVE_USED_SECRET_WEAPONS.addTo(jsonObject, fRemoveUsedSecretWeapons);
		IServerJsonOption.NEW_HALF.addTo(jsonObject, fNewHalf);
		IServerJsonOption.END_GAME.addTo(jsonObject, fEndGame);
		IServerJsonOption.WITHIN_SECRET_WEAPON_HANDLING.addTo(jsonObject, fWithinSecretWeaponHandling);
		IServerJsonOption.HALF.addTo(jsonObject, half);
		IServerJsonOption.TURN_NR.addTo(jsonObject, turnNr);
		IServerJsonOption.PLAYER_IDS_NATURAL_ONES.addTo(jsonObject, playerIdsNaturalOnes);
		IServerJsonOption.PLAYER_IDS_FAILED_BRIBE.addTo(jsonObject, playerIdsFailedBribes);
		IServerJsonOption.PLAYER_IDS_ARGUED.addTo(jsonObject, playerIdsArgued);
		IServerJsonOption.USE_STAR_OF_THE_SHOW.addTo(jsonObject, useStarOfTheShow);
		IServerJsonOption.PLAYER_ID_TOUCHDOWN.addTo(jsonObject, touchdownPlayerId);
		IServerJsonOption.TOUCHDOWN_TURN_ENDING_HOME.addTo(jsonObject, touchdownTurnEndingHome);
		return jsonObject;
	}

	@Override
	public StepEndTurn initFrom(IFactorySource source, JsonValue jsonValue) {
		super.initFrom(source, jsonValue);
		JsonObject jsonObject = UtilJson.toJsonObject(jsonValue);
        sequentialSendOffs = jsonObject.getBoolean("sequentialSendOffs", false);
        sendOffPlayerId = jsonObject.getString("sendOffPlayerId", null);
        resolvedSendOffs.clear();
        if (jsonObject.get("resolvedSendOffs") != null)
            for (JsonValue id : jsonObject.get("resolvedSendOffs").asArray()) resolvedSendOffs.add(id.asString());
		fTouchdown = IServerJsonOption.TOUCHDOWN.getFrom(source, jsonObject);
		fArgueTheCallChoiceHome = IServerJsonOption.ARGUE_THE_CALL_CHOICE_HOME.getFrom(source, jsonObject);
		fArgueTheCallChoiceAway = IServerJsonOption.ARGUE_THE_CALL_CHOICE_AWAY.getFrom(source, jsonObject);
		fBribesChoiceHome = IServerJsonOption.BRIBES_CHOICE_HOME.getFrom(source, jsonObject);
		fBribesChoiceAway = IServerJsonOption.BRIBES_CHOICE_AWAY.getFrom(source, jsonObject);
		fNextSequencePushed = IServerJsonOption.NEXT_SEQUENCE_PUSHED.getFrom(source, jsonObject);
		fRemoveUsedSecretWeapons = IServerJsonOption.REMOVE_USED_SECRET_WEAPONS.getFrom(source, jsonObject);
		fNewHalf = IServerJsonOption.NEW_HALF.getFrom(source, jsonObject);
		fEndGame = IServerJsonOption.END_GAME.getFrom(source, jsonObject);
		Boolean withinSecretWeaponHandling = IServerJsonOption.WITHIN_SECRET_WEAPON_HANDLING.getFrom(source, jsonObject);
		fWithinSecretWeaponHandling = withinSecretWeaponHandling != null && withinSecretWeaponHandling;
		half = IServerJsonOption.HALF.getFrom(source, jsonObject);
		turnNr = IServerJsonOption.TURN_NR.getFrom(source, jsonObject);
		playerIdsNaturalOnes =
			Arrays.stream(IServerJsonOption.PLAYER_IDS_NATURAL_ONES.getFrom(source, jsonObject)).collect(Collectors.toList());
		String[] failedBribes = IServerJsonOption.PLAYER_IDS_FAILED_BRIBE.getFrom(source, jsonObject);
		if (ArrayTool.isProvided(failedBribes)) {
			playerIdsFailedBribes = Arrays.stream(failedBribes).collect(Collectors.toSet());
		}

		if (IServerJsonOption.PLAYER_IDS_ARGUED.isDefinedIn(jsonObject)) {
			playerIdsArgued =
				Arrays.stream(IServerJsonOption.PLAYER_IDS_ARGUED.getFrom(source, jsonObject)).collect(Collectors.toSet());
		}
		useStarOfTheShow = IServerJsonOption.USE_STAR_OF_THE_SHOW.getFrom(source, jsonObject);
		touchdownPlayerId = IServerJsonOption.PLAYER_ID_TOUCHDOWN.getFrom(source, jsonObject);
		touchdownTurnEndingHome = IServerJsonOption.TOUCHDOWN_TURN_ENDING_HOME.getFrom(source, jsonObject);
		return this;
	}

}
