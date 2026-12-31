import { isDeepStrictEqual } from 'node:util';

// Reviewed #878 inputs belong to the trusted runner, independent of either checkout.
const full = {
  pairs: 10, rule: { percent: 10, requiredPairs: 9 }, falseAlarmRate: 0.05,
  delaysMs: { storage: 10, restore: 10, training: 5000, replay: 1 },
};

const short = {
  ...full, pairs: 3, rule: { percent: 10, requiredPairs: 3 }, falseAlarmRate: 0.2,
};

export function builtInPlan(followUp) {
  return structuredClone(followUp ? full : short);
}

export function isShort(settings) {
  return isDeepStrictEqual(settings, short);
}

export function approvedPlan(settings) {
  return isDeepStrictEqual(settings, full) || isShort(settings);
}

export const fingerprints = {
  replay: 'e925b72230a5d144eda98817eed6c041b4c4a2086e3e96f1f1a1b0a01d5a7453',
  teams: 'ddd8276354aaf4a14bab797231154e1997084d668ad5ac0c7a1a8e3d96c25663',
  training: '6e3f0a0f8f4e8c50f156479926cba1daf505e2cf18f94c240ae211428599c59f',
};

// Training sets minimum throughput. All other limits are maximum timings.
export const limits = {
  replay: {
    elapsed: 11.8,
    activationP50: 12.3,
    decisionP50: 0.51,
    stepP50: 1.4,
    offerP50: 0.304,
    recordEncodeP50: 0.186,
    checkpointWriteP50: 1.2,
    recordDecodeP50: 0.074,
    restoreP50: 9.8,
  },
  storage: {
    liveOfferP50: 9.6,
    sessionApplicationP50: 10.8,
    earlyKeyframeWorkerP90: 43,
    earlyKeyframeDeliveryP90: 1.564,
    lateKeyframeWorkerP90: 37.6,
    lateKeyframeDeliveryP90: 0.865,
    earlyRestoreLoadWorkerP90: 34.4,
    lateHistoryWorkerP90: 13.1,
    earlyOrdinaryWriteP99: 9.2,
    earlyKeyframeWriteP99: 9.8,
    lateOrdinaryWriteP99: 7.3,
    lateKeyframeWriteP99: 9,
    earlyOrdinaryWorkerP99: 49.2,
    lateOrdinaryWorkerP99: 38.5,
    earlyOrdinaryDeliveryP99: 3.5,
    lateOrdinaryDeliveryP99: 1.759,
    earlyFullTimeWorkerP99: 15.8,
    lateFullTimeWorkerP99: 21.6,
    otherMatchWorkerP99: 9.3,
  },
  restore: {
    earlyNativeRestoreP99: 23.8,
    lateNativeRestoreP99: 9.8,
    earlyColdWorkerP90: 26.7,
    lateColdWorkerP90: 23.4,
  },
  teams: {
    'teams.list.meanOfScenarioMedians': 0.181,
    'teams.load.meanOfScenarioMedians': 0.074,
    'teams.edit.meanOfScenarioMedians': 0.182,
    'teams.validate.meanOfScenarioMedians': 0.046,
    'teams.catalog.meanOfScenarioMedians': 0.551,
    'teams.prepare.meanOfScenarioMedians': 0.772,
    'teams.join.meanOfScenarioMedians': 1.772,
  },
  training: {
    '1/1/1': 7.3,
    '1/2/50': 9.1,
    '2/1/50': 12,
  },
};
