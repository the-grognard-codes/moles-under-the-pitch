import { useState } from 'react';
import { createRoot } from 'react-dom/client';
import { HostedResult } from '../src/HostedResult.tsx';
import '../../site/src/assets/site.css';
import '../../site/src/assets/teambuilder.css';
import '../../site/src/assets/builder-layout.css';
import '../../site/src/assets/play.css';
import '../src/SetupPanel.css';
import '../src/play-brand.css';
import type { MatchResultMetadata } from '../src/result-protocol.ts';
import { decodeTranscript } from '../src/transcript-protocol.ts';

const capture: { result: MatchResultMetadata; coachPage: unknown } = await (await fetch('/capture')).json();
const records = decodeTranscript(JSON.stringify(capture.coachPage), false, true).page.records;
function Playback() {
  const [revision, show] = useState(records[0].revision);
  const event = records.find(record => record.revision === revision)!;
  return <HostedResult matchId={capture.result.matchId} result={capture.result} event={event} index={revision}
    pending={false} connected onLoad={() => {}} onReplay={show} logRecords={records} playbackRecords={records}
    logLoading={false} logUnavailable={false} chatMessages={[]} chatLoading={false} chatUnavailable={false}/>;
}
createRoot(document.getElementById('game-root')!).render(
  <main className="play-runtime setup-panel live-match-page"><Playback/></main>
);
