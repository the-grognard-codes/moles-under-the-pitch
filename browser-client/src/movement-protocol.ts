import { parseUniqueJson } from './saved-team-protocol.ts';
import { decodeRoutePreviewValue, decodeRouteStep, decodeWaypoint, isJumpStep, routeCost } from './route-protocol.ts';
import type { RoutePoint, RoutePreview, RouteStep } from './route-protocol.ts';
import { decodeBlockHighlight } from './block-context.ts';
import type { BlockHighlight } from './block-context.ts';

export type MovementRange = { rangeVersion: 2; playerId: string; from: RoutePoint; remaining: number;
  normalRemaining: number; normal: RoutePoint[]; full: RoutePoint[]; revision: number };
export type MovementRequest = { playerId: string; kind: 'move' | 'blitz' | 'foul' | 'pass' | 'handOff'; targetPlayerId: string | null; targetSquare?: RoutePoint; waypoints: RoutePoint[] };
export type MovementPlan = { planVersion: 1; kind: MovementRequest['kind']; targetPlayerId: string | null;
  targetSquare?: RoutePoint; waypoints: RoutePoint[]; route: RoutePreview; blockDice?: number; blockHighlight?: BlockHighlight; range?: MovementRange; jumpOptions?: RouteStep[] };
export type MovementRangeResponse = { version: 2; type: 'movementRange'; requestId: string;
  code: 'ACCEPTED'; matchId: string; range: MovementRange };
export type MovementPreviewResponse = { version: 2; type: 'movementPreview'; requestId: string;
  code: 'ACCEPTED'; matchId: string; plan: MovementPlan };

function object(value: unknown, fields: string[]): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw Error('Invalid movement object');
  const item = value as Record<string, unknown>;
  if (Object.keys(item).length !== fields.length || fields.some(key => !Object.hasOwn(item, key))) throw Error('Unexpected movement fields');
  return item;
}
function integer(value: unknown, max: number): number {
  if (!Number.isSafeInteger(value) || (value as number) < 0 || (value as number) > max) throw Error('Invalid movement number');
  return value as number;
}
function playerId(value: unknown): string {
  if (typeof value !== 'string' || !value || value.length > 200) throw Error('Invalid movement player');
  return value;
}
function point(value: unknown): RoutePoint {
  const item = object(value, ['x', 'y']);
  return { x: integer(item.x, 25), y: integer(item.y, 14) };
}
function envelope(json: string, type: string, field: string): Record<string, unknown> {
  if (json.length > 131072) throw Error('Movement response too large');
  const value = object(parseUniqueJson(json), ['version', 'type', 'requestId', 'code', 'matchId', field]);
  if (value.version !== 2 || value.type !== type || value.code !== 'ACCEPTED'
    || typeof value.requestId !== 'string' || !/^[A-Za-z0-9_-]{1,100}$/.test(value.requestId)
    || typeof value.matchId !== 'string' || !/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(value.matchId))
    throw Error('Invalid movement response');
  return value;
}

export function decodeMovementRange(json: string): MovementRangeResponse {
  const response = envelope(json, 'movementRange', 'range');
  return { ...response, range: decodeRangeValue(response.range) } as MovementRangeResponse;
}

function decodeRangeValue(input: unknown): MovementRange {
  const value = object(input, ['rangeVersion', 'playerId', 'from', 'remaining', 'normalRemaining', 'normal', 'full', 'revision']);
  if (value.rangeVersion !== 2) throw Error('Invalid movement range');
  const from = point(value.from), remaining = integer(value.remaining, 20);
  const normalRemaining = integer(value.normalRemaining, remaining);
  const destinations = (source: unknown, budget: number) => {
    if (!Array.isArray(source) || source.length > 389) throw Error('Invalid movement destinations');
    const squares = new Set<string>();
    return source.map(value => {
      const square = point(value), key = `${square.x},${square.y}`;
      const distance = Math.max(Math.abs(square.x - from.x), Math.abs(square.y - from.y));
      if (!distance || distance > budget || squares.has(key)) throw Error('Invalid reachable square');
      squares.add(key); return square;
    });
  };
  const normal = destinations(value.normal, normalRemaining), full = destinations(value.full, remaining);
  const fullKeys = new Set(full.map(square => `${square.x},${square.y}`));
  if (normal.some(square => !fullKeys.has(`${square.x},${square.y}`))) throw Error('Normal range outside full range');
  return { rangeVersion: 2, playerId: playerId(value.playerId), from, remaining,
    normalRemaining, normal, full, revision: integer(value.revision, 2_147_483_646) };
}

export function decodeMovementPreview(json: string): MovementPreviewResponse {
  const response = envelope(json, 'movementPreview', 'plan');
  const hasDice = !!response.plan && typeof response.plan === 'object' && Object.hasOwn(response.plan, 'blockDice');
  const hasRange = !!response.plan && typeof response.plan === 'object' && Object.hasOwn(response.plan, 'range');
  const hasJumps = !!response.plan && typeof response.plan === 'object' && Object.hasOwn(response.plan, 'jumpOptions');
  const hasHighlight = !!response.plan && typeof response.plan === 'object' && Object.hasOwn(response.plan, 'blockHighlight');
  const hasSquare = !!response.plan && typeof response.plan === 'object' && Object.hasOwn(response.plan, 'targetSquare');
  const value = object(response.plan, ['planVersion', 'kind', 'targetPlayerId', 'waypoints', 'route', ...(hasDice ? ['blockDice'] : []), ...(hasRange ? ['range'] : []), ...(hasJumps ? ['jumpOptions'] : []), ...(hasHighlight ? ['blockHighlight'] : []), ...(hasSquare ? ['targetSquare'] : [])]);
  if (value.planVersion !== 1 || !['move', 'blitz', 'foul', 'pass', 'handOff'].includes(value.kind as string)
    || !Array.isArray(value.waypoints) || value.waypoints.length > 20) throw Error('Invalid movement plan');
  const kind = value.kind as MovementRequest['kind'];
  if (hasDice && (kind !== 'blitz' || ![1, 2, 3, -2, -3].includes(value.blockDice as number))) throw Error('Invalid blitz dice');
  if (hasSquare && (kind !== 'pass' || value.targetPlayerId !== null)) throw Error('Invalid square pass target');
  const targetSquare = hasSquare ? point(value.targetSquare) : undefined;
  const targetPlayerId = kind !== 'move' && !hasSquare ? playerId(value.targetPlayerId) : null;
  if (kind === 'move' && value.targetPlayerId !== null) throw Error('Unexpected movement target');
  const route = decodeRoutePreviewValue(value.route, kind !== 'move' || hasJumps);
  if (![3,4].includes(route.routeVersion) || targetPlayerId === route.playerId) throw Error('Invalid movement plan route');
  const waypoints = value.waypoints.map(decodeWaypoint);
  const end = route.steps.at(-1) ?? route.from, last = waypoints.at(-1);
  const blockHighlight = hasHighlight ? decodeBlockHighlight(value.blockHighlight) : undefined;
  if (blockHighlight && (kind !== 'blitz' || blockHighlight.playerId !== route.playerId || blockHighlight.targetPlayerId !== targetPlayerId
    || blockHighlight.from.x !== end.x || blockHighlight.from.y !== end.y)) throw Error('Invalid planned block context');
  if (route.steps.length > 0 && !last || last && (last.x !== end.x || last.y !== end.y)) throw Error('Invalid movement endpoint');
  if (kind === 'move' && !waypoints.length && !hasJumps) throw Error('Missing movement destination');
  let cursor = 0;
  for (const waypoint of waypoints) {
    while (cursor < route.steps.length && (route.steps[cursor].x !== waypoint.x || route.steps[cursor].y !== waypoint.y)) cursor++;
    if (cursor === route.steps.length) throw Error('Waypoint absent from movement path');
    if (!!waypoint.jump !== isJumpStep(route.steps[cursor])) throw Error('Waypoint movement kind mismatch');
    cursor++;
  }
  const range = hasRange ? decodeRangeValue(value.range) : undefined;
  if (range && (range.playerId !== route.playerId || range.revision !== route.revision
    || range.from.x !== end.x || range.from.y !== end.y || range.remaining !== route.remaining - routeCost(route.steps)))
    throw Error('Invalid planned movement range');
  let jumpOptions: RouteStep[] | undefined;
  if (hasJumps) {
    if (!Array.isArray(value.jumpOptions) || value.jumpOptions.length > 16) throw Error('Invalid jump options');
    const unique = new Set<string>();
    jumpOptions = value.jumpOptions.map(input => {
      const step = decodeRouteStep(input, 4), key = `${step.x},${step.y}`;
      if (!isJumpStep(step) || unique.has(key) || Math.max(Math.abs(step.x-end.x),Math.abs(step.y-end.y)) !== 2
        || route.remaining-routeCost(route.steps) < 2) throw Error('Invalid jump destination');
      unique.add(key); return step;
    });
  }
  return { ...response, plan: { planVersion: 1, kind, targetPlayerId, waypoints, route,
    ...(targetSquare ? { targetSquare } : {}), ...(hasDice ? { blockDice: value.blockDice as number } : {}), ...(blockHighlight ? { blockHighlight } : {}), ...(range ? { range } : {}), ...(jumpOptions ? {jumpOptions} : {}) } } as MovementPreviewResponse;
}
