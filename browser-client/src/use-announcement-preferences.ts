import { useEffect, useState } from 'react';
import type { MatchAnnouncementEvent } from './match-announcements.ts';

const hiddenKey = 'ffb.match.announcements.hidden';
const changed = 'ffb-match-announcements-changed';
export const announcementOptions: { kind: MatchAnnouncementEvent['kind']; label: string }[] = [
  { kind: 'touchdown', label: 'Touchdowns' }, { kind: 'turnover', label: 'Turnovers' },
  { kind: 'turnStart', label: 'Start of turn' }, { kind: 'kickoff', label: 'Kick-off events' },
  { kind: 'weather', label: 'Weather' }, { kind: 'halfTime', label: 'Half-time' }, { kind: 'fullTime', label: 'Full time' }
];
let sessionHidden: string[] | undefined;
function readHidden(): string[] {
  if (sessionHidden) return sessionHidden;
  try {
    const saved: unknown = JSON.parse(localStorage.getItem(hiddenKey) ?? '[]');
    return Array.isArray(saved) ? announcementOptions.filter(option => saved.includes(option.kind)).map(option => option.kind) : [];
  } catch { return []; }
}
export function useAnnouncementPreferences() {
  const [hiddenAnnouncements, setHidden] = useState(readHidden);
  useEffect(() => {
    try { localStorage.removeItem('ffb.match.announcements.hold'); } catch { /* Storage may be unavailable. */ }
    const update = () => setHidden(readHidden());
    const storage = (event: StorageEvent) => {
      if (event.key === hiddenKey || event.key === null) { sessionHidden = undefined; update(); }
    };
    window.addEventListener(changed, update); window.addEventListener('storage', storage);
    return () => { window.removeEventListener(changed, update); window.removeEventListener('storage', storage); };
  }, []);
  const changeAnnouncementVisible = (kind: MatchAnnouncementEvent['kind'], visible: boolean) => {
    sessionHidden = readHidden().filter(value => value !== kind);
    if (!visible) sessionHidden.push(kind);
    try { localStorage.setItem(hiddenKey, JSON.stringify(sessionHidden)); } catch { /* Keep the preference for this session. */ }
    window.dispatchEvent(new Event(changed));
  };
  return { hiddenAnnouncements, changeAnnouncementVisible };
}
