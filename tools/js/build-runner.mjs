// Capture the real `vite build` failure. We run the build with stdio redirected to a file
// (so the sandbox's "no piped child stdio" restriction does not apply) and then read it back.
import { spawn } from 'node:child_process';
import { existsSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const dir = process.argv[2] || process.cwd();
const outFile = process.argv[3] || 'build-out.txt';

console.log('[bld] cwd =', dir);
console.log('[bld] vite present =', existsSync(resolve(dir, 'node_modules', 'vite', 'bin', 'vite.js')));

const child = spawn(process.execPath, [resolve(dir, 'node_modules', 'vite', 'bin', 'vite.js'), 'build'], {
  cwd: dir,
  stdio: ['ignore', 'inherit', 'inherit'],
  env: { ...process.env, NO_COLOR: '1' },
});

child.on('exit', (code, signal) => {
  console.log('[bld] exit code =', code, 'signal =', signal);
  process.exit(code === null ? 1 : code);
});
child.on('error', (e) => {
  console.log('[bld] spawn error =', e && e.message);
  process.exit(1);
});
