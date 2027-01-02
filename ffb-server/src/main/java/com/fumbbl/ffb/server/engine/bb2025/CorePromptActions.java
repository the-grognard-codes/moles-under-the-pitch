package com.fumbbl.ffb.server.engine.bb2025;

import com.fumbbl.ffb.ApothecaryType;
import com.fumbbl.ffb.Direction;
import com.fumbbl.ffb.FactoryType;
import com.fumbbl.ffb.FieldCoordinate;
import com.fumbbl.ffb.IDialogParameter;
import com.fumbbl.ffb.MoveSquare;
import com.fumbbl.ffb.PlayerChoiceMode;
import com.fumbbl.ffb.Pushback;
import com.fumbbl.ffb.PushbackSquare;
import com.fumbbl.ffb.ReRollSources;
import com.fumbbl.ffb.ReRolledActions;
import com.fumbbl.ffb.TurnMode;
import com.fumbbl.ffb.bb2025.InjuryDescription;
import com.fumbbl.ffb.dialog.DialogApothecaryChoiceParameter;
import com.fumbbl.ffb.dialog.DialogArgueTheCallParameter;
import com.fumbbl.ffb.dialog.DialogBlockRollPropertiesParameter;
import com.fumbbl.ffb.dialog.DialogBriberyAndCorruptionParameter;
import com.fumbbl.ffb.dialog.DialogBribesParameter;
import com.fumbbl.ffb.dialog.DialogConfirmEndActionParameter;
import com.fumbbl.ffb.dialog.DialogFollowupChoiceParameter;
import com.fumbbl.ffb.dialog.DialogInterceptionParameter;
import com.fumbbl.ffb.dialog.DialogKickSkillParameter;
import com.fumbbl.ffb.dialog.DialogOpponentBlockSelectionPropertiesParameter;
import com.fumbbl.ffb.dialog.DialogPileDriverParameter;
import com.fumbbl.ffb.dialog.DialogPlayerChoiceParameter;
import com.fumbbl.ffb.dialog.DialogReRollBlockForTargetsPropertiesParameter;
import com.fumbbl.ffb.dialog.DialogReRollPropertiesParameter;
import com.fumbbl.ffb.dialog.DialogSkillUseParameter;
import com.fumbbl.ffb.dialog.DialogUseApothecariesParameter;
import com.fumbbl.ffb.dialog.DialogUseApothecaryParameter;
import com.fumbbl.ffb.factory.BlockResultFactory;
import com.fumbbl.ffb.inducement.InducementType;
import com.fumbbl.ffb.inducement.Usage;
import com.fumbbl.ffb.model.ActingPlayer;
import com.fumbbl.ffb.model.Game;
import com.fumbbl.ffb.model.Player;
import com.fumbbl.ffb.model.property.NamedProperties;
import com.fumbbl.ffb.model.skill.Skill;
import com.fumbbl.ffb.net.commands.ClientCommand;
import com.fumbbl.ffb.net.commands.ClientCommandApothecaryChoice;
import com.fumbbl.ffb.net.commands.ClientCommandArgueTheCall;
import com.fumbbl.ffb.net.commands.ClientCommandBlockChoice;
import com.fumbbl.ffb.net.commands.ClientCommandConfirm;
import com.fumbbl.ffb.net.commands.ClientCommandEndTurn;
import com.fumbbl.ffb.net.commands.ClientCommandFieldCoordinate;
import com.fumbbl.ffb.net.commands.ClientCommandFollowupChoice;
import com.fumbbl.ffb.net.commands.ClientCommandInterceptorChoice;
import com.fumbbl.ffb.net.commands.ClientCommandPileDriver;
import com.fumbbl.ffb.net.commands.ClientCommandPlayerChoice;
import com.fumbbl.ffb.net.commands.ClientCommandPushback;
import com.fumbbl.ffb.net.commands.ClientCommandUseApothecaries;
import com.fumbbl.ffb.net.commands.ClientCommandUseApothecary;
import com.fumbbl.ffb.net.commands.ClientCommandUseInducement;
import com.fumbbl.ffb.net.commands.ClientCommandUseReRoll;
import com.fumbbl.ffb.net.commands.ClientCommandUseSkill;
import com.fumbbl.ffb.server.GameState;
import com.fumbbl.ffb.server.IServerJsonOption;
import com.fumbbl.ffb.server.engine.Action;
import com.fumbbl.ffb.server.engine.DecisionRules;
import com.fumbbl.ffb.server.step.AbstractStepWithReRoll;
import com.fumbbl.ffb.server.step.StepId;
import com.fumbbl.ffb.server.step.bb2025.block.StepBlockRoll;
import com.fumbbl.ffb.util.UtilPassing;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Read-only command catalog for native decision dialogs that have no browser-specific rule implementation. */
public final class CorePromptActions {
	private final GameState state;

	private final DecisionRules.InjuryLabels presentation;

	public CorePromptActions(GameState state, DecisionRules.InjuryLabels presentation) {
		this.presentation = presentation;
		this.state = state;
	}

	public List<Action> actions() {
		List<Action> result = new ArrayList<>();
		Game game = state.getGame();
		if (game == null) return result;
		IDialogParameter dialog = game.getDialogParameter();
		if (state.getCurrentStep() instanceof StepBlockRoll) {
			StepBlockRoll block = (StepBlockRoll) state.getCurrentStep();
			if (!block.getRerollDieIndexes().isEmpty() && dialog instanceof DialogBlockRollPropertiesParameter) {
				DialogBlockRollPropertiesParameter roll = (DialogBlockRollPropertiesParameter) dialog;
				String role = roleForTeam(game, roll.getChoosingTeamId());
				BlockResultFactory factory = game.getFactory(FactoryType.Factory.BLOCK_RESULT);
				for (int index : block.getRerollDieIndexes()) add(result, "block-reroll-die:" + index, "rerollDie",
					"Reroll " + factory.forRoll(roll.getBlockRoll()[index]).getName() + " (die " + (index + 1) + ")", role,
					new ClientCommandBlockChoice(index));
				return result;
			}
		}
		if (dialog instanceof DialogReRollBlockForTargetsPropertiesParameter) {
            DialogReRollBlockForTargetsPropertiesParameter multiple = (DialogReRollBlockForTargetsPropertiesParameter) dialog;
            return new MultipleBlockPromptActions().project(game, multiple.getBlockRolls(), roleForPlayer(game, game.getPlayerById(multiple.getPlayerId())), false);
        } else if (dialog instanceof DialogOpponentBlockSelectionPropertiesParameter) {
            DialogOpponentBlockSelectionPropertiesParameter multiple = (DialogOpponentBlockSelectionPropertiesParameter) dialog;
            return new MultipleBlockPromptActions().project(game, multiple.getBlockRolls(), roleForTeam(game, multiple.getTeamId()), true);
        } else if (dialog instanceof DialogBlockRollPropertiesParameter) {
			blockRoll(result, game, (DialogBlockRollPropertiesParameter) dialog);
		} else if (dialog instanceof DialogReRollPropertiesParameter) {
			reroll(result, game, (DialogReRollPropertiesParameter) dialog);
		} else if (dialog instanceof DialogFollowupChoiceParameter) {
			followUp(result, game);
		} else if (dialog instanceof DialogPileDriverParameter) {
            DialogPileDriverParameter choice = (DialogPileDriverParameter) dialog;
            String role = roleForTeam(game, choice.getTeamId());
            if (role != null) {
                add(result, "pile-driver:decline", "pileDriver", "Decline Pile Driver", role, new ClientCommandPileDriver(null));
                for (String playerId : choice.getKnockedDownPlayers()) {
                    Player<?> target = game.getPlayerById(playerId);
                    if (target != null) result.add(new Action("pile-driver:" + playerId, "pileDriver",
                        "Use Pile Driver on " + target.getName(), role, new ClientCommandPileDriver(playerId), playerId));
                }
            }
        } else if (dialog instanceof DialogKickSkillParameter) {
            DialogKickSkillParameter choice = (DialogKickSkillParameter) dialog;
            Player<?> player = game.getPlayerById(choice.getPlayerId());
            String role = roleForPlayer(game, player);
            Skill skill = player == null ? null : player.getSkillWithProperty(NamedProperties.canReduceKickDistance);
            if (role != null && skill != null) {
                for (boolean use : new boolean[] {true, false}) add(result, "kick-skill:" + use, "kickSkill",
                    use ? "Yes" : "No", role, new ClientCommandUseSkill(skill, use, player.getId(), null, false));
            }
        } else if (dialog instanceof DialogSkillUseParameter) {
            DialogSkillUseParameter choice = (DialogSkillUseParameter) dialog;
            String role = roleForPlayer(game, game.getPlayerById(choice.getPlayerId()));
            if (role != null) {
                boolean kick = choice.getSkill().hasSkillProperty(NamedProperties.canReduceKickDistance);
                for (boolean use : new boolean[] {false, true}) add(result, "skill:" + use, kick ? "kickSkill" : "skill",
                    kick ? (use ? "Yes" : "No") : use ? "Use " + choice.getSkill().getName() : "Decline skills", role,
                    new ClientCommandUseSkill(choice.getSkill(), use, choice.getPlayerId(), null, false));
                if (choice.getModifyingSkill() != null) add(result, "skill:modify", "skill", "Use " + choice.getModifyingSkill().getName(), role,
                    new ClientCommandUseSkill(choice.getModifyingSkill(), true, choice.getPlayerId(), null, false));
                else if (choice.isShowNeverUse()) add(result, "skill:never", "skill", "Do not use for this action", role,
                    new ClientCommandUseSkill(choice.getSkill(), false, choice.getPlayerId(), null, true));
            }
        } else if (dialog instanceof DialogUseApothecariesParameter) {
            DialogUseApothecariesParameter choice = (DialogUseApothecariesParameter) dialog;
            String role = roleForTeam(game, choice.getTeamId());
            if (role != null) {
                result.add(new Action("apothecaries:no", "apothecary", "Accept all injuries", role,
                    new ClientCommandUseApothecaries(Collections.emptyList())));
                for (InjuryDescription injury : choice.getInjuryDescriptions()) {
                    for (ApothecaryType type : injury.getApothecaryTypes()) {
                        result.add(new Action("apothecaries:" + injury.getPlayerId() + ":" + type.name(),
                            "apothecary", presentation.treatment(type) + ": " + presentation.injury(injury.getPlayerState(), injury.getSeriousInjury()), role,
                            new ClientCommandUseApothecary(injury.getPlayerId(), true, type, injury.getSeriousInjury(), injury.getPlayerState()),
                            injury.getPlayerId()));
                    }
                }
            }
        } else if (dialog instanceof DialogUseApothecaryParameter) {
            DialogUseApothecaryParameter choice = (DialogUseApothecaryParameter) dialog;
            String role = roleForPlayer(game, game.getPlayerById(choice.getPlayerId()));
            if (role != null) {
                result.add(new Action("apothecary:no", "apothecary",
                    "Accept " + presentation.injury(choice.getPlayerState(), choice.getSeriousInjury()), role,
                    new ClientCommandUseApothecary(choice.getPlayerId(), false, null, null), choice.getPlayerId()));
                for (ApothecaryType type : choice.getApothecaryTypes()) result.add(new Action(
                    "apothecary:" + type.name(), "apothecary", presentation.treatment(type), role,
                    new ClientCommandUseApothecary(choice.getPlayerId(), true, type, null), choice.getPlayerId()));
            }
        } else if (dialog instanceof DialogApothecaryChoiceParameter) {
            DialogApothecaryChoiceParameter choice = (DialogApothecaryChoiceParameter) dialog;
            String role = roleForPlayer(game, game.getPlayerById(choice.getPlayerId()));
            if (role != null) {
                result.add(new Action("injury:old", "apothecary",
                    "Keep " + presentation.injury(choice.getPlayerStateOld(), choice.getSeriousInjuryOld()), role,
                    new ClientCommandApothecaryChoice(choice.getPlayerId(), choice.getPlayerStateOld(), choice.getSeriousInjuryOld(), choice.getPlayerStateOld()),
                    choice.getPlayerId()));
                result.add(new Action("injury:new", "apothecary",
                    "Choose " + presentation.injury(choice.getPlayerStateNew(), choice.getSeriousInjuryNew()), role,
                    new ClientCommandApothecaryChoice(choice.getPlayerId(), choice.getPlayerStateNew(), choice.getSeriousInjuryNew(), choice.getPlayerStateOld()),
                    choice.getPlayerId()));
            }
        } else if (dialog instanceof DialogBriberyAndCorruptionParameter choice) {
            String role = roleForTeam(game, choice.getTeamId());
            if (role != null) {
                add(result, "argue-reroll:use", "reroll", "Use Bribery and Corruption", role,
                    new ClientCommandUseReRoll(ReRolledActions.ARGUE_THE_CALL, ReRollSources.BRIBERY_AND_CORRUPTION));
                add(result, "argue-reroll:none", "reroll", "Keep original roll", role,
                    new ClientCommandUseReRoll(ReRolledActions.ARGUE_THE_CALL, null));
            }
		} else if (dialog instanceof DialogConfirmEndActionParameter) {
            String role = roleForTeam(game, ((DialogConfirmEndActionParameter) dialog).getTeamId());
			if (role != null) add(result, "confirm-end", "endAction", "Confirm ending action", role, new ClientCommandConfirm());
		} else if (dialog instanceof DialogPlayerChoiceParameter choice && choice.getPlayerChoiceMode() == PlayerChoiceMode.SECRET_WEAPON) {
            String role = roleForTeam(game, choice.getTeamId());
            if (role != null) for (String id : choice.getPlayerIds()) result.add(new Action(
                "secret-weapon:" + id, "secretWeapon", "Resolve " + game.getPlayerById(id).getName(), role,
                new ClientCommandPlayerChoice(PlayerChoiceMode.SECRET_WEAPON, new Player<?>[]{game.getPlayerById(id)}), id));
        } else if (dialog instanceof DialogArgueTheCallParameter) {
			DialogArgueTheCallParameter choice = (DialogArgueTheCallParameter) dialog;
			String role = roleForTeam(game, choice.getTeamId());
			if (role != null) {
				result.add(new Action("argue:no", "argueTheCall", "Do not argue the call", role, new ClientCommandArgueTheCall(new String[0]), choice.getPlayerIds().length == 1 ? choice.getPlayerIds()[0] : null));
				for (String playerId : choice.getPlayerIds()) result.add(new Action("argue:" + playerId, "argueTheCall", "Argue the call for " + game.getPlayerById(playerId).getName(), role,
                    new ClientCommandArgueTheCall(playerId), playerId));
			}
		} else if (dialog instanceof DialogBribesParameter && state.getCurrentStep() != null
			&& (state.getCurrentStep().getId() == StepId.BRIBES || state.getCurrentStep().getId() == StepId.END_TURN)) {
			DialogBribesParameter choice = (DialogBribesParameter) dialog;
			String role = roleForTeam(game, choice.getTeamId());
			if (role != null && choice.getPlayerIds().length > 0 && choice.getMaxNrOfBribes() > 0) {
				InducementType bribe = ("home".equals(role) ? game.getTurnDataHome() : game.getTurnDataAway())
					.getInducementSet().getInducementMapping().keySet().stream()
					.filter(type -> type.hasUsage(Usage.AVOID_BAN)).findFirst().orElse(null);
				if (bribe != null) {
					result.add(new Action("bribe:no", "bribe", "Do not use a bribe", role, new ClientCommandUseInducement(bribe), choice.getPlayerIds().length == 1 ? choice.getPlayerIds()[0] : null));
					for (String playerId : choice.getPlayerIds()) result.add(new Action("bribe:" + playerId, "bribe", "Use a bribe for " + game.getPlayerById(playerId).getName(), role,
                        new ClientCommandUseInducement(bribe, playerId), playerId));
				}
			}
		} else if (dialog instanceof DialogInterceptionParameter) {
			DialogInterceptionParameter choice = (DialogInterceptionParameter) dialog;
			Player<?> thrower = game.getPlayerById(choice.getThrowerId());
			if (thrower != null) add(result, "intercept:none", "interception", "Do not intercept", roleForTeam(game, game.getOtherTeam(thrower.getTeam()).getId()),
				new ClientCommandInterceptorChoice(null, null));
			if (thrower != null) for (Player<?> interceptor : UtilPassing.findInterceptors(game, thrower, game.getPassCoordinate())) {
				String role = roleForPlayer(game, interceptor);
				if (role != null) result.add(new Action("intercept:" + interceptor.getId(), "interception", "Intercept with " + interceptor.getName(), role,
                    new ClientCommandInterceptorChoice(interceptor.getId(), choice.getInterceptionSkill()), interceptor.getId()));
			}
		} else if (dialog == null && game.getTurnMode() == TurnMode.HIT_AND_RUN
			&& state.getCurrentStep() != null && state.getCurrentStep().getId() == StepId.HIT_AND_RUN) {
			String role = game.isHomePlaying() ? "home" : "away";
			for (MoveSquare square : game.getFieldModel().getMoveSquares()) {
				FieldCoordinate target = square.getCoordinate();
				result.add(new Action("hit-and-run:" + target.getX() + ":" + target.getY(),
					"hitAndRun", "Hit and Run to " + target.getX() + ", " + target.getY(), role,
					new ClientCommandFieldCoordinate("home".equals(role) ? target : target.transform()), target));
			}
			add(result, "hit-and-run:decline", "hitAndRunDecline", "Decline Hit and Run", role,
				new ClientCommandEndTurn(TurnMode.HIT_AND_RUN, null));
		} else if (dialog == null && game.getFieldModel().getPushbackSquares().length > 0) {
			pushback(result, game);
		}
		return result;
	}

	private void blockRoll(List<Action> result, Game game, DialogBlockRollPropertiesParameter dialog) {
		String role = roleForTeam(game, dialog.getChoosingTeamId());
		if (role != null && dialog.getBlockRoll() != null) result.addAll(new RerollPromptActions(game, role).blockRoll(dialog));
	}

	private void reroll(List<Action> result, Game game, DialogReRollPropertiesParameter dialog) {
		String role = roleForPlayer(game, game.getPlayerById(dialog.getPlayerId()));
		if (role != null && dialog.getReRolledAction() != null) {
			List<Action> choices = new RerollPromptActions(game, role).reroll(dialog);
			boolean blockProTest = state.getCurrentStep() instanceof StepBlockRoll
				&& "pro-test".equals(((StepBlockRoll) state.getCurrentStep()).getBlockRerollPhase());
			boolean genericProTest = state.getCurrentStep() instanceof AbstractStepWithReRoll
				&& ((AbstractStepWithReRoll) state.getCurrentStep()).getDeferredReRoll() != null
				&& ((AbstractStepWithReRoll) state.getCurrentStep()).getDeferredReRoll().getSuccessful() == null;
			for (Action choice : choices) {
				if (blockProTest || genericProTest) add(result, choice.id.replace("reroll:", blockProTest ? "block-pro-test:" : "pro-test:"), "proTestReroll",
					choice.id.endsWith(":none") ? blockProTest ? "Keep original block dice" : "Keep original roll" : choice.label.split(" for ")[0] + " for Pro test",
					role, choice.command);
				else result.add(choice);
			}
		}
	}
	private void followUp(List<Action> result, Game game) {
		ActingPlayer acting = game.getActingPlayer();
		String role = acting == null ? null : roleForPlayer(game, acting.getPlayer());
		if (role == null) return;
		FieldCoordinate destination = state.getCurrentStep() == null ? null
			: IServerJsonOption.DEFENDER_POSITION.getFrom(null, state.getCurrentStep().toJsonValue());
		result.add(new Action("follow-up:yes", "followUp", "Follow up", role,
			new ClientCommandFollowupChoice(true), destination));
		add(result, "follow-up:no", "followUp", "Do not follow up", role, new ClientCommandFollowupChoice(false));
	}

	private void pushback(List<Action> result, Game game) {
		for (PushbackSquare square : game.getFieldModel().getPushbackSquares()) {
			if (square.isLocked()) continue;
			String role = square.isHomeChoice() ? "home" : "away";
			FieldCoordinate from = source(square);
			Player<?> pushed = from == null ? null : game.getFieldModel().getPlayer(from);
			if (pushed == null) continue;
			Pushback pushback = new Pushback(pushed.getId(), square.getCoordinate());
			FieldCoordinate canonical = square.getCoordinate();
			ClientCommand command = new ClientCommandPushback("away".equals(role) ? pushback.transform() : pushback);
			result.add(new Action("push:" + pushed.getId() + ":" + canonical.getX() + ":" + canonical.getY(), "push",
				"Push to " + canonical.getX() + ", " + canonical.getY(), role, command, canonical));
		}
	}

	private FieldCoordinate source(PushbackSquare square) {
		FieldCoordinate to = square.getCoordinate();
		Direction direction = square.getDirection();
		if (to == null || direction == null) return null;
		switch (direction) {
			case NORTH: return to.add(0, 1);
			case NORTHEAST: return to.add(-1, 1);
			case EAST: return to.add(-1, 0);
			case SOUTHEAST: return to.add(-1, -1);
			case SOUTH: return to.add(0, -1);
			case SOUTHWEST: return to.add(1, -1);
			case WEST: return to.add(1, 0);
			case NORTHWEST: return to.add(1, 1);
			default: return null;
		}
	}

	private String roleForTeam(Game game, String teamId) {
		if (game.getTeamHome() != null && game.getTeamHome().getId().equals(teamId)) return "home";
		if (game.getTeamAway() != null && game.getTeamAway().getId().equals(teamId)) return "away";
		return null;
	}

	private String roleForPlayer(Game game, Player<?> player) {
		if (player == null) return null;
		if (game.getTeamHome().hasPlayer(player)) return "home";
		if (game.getTeamAway().hasPlayer(player)) return "away";
		return null;
	}

	private void add(List<Action> actions, String id, String kind, String label, String role,
		ClientCommand command) {
		actions.add(new Action(id, kind, label, role, command));
	}
}
