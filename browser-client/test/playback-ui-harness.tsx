import { useLayoutEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { usePitchPlayback } from '../src/use-pitch-playback.ts';
import { LivePitch } from '../src/LivePitch.tsx';
import { DiceFace } from '../src/DiceFace.tsx';
import { matchDecision } from '../src/match-decision.ts';
import type { SetupState } from '../src/setup-protocol.ts';
import type { TranscriptRecord } from '../src/transcript-protocol.ts';
import type { RoutePreview } from '../src/route-protocol.ts';

type Input = { view: SetupState; records: TranscriptRecord[]; enabled: boolean; mode: 'live' | 'replay'; interactive?: boolean;
  playbackBaseline?: SetupState; requestPending?: string | null; speed?: number; snapshotKey?: number; selectedId?: string };
declare global {
  interface Window {
    playbackInput: Input;
    publishPlayback: (input: Input) => void;
    playbackActions: string[];
    playbackIntents: ({ playerId: string } | { x: number; y: number })[];
    beginProvisional: (route: RoutePreview) => void;
    holdPlaybackAnnouncements: (hold: boolean) => void;
    playbackFrames: { monotonicMs: number; authoritativeRevision: number; announcementExiting: boolean; announcementRate: number; ms: number; revision: number; x: number | null; actorX: number | null; ballX: number | null;
      carrier: string | null; active: boolean; duration: number; faces: string[]; labels: string[]; diceRevision?: number; announcement?: string }[];
  }
}
function Harness() {
  const [input, setInput] = useState(window.playbackInput);
  window.publishPlayback = setInput;
  window.playbackActions ??= [];
  window.playbackIntents ??= [];
  const { pitchView, playbackActive, diceMoment, diceSnapshot, movement, beginProvisional, synchronizing,
    announcement, announcementExiting, splash, changeHoldAnnouncements } =
    usePitchPlayback(input.view, input.records, input.enabled, input.speed ?? 1, input.mode, input.requestPending ?? null, input.snapshotKey, input.playbackBaseline);
  window.beginProvisional = beginProvisional;
  window.holdPlaybackAnnouncements = changeHoldAnnouncements;
  const announcementRate = splash?.rate ?? 1;
  const movementDuration = movement?.duration ?? 0;
  useLayoutEffect(() => {
    window.playbackFrames.push({ monotonicMs: performance.now(), authoritativeRevision: input.view.revision, announcementExiting, announcementRate, ms: Date.now(), revision: pitchView.revision, x: pitchView.players[0]?.x ?? null,
      actorX: pitchView.players.find(player => player.id === 'actor')?.x ?? null,
      ballX: pitchView.ball?.x ?? null, carrier: pitchView.ballState?.carrierPlayerId ?? null, active: playbackActive,
      duration: movementDuration, diceRevision: diceMoment?.revision, announcement: announcement?.kind, faces: diceMoment?.faces ?? [], labels: diceMoment?.groups?.map(group => group.label) ?? [] });
  }, [pitchView, playbackActive, diceMoment, movementDuration, announcement, announcementExiting, announcementRate]);
  return <main className="play-runtime">
    <output id="playback-state" data-revision={pitchView.revision} data-x={pitchView.players[0]?.x}
      data-announcement={announcement?.kind ?? ''} data-announcement-exiting={announcementExiting} data-active={playbackActive} data-synchronizing={synchronizing} data-duration={movementDuration} data-roll-key={diceMoment?.rollKey ?? ''}/>
    {!playbackActive && (input.view.prompt || input.view.actions.length > 0) && <button id="required-choice">Required choice</button>}
    <LivePitch view={pitchView} selectedId={input.selectedId ?? ''} actions={[]} diceMoment={diceMoment} readOnly={!input.interactive || playbackActive} playback={playbackActive}
      splash={splash}
      diceSnapshot={diceSnapshot && !playbackActive}
      movement={movement}
      decision={input.interactive && !playbackActive ? matchDecision(input.view, input.view.actions) : null}
      onDecisionAction={id => window.playbackActions.push(id)}
      onSelectPlayer={playerId => window.playbackIntents.push({ playerId })} onSquare={(x, y) => window.playbackIntents.push({ x, y })}/>
    <div id="dice-specimens">{['1','2','3','4','5','6','SKULL','BOTH DOWN','PUSHBACK','PUSHBACK','POW/PUSH','POW','unknown'].map((face,index) => <DiceFace key={index} face={face} selected={index===11}/>)}</div>
  </main>;
}
createRoot(document.getElementById('app')!).render(<Harness/>);
