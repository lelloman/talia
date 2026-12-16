import {readFileSync,mkdirSync} from 'node:fs';import vm from 'node:vm';import assert from 'node:assert/strict';
import {chromium} from '../../spikes/runtime/node_modules/playwright/index.mjs';import {spawn} from 'node:child_process';import {once} from 'node:events';
import '../shared/ui.js';import {changes,hosts} from '../../deploy/host-dashboards.mjs';
const source=id=>changes.find(c=>c.key.id===id).document.source,present=vm.runInNewContext('('+source('host-present')+')');
const definitions={'host-layout':TaliaUI.compileDefinition(source('host-layout')),'host-metric-card':TaliaUI.compileDefinition(readFileSync('dashboard/examples/host/metric-card.ui','utf8'))};
const server=spawn('python3',['-u','-m','http.server','0','--bind','127.0.0.1'],{stdio:['ignore','pipe','ignore']});let browser;
try{
 const port=Number(String((await once(server.stdout,'data'))[0]).match(/port (\d+)/)[1]);const origin=`http://127.0.0.1:${port}`;
 browser=await chromium.launch({headless:true,...(process.env.CHROMIUM_PATH?{executablePath:process.env.CHROMIUM_PATH}:{})});const page=await browser.newPage();
 await page.route('**/preview',r=>r.fulfill({contentType:'text/html',body:'<html><head><link rel="stylesheet" href="/dashboard/web/dist/chrome.css"><link rel="stylesheet" href="/dashboard/web/style.css"></head><body><div id="app"></div><template id="host-content"><section data-shell-page="dashboard"><div id="canvas" class="dashboard-canvas"></div></section><section data-shell-page="settings"><div id="appearance"></div></section><div id="agent-access" hidden></div></template><script src="/dashboard/shared/ui.js"></script></body></html>'}));
 await page.goto(origin+'/preview');await page.evaluate(async()=>{await (await import('/dashboard/web/dist/chrome.js')).mountChrome({name:'Operator'},{development:true});window.renderer=new (await import('/dashboard/web/renderer.js')).Renderer(document.querySelector('#canvas'),action=>{window.lastAction=action;});});
 mkdirSync('.local/host-template',{recursive:true});
 for(const [i,p] of hosts.entries()){
  const sample={quality:'good',value:{updated:Date.now(),reachable:true,cpu:12+i*10,memory:100*(4+i)/16,memoryUsedBytes:(4+i)*1073741824,memoryTotalBytes:16*1073741824,memoryAvailableBytes:(12-i)*1073741824,cpuHistory:[10,14,12],cpuMinuteHistory:[10,90,12],cpuPeakHistory:[30,100,40],cpuMinutePeakHistory:[30,100,40],memoryHistory:[18,19,25+i*6.25],network:{device:p.networkDevice,fresh:true,download:2400000,upload:600000,downloadHistory:[1200000,null,2400000],uploadHistory:[300000,null,600000],totals:[1,7,30].map(days=>({days,download:123e9,upload:45e9,observedSeconds:Math.min(days,3)*86400}))},disks:[{id:'root',mount:'/',device:'/dev/sda1',free:70-i*10,availableBytes:(70-i*10)*1e9,totalBytes:100e9}]}};
  if(i===0)sample.value.gitWorkspaces={checked:Date.now()/1000,lastClean:0,success:1,repositories:11,worktrees:11,dirty:['/home/lelloman/crumbles','/home/lelloman/homelab','/home/lelloman/pezzottify'],errors:[]};
  const state=JSON.parse(JSON.stringify({ready:true,presentation:present(sample,p.host)}));if(i===0)Object.assign(state.presentation.repositories,{canCheck:true,checkEnabled:true,checkLabel:'Check now',checkMessage:''});const ui=TaliaUI.compile(changes.find(c=>c.key.kind==='dashboard'&&c.key.id===p.host).document.ui);
  for(const width of [390,1280]){
   await page.setViewportSize({width,height:900});await page.evaluate(({ui,definitions,state})=>renderer.render(TaliaUI.resolve(ui,state,{definitions,width:document.querySelector('#canvas').clientWidth})),{ui,definitions,state});
   await page.getByRole('heading',{name:p.host,exact:true}).waitFor();assert.equal(await page.evaluate(()=>document.querySelector('.lv-main').scrollWidth<=document.querySelector('.lv-main').clientWidth),true);
   assert.equal(await page.evaluate(()=>[...document.querySelectorAll('canvas')].filter(c=>c.chartProps?.peakValues?.some(Number.isFinite)).length),1);
   await page.getByRole('img',{name:/Average:.*Max:/}).waitFor();
   await page.getByRole('img',{name:/Download:.*Upload:/}).waitFor();
   await page.getByText('2.4 MB/s',{exact:true}).waitFor();
   await page.getByText('Partial history · 3.0 days sampled',{exact:true}).first().waitFor();
   assert.equal(await page.locator('figcaption').filter({visible:true}).count(),3);assert.ok((await page.locator('figcaption').filter({visible:true}).first().textContent()).startsWith('Past 24 hours · 5-minute CPU averages'));
   assert.equal(await page.locator('figure canvas').filter({visible:true}).count(),3);
   assert.equal(await page.getByRole('radio',{name:'Show past 24 hours of CPU',checked:true}).count(),1);
   await page.waitForFunction(()=>[...document.querySelectorAll('figure canvas')].filter(c=>c.getBoundingClientRect().width>0).every(c=>{const r=c.getBoundingClientRect(),d=devicePixelRatio;return Math.abs(c.width-r.width*d)<=1&&Math.abs(c.height-r.height*d)<=1;}));
   assert.equal(await page.evaluate(()=>[...document.querySelectorAll('figure')].filter(e=>e.getBoundingClientRect().width>0).every(e=>{const canvas=e.querySelector('canvas').getBoundingClientRect(),caption=e.querySelector('figcaption').getBoundingClientRect(),next=e.nextElementSibling?.getBoundingClientRect();return canvas.bottom<=caption.top&&(!next?.height||caption.bottom<=next.top)})),true);
   await page.getByText(`Used ${(4+i).toFixed(1)} of 16.0 GiB · ${(12-i).toFixed(1)} GiB available`,{exact:true}).waitFor();
   if(i===0){await page.getByRole('button',{name:'Check now',exact:true}).click();assert.equal(await page.evaluate(()=>window.lastAction),'checkRepositories');await page.getByText('⚠ Git worktrees need attention',{exact:true}).waitFor();await page.getByText('3 dirty worktrees: ~/crumbles, ~/homelab, ~/pezzottify',{exact:true}).waitFor();}
   else assert.equal(await page.getByText('⚠ Git worktrees need attention',{exact:true}).count(),0);
   await page.screenshot({path:'.local/host-template/'+p.host+'-'+width+'.png',fullPage:true});
   if(i===0&&width===390){await page.getByRole('radio',{name:'Show past hour of CPU',exact:true}).check();assert.equal(await page.evaluate(()=>window.lastAction),'cpuHour');const hourState=JSON.parse(JSON.stringify({ready:true,presentation:present(sample,p.host,'hour')}));await page.evaluate(({ui,definitions,state})=>renderer.render(TaliaUI.resolve(ui,state,{definitions,width:document.querySelector('#canvas').clientWidth})),{ui,definitions,state:hourState});await page.getByText('Past hour · 1-minute CPU averages',{exact:false}).waitFor();assert.equal(await page.getByRole('radio',{name:'Show past hour of CPU',checked:true}).count(),1);await page.screenshot({path:'.local/host-template/'+p.host+'-hour-390.png',fullPage:true});}
  }
 }
 await page.evaluate(()=>location.hash='#settings');await page.getByRole('radio',{name:'Dark',exact:true}).check();await page.evaluate(()=>location.hash='#dashboard');
 await page.screenshot({path:'.local/host-template/vps-us-dark-1280.png',fullPage:true});
 // Each mounted Vue control must retain focus and have an independent radio name.
 await page.evaluate(()=>{window.controlTree={type:'Column',id:'controls',props:{},children:['first','second'].map(id=>({type:'SegmentedControl',id,props:{label:id},children:['day','hour'].map(value=>({type:'Button',id:id+'/'+value,props:{text:value,selected:value==='day',onClick:{action:value}},children:[]}))}))};renderer.render(window.controlTree);});
 await page.getByRole('radiogroup',{name:'second',exact:true}).getByRole('radio',{name:'hour',exact:true}).check();
 assert.equal(await page.getByRole('radiogroup',{name:'first',exact:true}).getByRole('radio',{name:'day',exact:true}).isChecked(),true);
 assert.equal(await page.evaluate(()=>window.lastAction),'hour');
 assert.equal(await page.evaluate(()=>{const focused=document.activeElement;controlTree.children[1].children.forEach(c=>c.props.selected=c.props.text==='hour');renderer.render(controlTree);return document.activeElement===focused&&focused.isConnected;}),true);
 await page.evaluate(()=>renderer.render({type:'Column',id:'empty',props:{},children:[]}));assert.equal(await page.locator('#canvas .lv-segmented').count(),0);
 console.log('PASS: all three host dashboards at 390px and 1280px');
}finally{await browser?.close();server.kill();}
