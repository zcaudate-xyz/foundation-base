import {test} from 'node:test';
import assert from 'node:assert/strict';
import {spawn} from 'node:child_process';
import {mkdtempSync, writeFileSync, readFileSync, existsSync, rmSync} from 'node:fs';
import {tmpdir} from 'node:os';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
const runner = fileURLToPath(new URL('../../../resources-config/assets/app.manage/config-runner.mjs', import.meta.url));
const wait = async predicate => {
  const end = Date.now() + 10000;
  while (!await predicate()) {
    if (Date.now() > end) throw Error('Timed out waiting for service group');
    await new Promise(resolve => setTimeout(resolve, 30));
  }
};
test('a configured service and companion share lifecycle, directory and environment', async () => {
  const root = mkdtempSync(path.join(tmpdir(), 'manage-group-'));
  const config = path.join(root, 'services.json');
  const script = "require('node:fs').writeFileSync('companion.pid',String(process.pid));setInterval(()=>{},1000)";
  writeFileSync(config, JSON.stringify([{id:'web',directory:root,env:{FIXTURE_VALUE:'configured content'},
    companions:[{command:[process.execPath,'-e',script]}],
    command:[process.execPath,'-e',"const s=require('node:http').createServer((q,r)=>r.end(process.env.FIXTURE_VALUE));s.listen(0,'127.0.0.1',()=>require('node:fs').writeFileSync('port',String(s.address().port)))"]}]));
  const child = spawn(process.execPath,[runner,config,'web'],{cwd:root,stdio:'pipe'});
  let exited = false; child.on('exit',()=>{exited=true;});
  let companion;
  try {
    await wait(()=>existsSync(path.join(root,'port')) && existsSync(path.join(root,'companion.pid')));
    const port = readFileSync(path.join(root,'port'),'utf8');
    companion = Number(readFileSync(path.join(root,'companion.pid'),'utf8'));
    assert.equal(await (await fetch(`http://127.0.0.1:${port}`)).text(), 'configured content');
    child.kill('SIGTERM'); await wait(()=>exited);
    assert.throws(()=>process.kill(companion,0));
    await assert.rejects(fetch(`http://127.0.0.1:${port}`));
    assert.equal(child.exitCode,0);
  } finally {
    if (!exited) child.kill('SIGTERM');
    if (companion) {try {process.kill(companion,'SIGKILL');} catch {}}
    rmSync(root,{recursive:true,force:true});
  }
});
test('missing prerequisites fail before either command starts', async () => {
  const root = mkdtempSync(path.join(tmpdir(), 'manage-missing-'));
  const config = path.join(root,'services.json');
  writeFileSync(config,JSON.stringify([{id:'web','required-files':['absent'],'required-message':'Install dependencies',command:[process.execPath,'-e',"require('node:fs').writeFileSync('started','bad')"]}]));
  const child=spawn(process.execPath,[runner,config,'web'],{cwd:root}); let stderr='';child.stderr.on('data',chunk=>stderr+=chunk);
  const exit=await new Promise(resolve=>child.on('exit',resolve));
  assert.notEqual(exit,0);assert.match(stderr,/Install dependencies/);assert.equal(existsSync(path.join(root,'started')),false);
  rmSync(root,{recursive:true,force:true});
});
test('a failed companion stops the primary and preserves the failure exit code', async () => {
  const root=mkdtempSync(path.join(tmpdir(),'manage-failure-'));
  const config=path.join(root,'services.json');
  writeFileSync(config,JSON.stringify([{id:'web',directory:root,
    companions:[{command:[process.execPath,'-e',"setInterval(()=>{if(require('node:fs').existsSync('primary.pid'))process.exit(7)},20)"]}],
    command:[process.execPath,'-e',"require('node:fs').writeFileSync('primary.pid',String(process.pid));setInterval(()=>{},1000)"]}]));
  const child=spawn(process.execPath,[runner,config,'web'],{cwd:root});
  const exit=await new Promise(resolve=>child.on('exit',resolve));
  const primary=Number(readFileSync(path.join(root,'primary.pid'),'utf8'));
  try {assert.equal(exit,7);assert.throws(()=>process.kill(primary,0));}
  finally {try {process.kill(primary,'SIGKILL');} catch {} rmSync(root,{recursive:true,force:true});}
});
