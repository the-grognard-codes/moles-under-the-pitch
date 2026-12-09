import { execFileSync } from 'node:child_process';
import { defineConfig } from 'vite';

function clientBuild() {
  try {
    // Deployments can build a validated checkout different from the workflow's triggering commit.
    const commit = execFileSync('git', ['rev-parse', 'HEAD'], { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim();
    if (/^[0-9a-f]{40}$/.test(commit)) return commit;
  } catch { /* Source archives can be built without Git metadata. */ }
  if (/^[0-9a-f]{40}$/.test(process.env.GITHUB_SHA ?? '')) return process.env.GITHUB_SHA;
  return 'development';
}

export default defineConfig(({ command }) => ({
  define: {
    __MUTP_CLIENT_BUILD__: JSON.stringify(clientBuild()),
    ...(command === 'build' ? { 'process.env.NODE_ENV': JSON.stringify('production') } : {})
  },
  ...(command === 'build' ? {
    build: { outDir: 'dist-play', lib: {
      entry: 'src/play-entry.tsx', formats: ['es'], fileName: () => 'game.js', cssFileName: 'game'
    } }
  } : {})
}));
