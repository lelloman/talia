// Trusted administrative shell. No bot credential is saved in browser storage.
export async function startTelegram(account){
 const $=id=>document.getElementById(id),root=$('telegram-settings');
 let state,busy=false;
 const status=text=>$('telegram-status').textContent=text;
 function button(text,action){const b=document.createElement('button');b.className='lv-button lv-button--neutral lv-button--compact';b.textContent=text;b.onclick=()=>attempt(action);return b;}
 async function attempt(fn){if(busy)return;busy=true;root.setAttribute('aria-busy','true');try{await fn();await refresh();}catch(e){status(e.message);}finally{busy=false;root.removeAttribute('aria-busy');}}
 async function refresh(){
  root.hidden=!!window.taliaViewer;if(root.hidden)return;
  state=await account({op:'telegramStatus'});
  $('telegram-enabled').checked=state.enabled;
  $('telegram-investigations').checked=state.investigations;
  $('telegram-investigations').disabled=!state.investigationsAvailable&&!state.investigations;
  $('telegram-sources').value=state.sources.join(', ');
  $('telegram-ai-status').textContent=state.ai.configured?'simple-ai model: '+state.ai.model:state.ai.error;

  status(state.error||(!state.bot?'No bot connected.':(state.enabled?'Connected to @':'Paused: @')+state.bot+(state.lastPoll?' · Last poll '+new Date(state.lastPoll).toLocaleString():'')));
  $('telegram-pairs').replaceChildren(...state.pairs.map(p=>{
   const row=document.createElement('div');row.className='talia-item';
   if(!p.candidate){const text=document.createElement('p');text.textContent='Send /pair '+p.code+' in the destination chat (expires '+new Date(p.expires).toLocaleTimeString()+'). Then refresh.';row.append(text);return row;}
   const c=p.candidate,label=document.createElement('p');label.textContent=`${c.name} · ${c.kind} chat ${c.chat} · account ${c.user_name||'anonymous/channel'} (${c.user??'none'})`;const actions=document.createElement('div');actions.className='lv-row';row.append(label,actions);
   actions.append(button('Approve delivery only',()=>account({op:'telegramApprove',code:p.code,delivery:true,investigate:false})));
   if(c.user)actions.append(button('Approve delivery and investigations',()=>account({op:'telegramApprove',code:p.code,delivery:true,investigate:true})),button('Approve investigations only',()=>account({op:'telegramApprove',code:p.code,delivery:false,investigate:true})));
   return row;
  }));
  $('telegram-peers').replaceChildren(...state.peers.map(p=>{
   const row=document.createElement('div'),label=document.createElement('p');row.className='talia-item';label.textContent=`${p.name} (${p.chat}) · Destination: telegram-${p.chat}`;row.append(label);
   for(const [field,title] of [['delivery','Report and alert delivery'],['investigate','Allow investigations in this chat']]){const l=document.createElement('label'),c=document.createElement('input');l.className='lv-check';c.type='checkbox';c.checked=p[field];c.disabled=field==='investigate'&&p.kind==='channel';c.onchange=()=>attempt(()=>account({op:'telegramPeer',peer:{...p,[field]:c.checked}}));l.append(c,document.createTextNode(title));row.append(l);}
   if(p.delivery)row.append(button('Send test message',()=>account({op:'telegramTest',chat:p.chat})));return row;
  }));
  $('telegram-users').replaceChildren(...state.users.map(u=>{const row=document.createElement('div');row.className='talia-row';const who=document.createElement('span');who.textContent=`${u.name} · ${u.id}`;row.append(who,button('Revoke investigation access',()=>account({op:'telegramRevokeUser',id:u.id})));return row;}));
  $('telegram-deliveries').textContent=state.deliveries.map(d=>`${d.status}: ${d.count}`).join(' · ');
  $('telegram-jobs').replaceChildren(...state.jobs.map(j=>{const p=document.createElement('p');p.textContent=`Investigation ${j.id}: ${j.status}${j.error?' · '+j.error:''}${j.run?' · Run '+j.run:''}`;return p;}));
 }
 $('telegram-connect').onclick=()=>attempt(async()=>{const token=$('telegram-token').value;try{await account({op:'telegramConnect',token,expected:state.version});}finally{$('telegram-token').value='';}});
 $('telegram-pair').onclick=()=>attempt(()=>account({op:'telegramPair'}));
 $('telegram-refresh').onclick=()=>attempt(async()=>{});
 $('telegram-save').onclick=()=>attempt(()=>account({op:'telegramSettings',expected:state.version,enabled:$('telegram-enabled').checked,investigations:$('telegram-investigations').checked,sources:$('telegram-sources').value.split(',').map(v=>v.trim()).filter(Boolean)}));
 window.addEventListener('hashchange',()=>{if(location.hash==='#settings'&&!busy)attempt(async()=>{});else if(location.hash!=='#settings')$('telegram-token').value='';});
 window.addEventListener('talia-ai-account-changed',()=>{if(!busy)attempt(async()=>{});});
 await attempt(async()=>{});
}
