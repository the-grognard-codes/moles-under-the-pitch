import { createServer, request } from 'node:http';
import { readFile } from 'node:fs/promises';
import { extname, join } from 'node:path';

export const origin = 'http://127.0.0.1:5173';

// Chromium uses an explicit proxy so the local-dev build can coexist with dev-local.
// Only the local game endpoint can upgrade. Never fall back to another server.
export async function startProxy(root) {
  const types = { '.js': 'text/javascript', '.css': 'text/css', '.html': 'text/html',
    '.json': 'application/json', '.svg': 'image/svg+xml', '.png': 'image/png',
    '.webp': 'image/webp', '.woff2': 'font/woff2', '.mp3': 'audio/mpeg', '.ogg': 'audio/ogg' };
  const server = createServer(async (req, res) => {
    try {
      const url = new URL(req.url, origin);
      if (url.origin !== origin || req.method !== 'GET') throw Error();
      let path = url.pathname;
      if (!extname(path)) path = (path.startsWith('/play/') ? '/play' : path) + '/index.html';
      const data = await readFile(join(root, path));
      res.writeHead(200, { 'Content-Type': types[extname(path)] ?? 'application/octet-stream' });
      res.end(data);
    } catch { res.writeHead(404).end(); }
  });
  server.on('connect', (req, socket, head) => {
    if (req.url !== '127.0.0.1:22232') return socket.destroy();
    socket.write('HTTP/1.1 200 Connection Established\r\n\r\n');
    if (head.length) socket.unshift(head);
    server.emit('connection', socket);
  });
  server.on('upgrade', (req, socket, head) => {
    if (req.headers.host !== '127.0.0.1:22232' || req.headers.origin !== origin ||
      !['/browser/v2', 'ws://127.0.0.1:22232/browser/v2', 'http://127.0.0.1:22232/browser/v2'].includes(req.url)) return socket.destroy();
    const upstream = request({ host: '127.0.0.1', port: 22235, path: '/browser/v2',
      headers: { ...req.headers, host: '127.0.0.1:22235' } });
    upstream.on('upgrade', (res, peer, first) => {
      socket.write('HTTP/1.1 101 Switching Protocols\r\n');
      for (let i = 0; i < res.rawHeaders.length; i += 2) socket.write(res.rawHeaders[i] + ': ' + res.rawHeaders[i+1] + '\r\n');
      socket.write('\r\n');
      socket.write(first);
      peer.write(head);
      peer.on('error', () => socket.destroy());
      socket.on('close', () => peer.destroy());
      peer.pipe(socket).pipe(peer);
    });
    socket.on('error', () => upstream.destroy());
    upstream.on('error', () => socket.destroy());
    upstream.on('response', res => { res.resume(); socket.destroy(); });
    upstream.end();
  });
  await new Promise((ok, fail) => server.once('error', fail).listen(0, '127.0.0.1', ok));
  return { url: 'http://127.0.0.1:' + server.address().port, close: () => server.close() };
}
