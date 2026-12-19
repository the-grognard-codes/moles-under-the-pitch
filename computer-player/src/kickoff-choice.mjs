export function kickoffAction(actions, suffix) {
  return actions.find(action => action.id.endsWith(':' + suffix));
}

export function kickoffSelection(actions, confirmFirst = false) {
  const confirm = kickoffAction(actions, 'event-confirm');
  if (confirmFirst && confirm) return confirm;
  const pick = actions.find(action => action.kind === 'kickoffChoice' && /^Select /i.test(action.label));
  return pick ?? confirm ?? kickoffAction(actions, 'decline-event');
}
