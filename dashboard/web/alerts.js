import {renderState} from './dist/chrome.js';
// Trusted host transport. No credentials are passed to the dashboard worker.
export async function alertRequest(op,args={}){
 const token=sessionStorage.getItem('talia.alertCredential');if(!window.taliaOidc&&!token)throw Error('Alert access is not configured');
 if(!['snapshot','history','config','audit'].includes(op)&&!args.requestId)args={...args,requestId:crypto.randomUUID()};
 const response=await fetch('/alerts',{method:'POST',headers:{'Content-Type':'application/json',...(!window.taliaOidc?{Authorization:'Bearer '+token}:{})},body:JSON.stringify({op,args,...(window.taliaOidc?{dashboard:window.taliaDashboard}: {})}),signal:AbortSignal.timeout(5000)});
 if(!response.ok)throw Error('Alert connection failed');const result=await response.json();if(result.error)throw Error(result.error);return result;
}
const panel=document.querySelector('#alerts-panel');
if(panel){
 const access=document.querySelector('#alert-access'),status=document.querySelector('#alert-status'),list=document.querySelector('#alert-list');
 document.querySelector('#alert-connect').onclick=()=>{if(access.value){sessionStorage.setItem('talia.alertCredential',access.value);access.value='';}refresh();};
 const node=(tag,text,className='')=>{const n=document.createElement(tag);n.textContent=text;if(className)n.className=className;return n;};
 const button=(text,action,variant='ghost')=>{const b=node('button',text,`lv-button lv-button--${variant} lv-button--compact`);b.onclick=async()=>{b.disabled=true;try{await action();await refresh(true);}catch(e){status.textContent=String(e);b.disabled=false;}};return b;};
 const label=text=>text.charAt(0).toUpperCase()+text.slice(1);
 const tone=a=>!a.active?'neutral':['critical','error'].includes(a.severity)?'error':a.severity==='info'?'info':'warning';
 const card=(name,items)=>{const ul=node('ul','','lv-list');ul.setAttribute('role','list');ul.setAttribute('aria-label',name);ul.append(...items);return ul;};
 // Opened histories and the last drawing survive polling, so reading or focus is not interrupted.
 const histories=new Map();let drawn='';
 async function refresh(force=false){if(panel.hidden||panel.closest('[data-shell-page]')?.hidden||document.hidden)return;
  try{const state=await alertRequest('snapshot');status.textContent='';
   const silences=state.silences.filter(s=>s.until>state.now),signature=JSON.stringify([state.alerts,state.deliveries,silences,state.evaluations,window.taliaViewer]);
   if(force!==true&&signature===drawn)return;drawn=signature;
   const alerts=state.alerts.map(a=>{const item=node('li','','talia-item'),actions=node('div','','lv-row');
    item.append(node('h3',a.key),node('p',`${label(a.severity)} · ${a.active?'Active':'Resolved'}${a.acknowledgement?' · Acknowledged by '+a.acknowledgement.actor:''}`,'lv-badge lv-badge--'+tone(a)),node('p',a.message));
    for(const d of state.deliveries.filter(d=>d.key===a.key&&(d.error||d.status==='failed')))item.append(node('p',`${d.destination}: ${d.status}${d.error?' — '+d.error:''}`,'lv-caption'));
    if(!window.taliaViewer&&a.active&&!a.acknowledgement)actions.append(button('Acknowledge',()=>alertRequest('acknowledge',{key:a.key,occurrence:a.occurrence,expected:a.revision}),'neutral'));
    if(!window.taliaViewer)actions.append(button('Silence for 1 hour',()=>alertRequest('silence_save',{expected:0,silence:{id:crypto.randomUUID(),version:1,key:a.key,until:state.now+3600000,reason:'Dashboard maintenance'}})));
    actions.append(button('History',async()=>{histories.set(a.key,(await alertRequest('history',{key:a.key})).occurrences);}));item.append(actions);
    const history=histories.get(a.key);if(history)item.append(...history.map(h=>node('p',`Occurrence ${h.occurrence}: ${h.active?'active':'resolved'} · ${h.message}`,'lv-caption')));
    return item;
   });
   const silenced=silences.map(s=>{const item=node('li','','talia-row');item.append(node('span',`Silenced: ${s.key||JSON.stringify(s.labels)} until ${new Date(s.until).toLocaleString()}`));if(!window.taliaViewer)item.append(button('End silence',()=>alertRequest('silence_save',{expected:s.version,silence:{...s,version:s.version+1,until:0}})));return item;});
   const errors=state.evaluations.filter(e=>e.error).map(e=>node('p',`${e.id}: ${e.error}`,'lv-alert lv-alert--error'));
   const empty=[];if(!alerts.length){const root=node('div','');renderState(root,{illustration:'empty',title:'No alerts',description:'Alerts appear here when a monitored limit is crossed.'});empty.push(root);}
   list.replaceChildren(...errors,...(alerts.length?[card('Alerts',alerts)]:empty),...(silenced.length?[card('Silences',silenced)]:[]));
  }catch(e){status.textContent=String(e);}
 }
 panel.addEventListener('toggle',refresh);window.addEventListener('hashchange',refresh);document.querySelector('#alert-refresh').onclick=()=>refresh(true);setInterval(refresh,3000);
}
