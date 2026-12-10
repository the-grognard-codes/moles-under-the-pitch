import { validatePhaseCursor, type PhaseCursor } from './match-record-protocol.ts';
import { decodeTeamColors, type TeamColors } from './team-colors.ts';
import { decodeRouteStep, type RouteStep } from './route-protocol.ts';
import { parseUniqueJson } from './saved-team-protocol.ts';
import type { MatchRole } from './prepared-match-protocol.ts';
import { skillMarkerCatalog } from './generated-skill-markers.ts';
import { decodeComputerPolicyContext, type ComputerPolicyContext } from './computer-policy-protocol.ts';
import { decodeBlockContext, decodeBlockHighlight } from './block-context.ts';
import { MAX_CHAT_MESSAGES } from './chat-protocol.ts';
import type { BlockContext, BlockHighlight } from './block-context.ts';

import { isLimitedActionKind, type LimitedActionKind } from './limited-action-presentation.ts';
import { isNegativeCondition, type NegativeCondition } from './negative-condition-presentation.ts';

export type PlayerSkillMarkers = { version: 1; entries: { id: string; category: string; origin: 'base' | 'acquired' }[]; details: string[] };

export type SetupCode = 'ACCEPTED' | 'SESSION_UNAVAILABLE' | 'NOT_ACTIVATED' | 'WRONG_ACTOR' | 'WRONG_PHASE' | 'WRONG_PLAYER' | 'ILLEGAL_PLACEMENT' | 'ILLEGAL_SETUP' | 'PROMPT_MISMATCH' | 'INVALID_OPTION' | 'REQUEST_ID_REUSED' | 'REQUEST_HISTORY_LIMIT' | 'SAVE_HISTORY_LIMIT' | 'SAVE_RESUME_UNAVAILABLE' | 'SAVE_PROPOSAL_PENDING' | 'SAVE_PROPOSAL_MISSING' | 'SAVE_PROPOSAL_MISMATCH' | 'SAVE_PROPOSAL_OWNER' | 'MATCH_SUSPENDED' | 'MATCH_NOT_SUSPENDED' | 'MATCH_ABANDONED' | 'STALE_REVISION' | 'INVALID_REQUEST' | 'NOT_FOUND' | 'AUTHENTICATION_REQUIRED' | 'PERSISTENCE_FAILED' | 'SNAPSHOT_UNSUPPORTED' | 'REPLAY_UNSUPPORTED' | 'MATCH_COMPLETED' | 'MATCH_OUTCOME_UNKNOWN' | 'COMPLETION_CONFLICT' | 'REPLAY_LIMIT' | 'RECOVERY_UNSUPPORTED' | 'RECOVERY_CORRUPT' | 'RECOVERY_CONFLICT' | 'RECOVERY_LIMIT' | 'MATCH_SIZE_LIMIT' | 'MATCH_QUARANTINED' | 'ACTIVATION_LIMIT';
export type OffPitchCategory = 'pitch' | 'reserve' | 'knockedOut' | 'casualty' | 'sentOff' | 'other';
export type SetupPlayer = { id: string; name: string; slot: number; role: MatchRole; x: number | null; y: number | null; state: string; art?: { rosterId: string; positionId: string } | null; number?: number; position?: string; positionRace?: string; positionRole?: string; status?: string; ma?: number; st?: number; ag?: number; pa?: number; av?: number; skills?: string[]; skillMarkers?: PlayerSkillMarkers; limitedAction?: LimitedActionKind; conditions?: NegativeCondition[]; offPitch?: OffPitchCategory };
export type SetupPrompt = { id: string; actor: MatchRole; kind: 'coin' | 'receive'; options: ('heads' | 'tails' | 'receive' | 'kick')[] };
export type ActionTarget = { playerId: string } | { x: number; y: number };
export type SetupAction = { id: string; label: string; actor: MatchRole; kind: string; target?: ActionTarget | null; sourcePlayerId?: string | null };
export type PlayerActionMenuEntry = { playerId: string; kind: string; spent: boolean };
export type MatchTeamArt = { colors?: TeamColors; rosterId: string; league: string | null };
export type TeamResources = { apothecaries: number; assistantCoaches: number; cheerleaders: number; bribes?: number };
export type SaveResumeStatus = { status: 'ACTIVE' | 'SAVE_PENDING' | 'SUSPENDED' | 'RESUME_PENDING' | 'ABANDONED'; proposalId?: string | null; proposer: MatchRole | null; expiresAt: number | null };
export type Reaction = { id?: string; actor: MatchRole; title: string; detail?: string; expiresAt: number; serverNow: number; allowanceMs?: number };
export type MatchClock = { activeRole: MatchRole | null; turnElapsedMs: number; homeReserveMs: number; awayReserveMs: number };
type RangeGuidance = { playerId: string; from: { x: number; y: number }; weatherPenalty: number; rangeLimited: boolean; ranges: string[] };
export type PassingRanges = RangeGuidance & ({ version: 1 } | { version: 2; action: 'throwTeamMate' | 'kickMateTo'; targets: (number | null)[][] }
  | { version: 3; action: 'pass' | 'bomb'; hailMary: boolean });
export type KickoffPresentation = { version: 1; event: 'QUICK_SNAP' | 'CHARGE' | 'HIGH_KICK' | 'SOLID_DEFENCE'; actor: MatchRole; stage: 'selection' | 'movement'; allowed: number; completed: number; selected: number; participantIds?: string[] };
export type DriveTrackerPresentation = { version: 1; receivingRole: MatchRole; phase: 'KICKING_SETUP' | 'RECEIVING_SETUP' | 'KICK_TARGET' | 'KICKOFF'; secretWeapons: boolean; knockouts: boolean; event: KickoffPresentation['event'] | null; eventComplete: boolean };
export type MovementForecast = { version: 1 | 2; playerId: string; steps: RouteStep[] };
export type BallState = { version: 1; carrierPlayerId: string | null; inPlay: boolean; moving: boolean };
export type ThreatGuidance = { version: 1; eligiblePlayerIds: string[]; zonePlayerIds: string[] };
export type BlockPreview = { version: 1; rolls: { playerId: string; targetPlayerId: string; dice: number; highlight?: BlockHighlight }[];
  multiple?: { actionId: string; context: BlockContext }[] };
const publicDecisionKinds = ['coin', 'receive', 'setup', 'kickoff', 'touchback', 'kickoffEvent', 'turn',
  'blockDie', 'rerollDie', 'reroll', 'push', 'followUp', 'skill', 'kickSkill', 'apothecary', 'interception',
  'argueTheCall', 'bribe', 'endAction', 'secretWeapon', 'pileDriver', 'hitAndRun', 'reaction', 'reactionMovement', 'engine', 'none'] as const;
export type PublicDecisionKind = typeof publicDecisionKinds[number];
export type SetupState = { phaseCursor?: PhaseCursor; gateRef?: string; chatWatermark?: number; decisionKind?: PublicDecisionKind; stopReason?: 'MATCH_SIZE_LIMIT'; stageSeq?: number; setupAdjustmentsExhausted?: true; savedFormations?: { name: string; index: number }[]; blockContext?: BlockContext; computer?: ComputerPolicyContext; projectionVersion?: 2 | 3 | 4; matchId: string; revision: number; callerRole: MatchRole | 'spectator'; phase: 'PRE_MATCH' | 'SETUP' | 'READY_FOR_KICKOFF' | 'PLAY' | 'FULL_TIME'; actor: MatchRole; prompt: SetupPrompt | null; players: SetupPlayer[]; weather: string; homeRerolls: number; awayRerolls: number; actions: SetupAction[]; playerActionMenu?: PlayerActionMenuEntry[]; turn: number; turnMode: string; ball: { x: number; y: number } | null; activePlayerId: string | null; activePlayerAction?: string; half: number; homeTurn: number; awayTurn: number; homeScore: number; awayScore: number; drive: number; homeTeamName?: string; awayTeamName?: string; homeTeamArt?: MatchTeamArt; awayTeamArt?: MatchTeamArt; homeResources?: TeamResources; awayResources?: TeamResources; saveResume?: SaveResumeStatus; clock?: MatchClock; passing?: PassingRanges; kickoff?: KickoffPresentation; driveTracker?: DriveTrackerPresentation; ballState?: BallState; kickPreview?: { deviation: { x: number; y: number }; withKick: { x: number; y: number } }; movementForecast?: MovementForecast; threats?: ThreatGuidance; blockPreview?: BlockPreview; reaction?: Reaction };
export type SetupResponse = { version: 1; type: 'setupState'; requestId: string | null; code: SetupCode; duplicate: boolean; state: SetupState | null; setupErrors?: string[] };
const codes = new Set<SetupCode>(['ACCEPTED','SESSION_UNAVAILABLE','NOT_ACTIVATED','WRONG_ACTOR','WRONG_PHASE','WRONG_PLAYER','ILLEGAL_PLACEMENT','ILLEGAL_SETUP','PROMPT_MISMATCH','INVALID_OPTION','REQUEST_ID_REUSED','REQUEST_HISTORY_LIMIT','SAVE_HISTORY_LIMIT','SAVE_RESUME_UNAVAILABLE','SAVE_PROPOSAL_PENDING','SAVE_PROPOSAL_MISSING','SAVE_PROPOSAL_MISMATCH','SAVE_PROPOSAL_OWNER','MATCH_SUSPENDED','MATCH_NOT_SUSPENDED','MATCH_ABANDONED','STALE_REVISION','INVALID_REQUEST','NOT_FOUND','AUTHENTICATION_REQUIRED','PERSISTENCE_FAILED','SNAPSHOT_UNSUPPORTED','REPLAY_UNSUPPORTED','MATCH_COMPLETED','MATCH_OUTCOME_UNKNOWN','COMPLETION_CONFLICT','REPLAY_LIMIT','RECOVERY_UNSUPPORTED','RECOVERY_CORRUPT','RECOVERY_CONFLICT','RECOVERY_LIMIT','MATCH_SIZE_LIMIT','MATCH_QUARANTINED','ACTIVATION_LIMIT']);
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
function object(value: unknown, keys: string[]) { if (!value || typeof value !== 'object' || Array.isArray(value)) throw Error('Expected object'); const result = value as Record<string, unknown>; if (Object.keys(result).length !== keys.length || keys.some(key => !Object.hasOwn(result, key))) throw Error('Unexpected fields'); return result; }
function role(value: unknown): asserts value is MatchRole { if (value !== 'home' && value !== 'away') throw Error('Invalid role'); }
function text(value: unknown, maximum = 100): asserts value is string { if (typeof value !== 'string' || !value || value.length > maximum) throw Error('Invalid text'); }
function integer(value: unknown, maximum = 5_000_000): asserts value is number { if (!Number.isSafeInteger(value) || (value as number) < 0 || (value as number) > maximum) throw Error('Invalid integer'); }
export function decodeSetupStateValue(value: unknown, audience: boolean | 'computer' = false): SetupState {
	const spectator = audience === true;
	const live = spectator || audience === 'computer';
	const base = ['matchId','revision','callerRole','phase','actor','prompt','players','weather','homeRerolls','awayRerolls','actions','turn','turnMode','ball','activePlayerId','half','homeTurn','awayTurn','homeScore','awayScore','drive'];
	if (!value || typeof value !== 'object' || Array.isArray(value)) throw Error('Expected object');
	const source = value as Record<string, unknown>; const keys = Object.keys(source);
	const detailsV4 = source.projectionVersion === 4;
	const artV2 = source.projectionVersion === 2 || source.projectionVersion === 3 || detailsV4;
	const targetsV3 = source.projectionVersion === 3 || detailsV4;
	const required = artV2 ? [...base, 'projectionVersion', ...(detailsV4 ? ['homeTeamName','awayTeamName','homeResources','awayResources'] : [])] : base;
	if ((source.projectionVersion !== undefined && !artV2) || required.some(key => !Object.hasOwn(source, key)) || keys.some(key => !required.includes(key) && key !== 'saveResume' && key !== 'clock' && key !== 'passing' && key !== 'kickoff' && key !== 'ballState' && key !== 'kickPreview' && key !== 'movementForecast' && key !== 'homeTeamArt' && key !== 'awayTeamArt' && key !== 'threats' && key !== 'driveTracker' && key !== 'blockPreview' && key !== 'blockContext' && key !== 'playerActionMenu' && key !== 'activePlayerAction' && key !== 'reaction' && key !== 'computer' && key !== 'savedFormations' && key !== 'stopReason' && key !== 'stageSeq' && key !== 'setupAdjustmentsExhausted' && key !== 'decisionKind' && key !== 'chatWatermark' && key !== 'phaseCursor' && key !== 'gateRef') || (Object.hasOwn(source, 'clock') || Object.hasOwn(source, 'passing') || Object.hasOwn(source, 'kickoff') || Object.hasOwn(source, 'ballState') || Object.hasOwn(source, 'kickPreview') || Object.hasOwn(source, 'movementForecast') || Object.hasOwn(source, 'homeTeamArt') || Object.hasOwn(source, 'awayTeamArt') || Object.hasOwn(source, 'threats') || Object.hasOwn(source, 'driveTracker') || Object.hasOwn(source, 'blockPreview') || Object.hasOwn(source, 'blockContext') || Object.hasOwn(source, 'playerActionMenu') || Object.hasOwn(source, 'activePlayerAction') || Object.hasOwn(source, 'reaction') || Object.hasOwn(source, 'computer')) && !detailsV4) throw Error('Unexpected fields');
    if (Object.hasOwn(source, 'chatWatermark')) {
        if (!detailsV4) throw Error('Unexpected chat watermark');
        integer(source.chatWatermark, MAX_CHAT_MESSAGES);
    }
    const hasPublicDecision = Object.hasOwn(source, 'decisionKind');
    if (hasPublicDecision && (!detailsV4 || !publicDecisionKinds.includes(source.decisionKind as PublicDecisionKind)
      || (source.decisionKind === 'none') !== (source.phase === 'FULL_TIME'))) throw Error('Invalid public decision');
    if (Object.hasOwn(source, 'phaseCursor')) {
        if (!hasPublicDecision) throw Error('Missing public decision for phase cursor');
        validatePhaseCursor(source.phaseCursor);
    }
    if (Object.hasOwn(source, 'gateRef') && (!source.phaseCursor || source.callerRole !== source.actor
        || source.decisionKind === 'none' || source.gateRef !== source.matchId + ':' + source.revision + ':gate'))
        throw Error('Invalid coach gate reference');
    if (Object.hasOwn(source, 'stopReason') && (source.stopReason !== 'MATCH_SIZE_LIMIT' || source.phase !== 'FULL_TIME')) throw Error('Invalid stop reason');

    if (source.stageSeq !== undefined) {
        integer(source.stageSeq, 100);
        if (!live || source.stageSeq === 0 || !detailsV4) throw Error('Invalid placement sequence');
    }
    if (source.setupAdjustmentsExhausted !== undefined && (!live || !detailsV4
        || source.setupAdjustmentsExhausted !== true || source.phase !== 'SETUP' || source.stageSeq !== 100))
        throw Error('Invalid setup adjustment limit');
    if (Object.hasOwn(source, 'savedFormations')) {
        if (!detailsV4 || source.phase !== 'SETUP' || source.turnMode !== 'SETUP' || source.callerRole !== source.actor
            || !Array.isArray(source.savedFormations) || source.savedFormations.length < 1 || source.savedFormations.length > 3) throw Error('Invalid saved formation controls');
        source.savedFormations.forEach((value, index) => {
            const entry = object(value, ['name', 'index']);
            if (entry.index !== index || typeof entry.name !== 'string' || entry.name !== entry.name.trim()
                || !/^[A-Za-z0-9 .,!?()'&+_:/-]{1,16}$/.test(entry.name)) throw Error('Invalid saved formation button');
        });
    }
	if (Object.hasOwn(source, 'computer')) {
		if (audience !== 'computer') throw Error('Private computer context outside computer connection');
		role(source.callerRole);
		decodeComputerPolicyContext(source.computer);
	}
	if (Object.hasOwn(source, 'reaction')) {
		const value = source.reaction;
		const hasDetail = !!value && typeof value === 'object' && Object.hasOwn(value, 'detail');
		const hasAllowance = !!value && typeof value === 'object' && Object.hasOwn(value, 'allowanceMs');
		const hasId = !!value && typeof value === 'object' && Object.hasOwn(value, 'id');
		const reaction = object(value, ['actor', 'title', 'expiresAt', 'serverNow', ...(hasId ? ['id'] : []),
			...(hasDetail ? ['detail'] : []), ...(hasAllowance ? ['allowanceMs'] : [])]);
		if (hasPublicDecision ? hasId !== (reaction.actor === source.callerRole) : !hasId)
			throw Error('Invalid reaction identity scope');
		if (hasAllowance) { integer(reaction.allowanceMs, Number.MAX_SAFE_INTEGER); if ((reaction.allowanceMs as number) <= 0) throw Error('Invalid reaction allowance'); }
		if (hasId) text(reaction.id, 200);
		role(reaction.actor); text(reaction.title, 200);
		if (hasDetail) text(reaction.detail, 1000);
		integer(reaction.expiresAt, Number.MAX_SAFE_INTEGER); integer(reaction.serverNow, Number.MAX_SAFE_INTEGER);
		if (source.phase !== 'PLAY') throw Error('Invalid reaction context');
	}
	if (Object.hasOwn(source, 'homeTeamArt') !== Object.hasOwn(source, 'awayTeamArt')) throw Error('Incomplete team art');
    if (Object.hasOwn(source, 'homeTeamArt')) for (const key of ['homeTeamArt', 'awayTeamArt']) {
        const colored = !!source[key] && typeof source[key] === 'object' && Object.hasOwn(source[key] as object, 'colors');
        const art = object(source[key], ['rosterId', 'league', ...(colored ? ['colors'] : [])]);
        if (colored) decodeTeamColors(art.colors); text(art.rosterId, 60);
        if (art.league !== null) text(art.league, 100);
    }
	if (Object.hasOwn(source, 'driveTracker')) {
		const tracker = object(source.driveTracker, ['version','receivingRole','phase','secretWeapons','knockouts','event','eventComplete']);
		role(tracker.receivingRole);
		if (tracker.version !== 1 || typeof tracker.secretWeapons !== 'boolean' || typeof tracker.knockouts !== 'boolean'
			|| typeof tracker.eventComplete !== 'boolean' || !['KICKING_SETUP','RECEIVING_SETUP','KICK_TARGET','KICKOFF'].includes(tracker.phase as string)
			|| tracker.event !== null && !['QUICK_SNAP','CHARGE','HIGH_KICK','SOLID_DEFENCE'].includes(tracker.event as string)
			|| tracker.event === null && tracker.eventComplete
			|| tracker.phase !== 'KICKOFF' && tracker.event !== null
			|| source.phase !== (tracker.phase === 'KICK_TARGET' ? 'READY_FOR_KICKOFF' : tracker.phase === 'KICKOFF' ? 'PLAY' : 'SETUP'))
			throw Error('Invalid drive tracker');
	}
	const result = source; text(result.matchId, 36); if (!uuid.test(result.matchId)) throw Error('Invalid match'); integer(result.revision, 2147483646); if (!(spectator && result.callerRole === 'spectator')) role(result.callerRole); role(result.actor);
	if ((result.phase !== 'PRE_MATCH' && result.phase !== 'SETUP' && result.phase !== 'READY_FOR_KICKOFF' && result.phase !== 'PLAY' && result.phase !== 'FULL_TIME') || !Array.isArray(result.players) || result.players.length > 32) throw Error('Invalid state'); text(result.weather); integer(result.homeRerolls, 100); integer(result.awayRerolls, 100); integer(result.turn); text(result.turnMode); integer(result.half, 2); if (result.half < 1) throw Error('Invalid half'); integer(result.homeTurn, 8); integer(result.awayTurn, 8); integer(result.homeScore, 100); integer(result.awayScore, 100); integer(result.drive, 100); if (result.drive < 1) throw Error('Invalid drive');
	const players = result.players.map(value => { const cardFields = detailsV4 && value && typeof value === 'object' && !Array.isArray(value) ? ['status','positionRace','positionRole','skillMarkers','limitedAction','conditions'].filter(key => Object.hasOwn(value, key)) : []; const player = object(value, [...(artV2 ? ['id','name','slot','role','x','y','state','art'] : ['id','name','slot','role','x','y','state']), ...(detailsV4 ? ['number','position','ma','st','ag','pa','av','skills','offPitch'] : []), ...cardFields]); text(player.id); text(player.name); integer(player.slot, 16); if (player.slot < 1) throw Error('Invalid slot'); role(player.role); text(player.state); if ((player.x === null) !== (player.y === null)) throw Error('Invalid coordinate'); if (player.x !== null) { integer(player.x, 25); integer(player.y, 14); } if (artV2 && player.art !== null) { const art = object(player.art, ['rosterId','positionId']); text(art.rosterId, 60); text(art.positionId, 60); } if (detailsV4) { integer(player.number, 99); if (player.number < 1) throw Error('Invalid number'); text(player.position); for (const stat of ['ma','st','ag','pa','av']) integer(player[stat], 30); if (!Array.isArray(player.skills) || player.skills.length > 64) throw Error('Invalid skills'); for (const skill of player.skills) text(skill, 100); if (!['pitch','reserve','knockedOut','casualty','sentOff','other'].includes(player.offPitch as string) || (player.x !== null) !== (player.offPitch === 'pitch')) throw Error('Invalid off-pitch category'); if (Object.hasOwn(player, 'status')) text(player.status); if (Object.hasOwn(player, 'positionRace') !== Object.hasOwn(player, 'positionRole')) throw Error('Incomplete position subtype'); if (Object.hasOwn(player, 'positionRace')) { text(player.positionRace); text(player.positionRole); } if (Object.hasOwn(player, 'skillMarkers')) decodePlayerSkillMarkers(player.skillMarkers); if (Object.hasOwn(player, 'conditions') && (!Array.isArray(player.conditions) || player.conditions.length > 6 || player.conditions.some(kind => !isNegativeCondition(kind)) || new Set(player.conditions).size !== player.conditions.length)) throw Error('Invalid negative conditions'); if (Object.hasOwn(player, 'limitedAction') && (!isLimitedActionKind(player.limitedAction) || player.x === null || result.phase !== 'PLAY')) throw Error('Invalid limited action tag'); } return player as SetupPlayer; });
	if (new Set(players.map(player => player.id)).size !== players.length) throw Error('Repeated player');
    if (Object.hasOwn(source, 'activePlayerAction')) {
        text(source.activePlayerAction, 60);
        if (source.activePlayerId === null) throw Error('Action without active player');
    }
    if (Object.hasOwn(source, 'playerActionMenu')) {
        if (source.phase !== 'PLAY' || !Array.isArray(source.playerActionMenu) || source.playerActionMenu.length > 1024) throw Error('Invalid player action menu');
        const entries = source.playerActionMenu.map(value => {
            const entry = object(value, ['playerId', 'kind', 'spent']);
            text(entry.playerId); text(entry.kind, 60);
            if (typeof entry.spent !== 'boolean' || !players.some(player => player.id === entry.playerId)) throw Error('Invalid player action menu entry');
            return entry;
        });
        if (new Set(entries.map(entry => `${entry.playerId}:${entry.kind}`)).size !== entries.length) throw Error('Repeated player action menu entry');
    }

	if (!Array.isArray(result.actions) || result.actions.length > 8192) throw Error('Invalid actions');
	const actions = result.actions.map(value => { const action = object(value, targetsV3 ? ['id','label','actor','kind','target', ...(detailsV4 ? ['sourcePlayerId'] : [])] : ['id','label','actor','kind']); text(action.id, 200); text(action.label, 200); role(action.actor); text(action.kind, 60); if (targetsV3 && action.target !== null) { if (typeof action.target !== 'object' || Array.isArray(action.target)) throw Error('Invalid target'); const target = action.target as Record<string, unknown>; if (Object.hasOwn(target, 'playerId')) { const player = object(target, ['playerId']); text(player.playerId); if (!players.some(value => value.id === player.playerId)) throw Error('Unknown target player'); } else { const square = object(target, ['x','y']);
      if (action.kind === 'puntDirection') {
        if (typeof square.x !== 'number' || typeof square.y !== 'number') throw Error('Invalid punt direction');
        integer(square.x + 1, 27); integer(square.y + 1, 16);
        const source = players.find(player => player.id === action.sourcePlayerId);
        if (source?.x == null || source.y == null || Math.abs(source.x - square.x) + Math.abs(source.y - square.y) !== 1)
          throw Error('Invalid punt direction');
      } else { integer(square.x, 25); integer(square.y, 14); } } } if (detailsV4 && action.sourcePlayerId !== null && (typeof action.sourcePlayerId !== 'string' || !players.some(player => player.id === action.sourcePlayerId && player.role === action.actor))) throw Error('Invalid action source'); return action as SetupAction; });
	if (hasPublicDecision && (actions.some(action => action.actor !== source.callerRole)
		|| source.actor !== source.callerRole && ['playerActionMenu', 'movementForecast', 'blockPreview', 'threats'].some(field => Object.hasOwn(source, field))
		|| source.prompt !== null && (source.actor !== source.callerRole || !(source.prompt && typeof source.prompt === 'object'
			&& 'actor' in source.prompt && source.prompt.actor === source.callerRole))))
		throw Error('Private offer outside its coach view');
	for (const action of actions) {
		if (!['reactiveSkill', 'reactiveSquare', 'reactionMove', 'reactionEnd'].includes(action.kind)) continue;
		const reaction = source.reaction as Reaction | undefined;
		if (!detailsV4 || !reaction || action.actor !== reaction.actor) throw Error('Invalid reactive action context');
		if (['reactiveSquare', 'reactionMove'].includes(action.kind) && (!action.target || !('x' in action.target)))
			throw Error('Reactive action requires a square');
		if (action.kind === 'reactionMove' && !action.sourcePlayerId) throw Error('Reactive move requires a source');
		if (action.kind === 'reactionEnd' && action.target !== null) throw Error('Invalid reaction end target');
	}
	if (detailsV4) {
		text(result.homeTeamName, 100); text(result.awayTeamName, 100);
		for (const key of ['homeResources','awayResources']) {
			const resourceValue = result[key];
			const hasBribes = !!resourceValue && typeof resourceValue === 'object' && Object.hasOwn(resourceValue, 'bribes');
			const resources = object(resourceValue, ['apothecaries','assistantCoaches','cheerleaders', ...(hasBribes ? ['bribes'] : [])]);
			integer(resources.apothecaries, 20); integer(resources.assistantCoaches, 20); integer(resources.cheerleaders, 20);
			if (hasBribes) integer(resources.bribes, 100);
		}
	}
	if (new Set(actions.map(action => action.id)).size !== actions.length) throw Error('Repeated action');
	if (Object.hasOwn(result, 'blockContext')) {
		if (result.phase !== 'PLAY') throw Error('Block outside play');
		decodeBlockContext(result.blockContext, players);
	}
	if (Object.hasOwn(result, 'blockPreview')) {
		const hasMultiple = !!result.blockPreview && typeof result.blockPreview === 'object' && Object.hasOwn(result.blockPreview, 'multiple');
		const preview = object(result.blockPreview, ['version', 'rolls', ...(hasMultiple ? ['multiple'] : [])]);
		if (preview.version !== 1 || result.phase !== 'PLAY' || !Array.isArray(preview.rolls) || preview.rolls.length > 256)
			throw Error('Invalid block preview');
		const pairs = new Set<string>();
		for (const value of preview.rolls) {
			const hasHighlight = !!value && typeof value === 'object' && Object.hasOwn(value, 'highlight');
			const roll = object(value, ['playerId', 'targetPlayerId', 'dice', ...(hasHighlight ? ['highlight'] : [])]);
			if (hasHighlight) {
				const highlight = decodeBlockHighlight(roll.highlight, players);
				if (highlight.playerId !== roll.playerId || highlight.targetPlayerId !== roll.targetPlayerId) throw Error('Mismatched block forecast');
			}
			const attacker = players.find(player => player.id === roll.playerId);
			const defender = players.find(player => player.id === roll.targetPlayerId);
			const key = `${roll.playerId}:${roll.targetPlayerId}`;
			if (!attacker || !defender || attacker.role === defender.role || attacker.x === null || attacker.y === null
				|| defender.x === null || defender.y === null || pairs.has(key)
				|| Math.max(Math.abs(attacker.x - defender.x), Math.abs(attacker.y - defender.y)) !== 1
				|| ![1, 2, 3, -2, -3].includes(roll.dice as number)) throw Error('Invalid potential block');
			pairs.add(key);
		}
		if (hasMultiple) {
			if (!Array.isArray(preview.multiple) || !preview.multiple.length || preview.multiple.length > 240) throw Error('Invalid Multiple Block forecasts');
			const ids = new Set<string>();
			for (const item of preview.multiple) {
				const option = object(item, ['actionId','context']); text(option.actionId, 200);
				if (ids.has(option.actionId as string)) throw Error('Duplicate Multiple Block option');
				ids.add(option.actionId as string); decodeBlockContext(option.context, players);
			}
		}
	}
	let ball: { x: number; y: number } | null = null;
	if (result.ball !== null) { const value = object(result.ball, ['x','y']); integer(value.x, 25); integer(value.y, 14); ball = value as { x: number; y: number }; }
	if (Object.hasOwn(result, 'kickPreview')) {
        const preview = object(result.kickPreview, ['deviation', 'withKick']);
        for (const key of ['deviation', 'withKick']) {
            const square = object(preview[key], ['x', 'y']);
            if (!Number.isSafeInteger(square.x) || !Number.isSafeInteger(square.y)
                || (square.x as number) < -6 || (square.x as number) > 31
                || (square.y as number) < -6 || (square.y as number) > 20) throw Error('Invalid Kick preview');
        }
    }
    if (Object.hasOwn(result, 'ballState')) {
		const state = object(result.ballState, ['version', 'carrierPlayerId', 'inPlay', 'moving']);
		if (state.version !== 1) throw Error('Invalid ball-state version');
		if (typeof state.inPlay !== 'boolean' || typeof state.moving !== 'boolean') throw Error('Invalid native ball flags');
		if (state.carrierPlayerId !== null) {
			if (!state.inPlay || state.moving) throw Error('Invalid native possession');
			text(state.carrierPlayerId);
			const carrier = players.find(player => player.id === state.carrierPlayerId);
			if (!ball || !carrier || carrier.x !== ball.x || carrier.y !== ball.y) throw Error('Invalid ball carrier');
		}
	}
	if (result.activePlayerId !== null) text(result.activePlayerId);
	let movementForecast: MovementForecast | undefined;
	if (Object.hasOwn(result, 'movementForecast')) {
		const value = object(result.movementForecast, ['version', 'playerId', 'steps']);
		const mover = players.find(player => player.id === value.playerId);
		if (![1, 2].includes(value.version as number) || result.phase !== 'PLAY' || !mover || mover.id !== result.activePlayerId
			|| mover.x === null || mover.y === null || !Array.isArray(value.steps) || value.steps.length < 1 || value.steps.length > (value.version === 2 ? 24 : 8))
			throw Error('Invalid movement forecast');
		const steps = value.steps.map(step => decodeRouteStep(step, value.version === 2 ? 3 : 2));
		if (new Set(steps.map(step => `${step.x},${step.y}`)).size !== steps.length
			|| steps.some(step => !actions.some(action => {
				const reactionMove = action.kind === 'reactionMove' && action.actor === mover.role
					&& ['PASS_BLOCK', 'KICKOFF_RETURN'].includes(result.turnMode as string);
				const jumping = value.version === 2 && (action.kind === 'jump'
					|| reactionMove && !!step.checks?.some(check => check.name === 'Jump'));
				return (action.kind === 'move' || reactionMove || jumping) && action.sourcePlayerId === mover.id
					&& Math.max(Math.abs(step.x - mover.x!), Math.abs(step.y - mover.y!)) === (jumping ? 2 : 1)
					&& !!step.checks?.some(check => check.name === 'Jump') === jumping
					&& action.target && 'x' in action.target && action.target.x === step.x && action.target.y === step.y;
			})))
			throw Error('Unavailable movement forecast');
        if (steps.some(step => step.checks?.some(check => ['Pickup', 'Ball scatter'].includes(check.name))
          && (!ball || ball.x !== step.x || ball.y !== step.y || !result.ballState
            || !(result.ballState as Record<string, unknown>).inPlay || !(result.ballState as Record<string, unknown>).moving)))
          throw Error('Unavailable ball contact');
		movementForecast = { version: value.version as 1 | 2, playerId: mover.id, steps };
	}
	let prompt: SetupPrompt | null = null;
	if (result.prompt !== null) { const value = object(result.prompt, ['id','actor','kind','options']); text(value.id); role(value.actor); if ((value.kind !== 'coin' && value.kind !== 'receive') || !Array.isArray(value.options) || value.options.length !== 2) throw Error('Invalid prompt'); const expected = value.kind === 'coin' ? ['heads','tails'] : ['receive','kick']; if (!value.options.every(option => typeof option === 'string' && expected.includes(option)) || new Set(value.options).size !== 2) throw Error('Invalid options'); prompt = value as SetupPrompt; }
	let saveResume: SaveResumeStatus | undefined;
	let clock: MatchClock | undefined;
	let passing: PassingRanges | undefined;
	let kickoff: KickoffPresentation | undefined;
	if (Object.hasOwn(result, 'kickoff')) {
		const hasParticipants = !!result.kickoff && typeof result.kickoff === 'object' && Object.hasOwn(result.kickoff, 'participantIds');
		const value = object(result.kickoff, ['version','event','actor','stage','allowed','completed','selected', ...(hasParticipants ? ['participantIds'] : [])]);
		if (hasParticipants && (!Array.isArray(value.participantIds) || value.participantIds.length > 16
			|| new Set(value.participantIds).size !== value.participantIds.length
			|| value.stage === 'selection' && value.participantIds.length !== value.selected
			|| value.participantIds.some(id => !players.some(player => player.id === id && player.role === value.actor)))) throw Error('Invalid kickoff participants');
		role(value.actor); integer(value.allowed, 32); integer(value.completed, 32); integer(value.selected, 32);
		if (value.version !== 1 || !['QUICK_SNAP','CHARGE','HIGH_KICK','SOLID_DEFENCE'].includes(value.event as string)
			|| !['selection','movement'].includes(value.stage as string) || (value.completed as number) > (value.allowed as number)
			|| (value.selected as number) > (value.allowed as number) || result.phase !== 'PLAY') throw Error('Invalid kickoff guidance');
		kickoff = value as KickoffPresentation;
	}
	if (Object.hasOwn(result, 'threats')) {
		const value = object(result.threats, ['version', 'eligiblePlayerIds', 'zonePlayerIds']);
		const charge = result.turnMode === 'BLITZ' || kickoff?.event === 'CHARGE' && kickoff.actor === result.callerRole;
		if (value.version !== 1 || result.phase !== 'PLAY' || result.callerRole === 'spectator' || result.actor !== result.callerRole
			|| result.turnMode !== 'REGULAR' && !charge) throw Error('Invalid threat context');
		for (const name of ['eligiblePlayerIds', 'zonePlayerIds']) {
			const ids = value[name];
			if (!Array.isArray(ids) || ids.length > 32 || new Set(ids).size !== ids.length) throw Error('Invalid threat players');
			for (const id of ids) {
				text(id);
				const player = players.find(player => player.id === id);
				if (!player || player.x === null || player.y === null || name === 'eligiblePlayerIds' && player.role !== result.callerRole)
					throw Error('Invalid threat player');
			}
		}
	}
	if (Object.hasOwn(result, 'passing')) {
		const teammate = !!result.passing && typeof result.passing === 'object' && (result.passing as Record<string, unknown>).version === 2;
		const mode = !!result.passing && typeof result.passing === 'object' && (result.passing as Record<string, unknown>).version === 3;
		const value = object(result.passing, ['version','playerId','from','weatherPenalty','rangeLimited','ranges', ...(teammate ? ['action','targets'] : mode ? ['action','hailMary'] : [])]);
		const from = object(value.from, ['x','y']); integer(from.x, 25); integer(from.y, 14);
		integer(value.weatherPenalty, 1);
		const passer = players.find(player => player.id === value.playerId);
		if (!teammate && !mode && value.version !== 1 || typeof value.rangeLimited !== 'boolean' || result.phase !== 'PLAY' || !passer
			|| passer.id !== result.activePlayerId || passer.x !== from.x || passer.y !== from.y
			|| !Array.isArray(value.ranges) || value.ranges.length !== 26
			|| !value.ranges.every(row => typeof row === 'string' && /^[QSLBR-]{15}$/.test(row))
			|| !(mode && value.hailMary) && value.ranges[from.x][from.y] !== '-') throw Error('Invalid passing ranges');
		if (mode && (!['pass', 'bomb'].includes(value.action as string) || typeof value.hailMary !== 'boolean'
			|| value.hailMary && !value.ranges.every(row => /^[B-]{15}$/.test(row)))) throw Error('Invalid Hail Mary ranges');
		if (teammate) {
			if (!['throwTeamMate','kickMateTo'].includes(value.action as string)
				|| !value.ranges.every(row => /^[QS-]{15}$/.test(row))
				|| !Array.isArray(value.targets) || value.targets.length !== 26) throw Error('Invalid teammate ranges');
			for (let x = 0; x < 26; x++) {
				const row = value.targets[x];
				if (!Array.isArray(row) || row.length !== 15) throw Error('Invalid teammate targets');
				for (let y = 0; y < 15; y++) {
					if ((value.ranges[x][y] === '-') !== (row[y] === null)) throw Error('Unavailable teammate difficulty');
					if (row[y] !== null) { integer(row[y], 64); if (row[y] < 2) throw Error('Invalid teammate difficulty'); }
				}
			}
		}
		for (const action of actions) if (action.kind === (teammate || mode ? value.action : 'pass') && (action.sourcePlayerId !== passer.id
			|| !action.target || !('x' in action.target) || value.ranges[action.target.x][action.target.y] === '-')) throw Error('Unavailable pass target');
		passing = value as PassingRanges;
	}
	if (Object.hasOwn(result, 'clock')) {
		const value = object(result.clock, ['activeRole','turnElapsedMs','homeReserveMs','awayReserveMs']);
		if (value.activeRole !== null) role(value.activeRole);
		integer(value.turnElapsedMs, Number.MAX_SAFE_INTEGER);
		integer(value.homeReserveMs, 600_000);
		integer(value.awayReserveMs, 600_000);
		if (value.activeRole === null && value.turnElapsedMs !== 0) throw Error('Inactive clock has elapsed time');
		clock = value as MatchClock;
	}
	if (Object.hasOwn(result, 'saveResume')) {
		const publicStatus = hasPublicDecision && result.callerRole === 'spectator';
		const value = object(result.saveResume, ['status', 'proposer', 'expiresAt', ...(publicStatus ? [] : ['proposalId'])]);
		if (value.status !== 'ACTIVE' && value.status !== 'SAVE_PENDING' && value.status !== 'SUSPENDED' && value.status !== 'RESUME_PENDING' && value.status !== 'ABANDONED') throw Error('Invalid save status');
		if (!publicStatus && value.proposalId !== null && (typeof value.proposalId !== 'string' || !uuid.test(value.proposalId))) throw Error('Invalid proposal');
		if (value.proposer !== null) role(value.proposer);
		const expiresAt = value.expiresAt;
		if (expiresAt !== null && (!Number.isSafeInteger(expiresAt) || (expiresAt as number) < 0)) throw Error('Invalid expiry');
		const pending = value.status === 'SAVE_PENDING' || value.status === 'RESUME_PENDING';
		const fields = publicStatus ? [value.proposer, expiresAt] : [value.proposalId, value.proposer, expiresAt];
		if (fields.some(field => (field !== null) !== pending)) throw Error('Inconsistent save proposal');
		saveResume = value as SaveResumeStatus;
	}
	return { ...result, players, actions, ball, prompt, ...(movementForecast ? { movementForecast } : {}), ...(saveResume ? { saveResume } : {}), ...(clock ? { clock } : {}), ...(passing ? { passing } : {}), ...(kickoff ? { kickoff } : {}) } as SetupState;
}
export function decodeSetupState(json: string): SetupResponse {
	if (new TextEncoder().encode(json).length > 65536) throw Error('Response too large');
  const parsed = parseUniqueJson(json);
  const hasSetupErrors = parsed !== null && typeof parsed === 'object' && Object.hasOwn(parsed, 'setupErrors');
  const result = object(parsed, ['version','type','requestId','code','duplicate','state', ...(hasSetupErrors ? ['setupErrors'] : [])]);
  if (hasSetupErrors && (result.code !== 'ILLEGAL_SETUP' || !Array.isArray(result.setupErrors) || result.setupErrors.length > 32
    || result.setupErrors.some(reason => typeof reason !== 'string' || !reason || reason.length > 1000))) throw Error('Invalid setup diagnostics');
	if (result.version !== 1 || result.type !== 'setupState' || (result.requestId !== null && (typeof result.requestId !== 'string' || !result.requestId || result.requestId.length > 100)) || typeof result.code !== 'string' || !codes.has(result.code as SetupCode) || typeof result.duplicate !== 'boolean') throw Error('Invalid setup response');
	const requiresState = result.code === 'ACCEPTED' || result.code === 'ILLEGAL_SETUP';
	if (requiresState ? result.state === null : result.duplicate || result.code !== 'STALE_REVISION' && result.state !== null) throw Error('Inconsistent setup response');
	return { ...result, state: result.state === null ? null : decodeSetupStateValue(result.state) } as SetupResponse;
}
/** Client-side affordance only; the server remains authoritative for placement legality. */
export function canPlaceReserve(state: SetupState, playerId: string, x: number, y: number): boolean {
	if (state.setupAdjustmentsExhausted) return false;
	const player = state.players.find(item => item.id === playerId);
	return state.phase === 'SETUP' && state.actor === state.callerRole && !!player && player.role === state.callerRole && Number.isSafeInteger(x) && Number.isSafeInteger(y)
		&& y >= 0 && y < 15 && (state.callerRole === 'home' ? x >= 0 && x <= 12 : x >= 13 && x < 26)
		&& !state.players.some(item => item.x === x && item.y === y);
}

/** Optional on older recordings; never infer provenance from a localized display name. */
function decodePlayerSkillMarkers(value: unknown): void {
  const data = object(value, ['version', 'entries', 'details']);
  if (data.version !== 1 || !Array.isArray(data.entries) || data.entries.length > 108
    || !Array.isArray(data.details) || data.details.length > 128) throw Error('Invalid skill markers');
  const ids = new Set<string>();
  for (const value of data.entries) {
    const entry = object(value, ['id', 'category', 'origin']);
    text(entry.id, 60);
    const definition = skillMarkerCatalog.find(marker => marker.id === entry.id);
    if (!definition || definition.category !== entry.category || ids.has(entry.id)
      || entry.origin !== 'base' && entry.origin !== 'acquired') throw Error('Invalid skill marker');
    ids.add(entry.id);
  }
  for (const detail of data.details) text(detail, 300);
}

/** Live positions and selections stay outside the playback queue. */
export function applyStagedPlacement(state: SetupState, value: Record<string, unknown>): SetupState {
    integer(value.baseRevision, 2_147_483_646);
    integer(value.stageSeq, 100);
    const selected = value.selectedPlayerIds;
    if (value.stageSeq === 0 || !Array.isArray(value.players) || value.players.length > 32
        || !Array.isArray(selected) || selected.length > 16 || new Set(selected).size !== selected.length)
        throw Error('Invalid staged placement');
    for (const id of selected) text(id, 200);
    const changed = new Map<string, { x: number | null; y: number | null }>();
    for (const item of value.players) {
        const { playerId, x, y } = object(item, ['playerId', 'x', 'y']);
        text(playerId, 200);
        if (changed.has(playerId))
            throw Error('Invalid staged player');
        if (x === null && y === null) changed.set(playerId, { x, y });
        else {
            integer(x, 25); integer(y, 14);
            changed.set(playerId, { x, y });
        }
    }
    if (value.matchId !== state.matchId || value.baseRevision !== state.revision || value.stageSeq <= (state.stageSeq ?? 0)) return state;
    const selecting = state.kickoff?.stage === 'selection' ? state.kickoff : undefined;
    if (selected.length && (!selecting || selected.length > selecting.allowed
        || selected.some(id => !state.players.some(player => player.id === id && player.role === selecting.actor))))
        return state;
    for (const id of changed.keys()) {
        if (!state.players.some(player => player.id === id && player.role === state.actor)) return state;
    }
    const players = state.players.map(player => {
        const square = changed.get(player.id);
        if (!square) return player;
        const setupState = state.phase === 'SETUP' && player.x !== square.x
            ? square.x === null ? { offPitch: 'reserve' as const, state: 'is in reserve', status: 'Reserve' }
                : player.x === null ? { offPitch: 'pitch' as const, state: 'is standing', status: 'Standing' } : {}
            : {};
        return { ...player, ...setupState, ...square };
    });
    const kickoff = selecting ? { ...selecting, selected: selected.length, participantIds: selected } : state.kickoff;
    return { ...state, stageSeq: value.stageSeq, players, kickoff };
}
