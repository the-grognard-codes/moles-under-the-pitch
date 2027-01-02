# Moles Under the Pitch

This context covers match rules, teams, the pitch and match records.

## Language

**MUTP**:
The shorthand for Moles Under the Pitch, the project and its public site.

**Ruleset**:
The underlying mechanics of a game edition, such as BB2025.

**Game mode**:
A variation of a ruleset, such as Sevens, that sets match limits and pitch dimensions and can vary specific procedures the ruleset allows.

**Competition configuration**:
The choices a competition or league makes within a ruleset and game mode, such as team budgets, eligible rosters and skill allowances.

**Match configuration**:
The ruleset, game mode and competition settings fixed when a match is created. Both coaches play under the same terms even if the league changes them before the opponent joins or play resumes.

**Team catalog**:
The versioned set of roster choices and constraints available for creating a team and entering a match.

**Team draft**:
An unfinished selection of players and resources that has not yet been accepted as a saved team.

**Saved team**:
A validated team owned by one account. It can remain valid and editable even when it no longer qualifies for a particular competition.
_Avoid_: Exported team, local roster

**Competition eligibility**:
Whether a team meets the entry requirements for a match under its fixed competition configuration.

**Match team**:
A frozen copy of a saved team selected for one match, including its team and player names. Changes to the saved team do not change this copy.

**Jersey number**:
The number displayed for a player within a team, unique among that team's players.

**Pitch**:
The playing surface defined by the game mode, including both end zones and the wide and central zones. The standard pitch measures 26 by 15 squares. Its squares have the same identities from either coach's viewpoint.
_Avoid_: Game board (when naming the playing surface)

**Coach view**:
A coach's view of the pitch from their own end toward the opposing half. Opposing coaches see the same match from opposite ends.

**Top-down view**:
A view of the pitch directly from above, used to inspect crowded positions while retaining the same square and player identities.

**Staged placement**:
A player position change during setup or a kick-off event that every viewer sees live. The match records the resulting positions at confirmation or when a player enters a trap door during Quick Snap.
_Avoid_: Provisional move (which names client-side movement forecasts)

**Match checkpoint**:
The private state from which an unfinished match resumes at its last accepted decision. It carries no history. Staged placements are excluded.

**Match record**:
One accepted decision with its revealed outcomes, phase markers and public changes, or the match's starting state at revision zero. Live play, catch-up and replay all use it.

**Catch-up tail**:
The recent public changes a reconnecting viewer can use to catch up. Earlier changes are available in the match transcript.

**Request receipt**:
The stored outcome of an identified request. A coach can resend a request after losing the reply and recover its outcome without applying the decision twice.

**Keyframe**:
The complete recorded part of the public view at one point in a match, from which a reader can start instead of at the beginning.

**Match transcript**:
The ordered, durable match records and keyframes of one match, with its chat. A confirmed setup or kick-off event appears as its final positions.

**Match replay**:
A read-only view reconstructed from stored match records and keyframes after a match finishes.

**Public view**:
What every viewer of a match may know at one point in it.

**Coach's offer**:
The choices the server currently offers one coach, private to that coach.

**Computer coach**:
A coach that chooses from its offers automatically for the rulesets and game modes it supports.

**Turn play (`turnPlay`)**:
The playable part of a numbered team turn, including its player activations and pending decisions that determine how play ends.

**Player activation**:
The part of team-turn play in which one player acts, including the reactions needed to resolve that player's action.

**Turn cleanup (`turnCleanup`)**:
The decisions and effects that follow a settled touchdown, turnover, or voluntary end of a team turn.

**Drive end (`driveEnd`)**:
The closing recovery, removals, and expiration of effects after a touchdown or half boundary.

**Half end (`halfEnd`)**:
The transition after a half and its applicable cleanup, before the following half begins or the match ends.

**Match end (`matchEnd`)**:
The terminal phase that settles applicable match-ending choices and the final result.

**Drive start (`driveStart` / `kickoff`)**:
The phase from pre-setup decisions through team setup, the kick-off event, and ball settlement before the first numbered turn.

**Turn start (`turnStart`)**:
The initialization and start-of-turn choices before the first playable selection of a numbered team turn.
