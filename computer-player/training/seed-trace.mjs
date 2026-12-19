import { readFileSync, readdirSync, statSync } from 'node:fs';
import { delimiter, join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';
import { hash } from './records.mjs';

// Fingerprint the actual prepared classpath in search order and the local coach and protocol
// sources. Relative names keep identical builds comparable across checkout locations.
export function trainingBuildHash(classpath) {
  const tree = (root, extension = '') => readdirSync(root, { recursive: true, withFileTypes: true })
    .filter(entry => entry.isFile() && entry.name.endsWith(extension))
    .map(entry => {
      const path = join(entry.parentPath, entry.name);
      return [relative(root, path).replaceAll('\\', '/'), hash(readFileSync(path))];
    }).sort();
  const host = classpath.split(delimiter).map(path => statSync(path).isDirectory() ? tree(path) : hash(readFileSync(path)));
  const source = (directory, extension) => tree(fileURLToPath(new URL(directory, import.meta.url)), extension);
  return hash([host, source('.', '.mjs'), source('../src', '.mjs'), source('../../browser-client/src', '.ts')]);
}

// Object order is incidental. Array order, including the coach's actual offers, is significant.
function ordered(value) {
  if (Array.isArray(value)) return value.map(ordered);
  if (!value || typeof value !== 'object') return value;
  return Object.fromEntries(Object.keys(value).sort().map(key => [key, ordered(value[key])]));
}

export function trainingEvent(command, response, policy) {
  const { trainingRolls: rolls, clockMs, state, trainingMovement, code, duplicate, error } = response;
  // The host closes a failed fixture and returns only the exception, without a roll buffer.
  if (code !== 'HARNESS_FAILURE' && !Array.isArray(rolls)) throw Error('Missing training rolls. Rebuild the test host.');
  const event = { policy, command, rolls: rolls ?? null, code, duplicate, error };
  if (!state) return event;
  const { clock, reaction, ...view } = state;
  const { serverNow, expiresAt, ...reactionOffer } = reaction ?? {};
  const { turnElapsedMs, ...budget } = clock ?? {};
  // Preserve sampled times for inspection. Compare ownership, reserves, allowances and expiry.
  return { ...event, revision: state.revision, stageSeq: state.stageSeq ?? 0, phase: state.phase,
    actor: state.prompt?.actor ?? reaction?.actor ?? state.actor, caller: state.callerRole,
    weather: state.weather, score: [state.homeScore, state.awayScore],
    timer: { ...budget, expired: reaction && serverNow >= expiresAt, allowanceMs: reaction?.allowanceMs },
    time: { clockMs, turnElapsedMs, serverNow, expiresAt },
    prompt: state.prompt, actions: state.actions.map(action => action.id),
    stateHash: hash(ordered({ view, reactionOffer, trainingMovement })) };
}
