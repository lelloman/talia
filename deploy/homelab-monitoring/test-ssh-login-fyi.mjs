import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
const rules=JSON.parse(readFileSync(new URL('rules.json',import.meta.url)));
const policy=Function('return ('+readFileSync(new URL('condition.js',import.meta.url),'utf8')+')')();
const rule=name=>{const r=rules.find(r=>r.name===name);assert.ok(r,name);return r;};

const critical=rule('UnexpectedSSHLogin');
assert.equal(critical.labels.severity,'critical','non-key logins stay critical');
assert.match(critical.query,/unexpected_ssh_login_timestamp_seconds.*< 86400/);
assert.match(critical.annotations.description,/other than public-key/);

const fyi=rule('NewSourceSSHKeyLogin');
assert.equal(fyi.labels.severity,'info');
assert.equal(fyi.forMs,0,'sent on the first evaluation');
assert.match(fyi.query,/^\(\{__name__=~"\(vps\|homelab\)_security_new_source_key_login_timestamp_seconds"\} > 0\) and \(time\(\) - .* < (\d+)\)$/);
const window=Number(fyi.query.match(/< (\d+)\)$/)[1]);
assert.ok(window>=300&&window<=3600,'clears within the hour, after several monitor and scrape cycles');

let now=100000;
const sample={hasValue:true,quality:'good',timestamp:now,value:{checked:now,series:[]}};
const ctx={state:{},params:{...fyi.annotations,name:fyi.name,forMs:fyi.forMs,staleMs:fyi.intervalMs*3,severity:fyi.labels.severity},now:()=>now,read:async()=>sample};
const step=async series=>{now+=fyi.intervalMs;sample.timestamp=now;sample.value={checked:now,series};return policy.evaluate(ctx);};
const login=(user,source,value)=>({labels:{instance:'vps-eu',job:'node',user,source},value});

assert.equal((await step([])).active,false);
let r=await step([login('talia-metrics','93.45.221.68',1796931245)]);
assert.equal(r.active,true);
assert.equal(r.severity,'info');
assert.equal(r.actions,undefined,'the FYI uses the info policy actions');
assert.match(r.message,/talia-metrics logged in with a public key from 93\.45\.221\.68/);
assert.match(r.message,/SSH key login from a new source on vps-eu/);
const first=r.stage;
assert.equal((await step([login('talia-metrics','93.45.221.68',1796931245)])).stage,first,'the same event is one message');
r=await step([login('root','93.45.221.68',1796931300)]);
assert.notEqual(r.stage,first,'a later new account/source while active is a new message');
assert.match(r.message,/root logged in with a public key from 93\.45\.221\.68/);
assert.equal((await step([])).active,false,'clears once the window has passed');
console.log('NewSourceSSHKeyLogin: one info message per new event, quiet clearing; UnexpectedSSHLogin stays critical.');
