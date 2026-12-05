import { applyViewPatch } from './match-view-patch.ts';
import { validateRecordedView } from './match-record-protocol.ts';
import type { MatchKeyframe, MatchRecord, MatchRecordPage, MatchStatus, RecordedView } from './match-record-protocol.ts';

export type ReducedMatch = {
  matchId: string;
  view: RecordedView | null;
  status: MatchStatus | null;
};

export function startMatchReduction(matchId: string): ReducedMatch {
  return { matchId, view: null, status: null };
}

export function applyMatchRecord(match: ReducedMatch, record: MatchRecord): ReducedMatch {
  const before = match.view;
  const patch = record.patch;
  if (match.matchId !== record.matchId || (before?.revision ?? null) !== patch.baseRevision)
    throw Error('Format-4 record does not follow the current match revision');

  const view = validateRecordedView(applyViewPatch(before, patch, match.matchId, record.revision));
  return { ...match, view };
}

export function applyMatchStatus(match: ReducedMatch, status: MatchStatus): ReducedMatch {
  if (match.matchId !== status.matchId) throw Error('Format-4 status belongs to another match');
  if (match.status) {
    if (match.status.generation >= status.generation) return match;
    if (match.status.revision > status.revision) throw Error('Format-4 status revision went backwards');
  }
  return { ...match, status };
}

export function applyMatchKeyframe(match: ReducedMatch, frame: MatchKeyframe):
{ match: ReducedMatch; driftPaths: string[] } {
  if (match.matchId !== frame.view.matchId) throw Error('Format-4 keyframe belongs to another match');
  if (match.view && match.view.revision > frame.view.revision) return { match, driftPaths: [] };
  const driftPaths: string[] = [];
  if (match.view?.revision === frame.view.revision) differences(match.view, frame.view, '', driftPaths);
  return { match: { ...match, view: frame.view }, driftPaths };
}

function differences(before: unknown, after: unknown, path: string, found: string[]) {
  if (before === after || found.length >= 16) return;
  if (Array.isArray(before) && Array.isArray(after)) {
    if (before.length !== after.length) found.push(path + '.length');
    for (let index = 0; index < Math.min(before.length, after.length) && found.length < 16; index++)
      differences(before[index], after[index], path + '[' + index + ']', found);
  } else if (before && after && typeof before === 'object' && typeof after === 'object'
    && !Array.isArray(before) && !Array.isArray(after)) {
    const left = before as Record<string, unknown>;
    const right = after as Record<string, unknown>;
    for (const key of [...new Set([...Object.keys(left), ...Object.keys(right)])].sort()) {
      differences(left[key], right[key], path ? path + '.' + key : key, found);
      if (found.length >= 16) break;
    }
  } else found.push(path);
}

/** A seek can move backwards while preserving the latest authorized status. */
export function applyMatchRecordPage(current: ReducedMatch, page: MatchRecordPage) {
  let match = page.keyframe
    ? applyMatchKeyframe({ ...current, view: null }, page.keyframe).match : current;
  if (page.from !== (match.view?.revision ?? -1) + 1) throw Error('Format-4 page has a revision gap');
  const views: RecordedView[] = page.keyframe ? [page.keyframe.view] : [];
  for (const record of page.records) {
    match = applyMatchRecord(match, record);
    views.push(match.view!);
  }
  return { match, views };
}
