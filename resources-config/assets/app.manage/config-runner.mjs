// One framework-owned service group. Commands are trusted project configuration.
import {spawn} from 'node:child_process';
import {readFileSync, existsSync} from 'node:fs';
import path from 'node:path';
const [file, id] = process.argv.slice(2);
const config = JSON.parse(readFileSync(file, 'utf8')).find(item => item.id === id);
if (!config) throw Error(`Unknown service: ${id}`);
for (const file of config['required-files'] || []) {
  if (!existsSync(path.resolve(file))) throw Error(config['required-message'] || `Missing prerequisite: ${file}`);
}
const children = [];
let stopping = false;
function stop(code = 0) {
  if (stopping) return;
  stopping = true;
  process.exitCode = code;
  for (const child of children) if (child.exitCode === null) child.kill('SIGTERM');
}
for (const signal of ['SIGINT', 'SIGTERM']) process.on(signal, () => stop());
for (const item of [...(config.companions || []), config]) {
  const env = {...process.env};
  delete env.CLASSPATH;
  Object.assign(env, config.env || {}, item.env || {});
  const child = spawn(item.command[0], item.command.slice(1), {
    cwd: path.resolve(item.directory || config.directory || '.'), env, stdio:'inherit',
  });
  children.push(child);
  child.on('error', error => {console.error(error.message); stop(1);});
  child.on('exit', code => {if (!stopping) stop(code || 1);});
}
