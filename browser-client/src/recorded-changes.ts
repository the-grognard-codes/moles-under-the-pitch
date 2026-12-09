import { applyViewPatch, MatchViewPatchMismatch } from './match-view-patch.ts';
import { decodeLiveKeyframe, isRecordedDriftPath, liveDriftPaths } from './live-keyframe.ts';
import type { SetupPlayer, SetupState } from './setup-protocol.ts';
import { decodeTranscript } from './transcript-protocol.ts';
import type { TranscriptRecord, TranscriptResponse } from './transcript-protocol.ts';

type Fields = Record<string, unknown>;
const object = (value: unknown): value is Fields => !!value && typeof value === 'object' && !Array.isArray(value);
const identity = new Set(['matchId', 'revision', 'players', '__proto__', 'constructor', 'prototype']);

function ids(value: unknown): value is string[] {
  return Array.isArray(value) && value.every(id => typeof id === 'string') && new Set(value).size === value.length;
}

function patch(value: unknown, baseRevision: number) {
  if (!object(value) || Object.keys(value).some(key =>
    !['sections', 'removeSections', 'players', 'removePlayers', 'playerOrder', 'baseRevision'].includes(key))
    || value.baseRevision !== baseRevision || !object(value.sections) || !ids(value.removeSections)
    || !ids(value.removePlayers) || !Array.isArray(value.players)
    || value.playerOrder !== undefined && !ids(value.playerOrder)) throw Error('Invalid match patch');
  const sections = value.sections;
  if (Object.keys(sections).some(key => identity.has(key))
    || value.removeSections.some(key => identity.has(key) || Object.hasOwn(sections, key))) throw Error('Invalid match section');
  const players = value.players;
  const putIds = players.map(player => player?.id);
  if (!ids(putIds) || value.removePlayers.some(id => putIds.includes(id))) throw Error('Invalid match roster');
  // The transcript / role decoders validate the complete player shape after reconstruction.
  return { sections, removeSections: value.removeSections, removePlayers: value.removePlayers,
    playerOrder: value.playerOrder, players: players as SetupPlayer[] };
}

/** A staged placement or private offer never changes the baseline for the next public record. */
export class RecordedChanges {
  recorded: SetupState | null = null;

  acceptPage(records: TranscriptRecord[]) {
    const latest = records.at(-1)?.state;
    if (latest && (!this.recorded || latest.revision >= this.recorded.revision)) this.recorded = latest;
  }

  record(matchId: string, value: unknown, rawKeyframe?: unknown): { history: TranscriptResponse | null; driftPaths: string[] } | null {
    if (!object(value)) throw Error('Invalid match record');
    const { patch: changes, ...record } = value;
    const revision = record.revision;
    if (typeof revision !== 'number' || !Number.isSafeInteger(revision) || revision < 1 || revision > 2_147_483_646)
      throw Error('Invalid match revision');
    const update = patch(changes, revision - 1);
    const keyframe = rawKeyframe === undefined ? null : decodeLiveKeyframe(rawKeyframe, matchId, revision);
    const before = this.recorded;
    if (!before || before.matchId !== matchId) return null;
    if (keyframe && before.revision === revision) {
      this.recorded = keyframe;
      return { history: null, driftPaths: liveDriftPaths(before, keyframe) };
    }
    if (before.revision !== revision - 1) return null;
    let state;
    let driftPaths: string[] = [];
    try {
      state = applyViewPatch(before, update, matchId, revision);
      if (keyframe) driftPaths = liveDriftPaths(state, keyframe);
    } catch (error) {
      if (!keyframe || !(error instanceof MatchViewPatchMismatch) || !isRecordedDriftPath(error.path)) throw error;
      // A divergent roster or a missing section can prevent reduction at the correct base revision.
      driftPaths = [error.path];
    }
    const page = { formatVersion: 2, from: revision, next: revision + 1, total: revision + 1, records: [{ ...record, state: keyframe ?? state }] };
    const history = decodeTranscript(JSON.stringify({ version: 2, type: 'matchTranscript', code: 'ACCEPTED', requestId: null, matchId, page }), true, true);
    this.acceptPage(history.page.records);
    return { history, driftPaths };
  }

  offer(matchId: string, revision: number, changes: unknown) {
    if (changes === null || !this.recorded || this.recorded.matchId !== matchId || this.recorded.revision !== revision) return null;
    return applyViewPatch(this.recorded, patch(changes, revision), matchId, revision);
  }
}
