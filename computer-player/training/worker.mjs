import { parentPort, workerData } from 'node:worker_threads';
import { Engine } from './engine.mjs';
import { play } from './match.mjs';
import { Shards } from './records.mjs';
import { trainingEvent } from './seed-trace.mjs';

const { config, jobs, index } = workerData;
let stopped = false, engine;
parentPort.on('message', message => { if (message === 'stop') { stopped = true; engine?.close(); } });
const trajectories = config.trajectories === 'on' ? new Shards(config.output, `trajectory-${index}`, config.shardMiB * 1048576, config.trajectoryMiB * 1048576 / config.workers) : null;
const diagnostics = new Shards(config.output, `diagnostics-${index}`, 512 * 1024, config.diagnosticsMiB * 1048576 / config.workers);
try {
  let completed = config.recycle;
  for (let start = 0; start < jobs.length && !stopped; start += config.matchesPerJvm) {
    if (!engine || engine.error || completed >= config.recycle) {
      await engine?.close(); engine = new Engine(config, pid => parentPort.postMessage({ pid }), exitedPid => parentPort.postMessage({ exitedPid })); completed = 0;
    }
    const batch = jobs.slice(start, start + config.matchesPerJvm);
    // Shard writes are serialized even when matches await engine replies concurrently.
    let writes = Promise.resolve();
    const sink = trajectories && { add: row => { const result = writes.then(() => trajectories.add(row)); writes = result; return result; } };
    await Promise.all(batch.map(async job => {
      const diagnostic = row => { const result = writes.then(() => diagnostics.add(row)); writes = result; return result; };
      // Only the bounded seed matrix requests full traces. Keep interleaved games in separate files.
      const events = config.investigation?.trace && new Shards(config.output, `events-${job.id}`, 2 * 1048576, 16 * 1048576);
      const observe = events && ((...args) => events.add(trainingEvent(...args)));
      const record = await play(engine, job, config, sink, {
        progress: progress => parentPort.postMessage({ progress }), diagnostic, observe,
      });
      if (events) await events.flush();
      parentPort.postMessage({ record }); completed++;
    }));
    await trajectories?.flush();
    await diagnostics.flush();
  }
} catch (error) { parentPort.postMessage({ error: error.stack }); }
finally { await engine?.close(); await trajectories?.flush(); await diagnostics.flush(); parentPort.close(); }
