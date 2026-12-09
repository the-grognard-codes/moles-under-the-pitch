import contract from '../../ffb-server/src/main/resources/match/format-4.json' with { type: 'json' };
import { decodeSetupStateValue } from './setup-protocol.ts';
import type { SetupState } from './setup-protocol.ts';

declare const __MUTP_CLIENT_BUILD__: string;
export const clientBuild = typeof __MUTP_CLIENT_BUILD__ === 'string' ? __MUTP_CLIENT_BUILD__ : 'development';

const view = contract.schemas.view;
const recordedPaths = [...Object.keys(view.required), ...Object.keys(view.optional)]
  .filter(path => path !== 'matchId' && path !== 'revision') as (keyof SetupState)[];
const keyframeFields = new Set(['matchId', 'revision', ...recordedPaths,
  'callerRole', 'actions', 'prompt', 'projectionVersion', 'homeTeamName', 'awayTeamName']);

export function isRecordedDriftPath(path: string) {
  return recordedPaths.some(field => field === path);
}

export function decodeLiveKeyframe(value: unknown, matchId: string, revision: number): SetupState {
  const state = decodeSetupStateValue(value);
  if (state.matchId !== matchId || state.revision !== revision || revision < 1 || revision % contract.keyframeInterval !== 0
    || state.callerRole !== 'home' || state.actions.length || state.prompt !== null
    || Object.keys(state).some(key => !keyframeFields.has(key))) throw Error('Invalid live keyframe');
  return state;
}

function equal(left: unknown, right: unknown): boolean {
  if (left === right) return true;
  if (Array.isArray(left) || Array.isArray(right))
    return Array.isArray(left) && Array.isArray(right) && left.length === right.length
      && left.every((value, index) => equal(value, right[index]));
  if (!left || !right || typeof left !== 'object' || typeof right !== 'object') return false;
  const before = left as Record<string, unknown>, after = right as Record<string, unknown>;
  const keys = Object.keys(before);
  return keys.length === Object.keys(after).length && keys.every(key => Object.hasOwn(after, key) && equal(before[key], after[key]));
}

/** Section names come from the recorded schema. Display names are resolved separately from it. */
export function liveDriftPaths(before: Pick<SetupState, 'players'> & Record<string, unknown>, after: SetupState): string[] {
  const players = (state: Pick<SetupState, 'players'>) => state.players.map(({ name, ...player }) => player);
  return recordedPaths.filter(path => path === 'players'
    ? !equal(players(before), players(after)) : !equal(before[path], after[path])).slice(0, 16);
}
