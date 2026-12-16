import {mountReportSchedules} from './report-schedules.js';
import {mountChats} from './chats.js';
// Framework-owned application chrome. The dashboard host owns one retained DOM island.
import {createApp,h,ref,computed,nextTick,watch,render} from 'vue';
import {LelloSection,LelloSegmentedControl,LelloTheme,LelloScaffold,LelloAccount,LelloDialog,LelloButton,LelloConnectionStatus,LelloSignOutButton,LelloState} from '@lelloman/lellodesign-vue';
import '@lelloman/lellodesign-vue/style.css';
// Thin adapter between the declarative dashboard and the library-owned control.
export function renderSegmentedControl(root,props){render(props?h(LelloSegmentedControl,props):null,root);}
// Empty and failed regions drawn by the host's plain modules.
export function renderState(root,props){render(props?h(LelloState,props):null,root);}
const read=(key,fallback)=>{try{return localStorage.getItem(key)??fallback;}catch{return fallback;}};
const save=(key,value)=>{try{localStorage.setItem(key,value);}catch{}};
// Material Symbols, outlined, weight 400 (Apache License 2.0, Google LLC), inlined to avoid an icon dependency.
const paths={chats:'M240-399h313v-60H240v60Zm0-130h480v-60H240v60Zm0-130h480v-60H240v60ZM80-80v-740q0-24 18-42t42-18h680q24 0 42 18t18 42v520q0 24-18 42t-42 18H240L80-80Zm134-220h606v-520H140v600l74-80Zm-74 0v-520 520Z',reports:'M319-250h322v-60H319v60Zm0-170h322v-60H319v60ZM220-80q-24 0-42-18t-18-42v-680q0-24 18-42t42-18h361l219 219v521q0 24-18 42t-42 18H220Zm331-554v-186H220v680h520v-494H551ZM220-820v186-186 680-680Z',dashboard:'M510-570v-270h330v270H510ZM120-450v-390h330v390H120Zm390 330v-390h330v390H510Zm-390 0v-270h330v270H120Zm60-390h210v-270H180v270Zm390 330h210v-270H570v270Zm0-450h210v-150H570v150ZM180-180h210v-150H180v150Zm210-330Zm180-120Zm0 180ZM390-330Z',alerts:'M160-200v-60h80v-304q0-84 49.5-150.5T420-798v-22q0-25 17.5-42.5T480-880q25 0 42.5 17.5T540-820v22q81 17 130.5 83.5T720-564v304h80v60H160Zm320-302Zm0 422q-33 0-56.5-23.5T400-160h160q0 33-23.5 56.5T480-80ZM300-260h360v-304q0-75-52.5-127.5T480-744q-75 0-127.5 52.5T300-564v304Z',settings:'m388-80-20-126q-19-7-40-19t-37-25l-118 54-93-164 108-79q-2-9-2.5-20.5T185-480q0-9 .5-20.5T188-521L80-600l93-164 118 54q16-13 37-25t40-18l20-127h184l20 126q19 7 40.5 18.5T669-710l118-54 93 164-108 77q2 10 2.5 21.5t.5 21.5q0 10-.5 21t-2.5 21l108 78-93 164-118-54q-16 13-36.5 25.5T592-206L572-80H388Zm48-60h88l14-112q33-8 62.5-25t53.5-41l106 46 40-72-94-69q4-17 6.5-33.5T715-480q0-17-2-33.5t-7-33.5l94-69-40-72-106 46q-23-26-52-43.5T538-708l-14-112h-88l-14 112q-34 7-63.5 24T306-642l-106-46-40 72 94 69q-4 17-6.5 33.5T245-480q0 17 2.5 33.5T254-413l-94 69 40 72 106-46q24 24 53.5 41t62.5 25l14 112Zm44-210q54 0 92-38t38-92q0-54-38-92t-92-38q-54 0-92 38t-38 92q0 54 38 92t92 38Zm0-130Z',sharing:'M686-80q-47.5 0-80.75-33.25T572-194q0-8 5-34L278-403q-16.28 17.34-37.64 27.17Q219-366 194-366q-47.5 0-80.75-33T80-480q0-48 33.25-81T194-594q24 0 45 9.3 21 9.29 37 25.7l301-173q-2-8-3.5-16.5T572-766q0-47.5 33.25-80.75T686-880q47.5 0 80.75 33.25T800-766q0 47.5-33.25 80.75T686-652q-23.27 0-43.64-9Q622-670 606-685L302-516q3 8 4.5 17.5t1.5 18q0 8.5-1 16t-3 15.5l303 173q16-15 36.09-23.5 20.1-8.5 43.07-8.5Q734-308 767-274.75T800-194q0 47.5-33.25 80.75T686-80Zm.04-60q22.96 0 38.46-15.54 15.5-15.53 15.5-38.5 0-22.96-15.54-38.46-15.53-15.5-38.5-15.5-22.96 0-38.46 15.54-15.5 15.53-15.5 38.5 0 22.96 15.54 38.46 15.53 15.5 38.5 15.5Zm-492-286q22.96 0 38.46-15.54 15.5-15.53 15.5-38.5 0-22.96-15.54-38.46-15.53-15.5-38.5-15.5-22.96 0-38.46 15.54-15.5 15.53-15.5 38.5 0 22.96 15.54 38.46 15.53 15.5 38.5 15.5ZM724.5-727.54q15.5-15.53 15.5-38.5 0-22.96-15.54-38.46-15.53-15.5-38.5-15.5-22.96 0-38.46 15.54-15.5 15.53-15.5 38.5 0 22.96 15.54 38.46 15.53 15.5 38.5 15.5 22.96 0 38.46-15.54ZM686-194ZM194-480Zm492-286Z',users:'M38-160v-94q0-35 18-63.5t50-42.5q73-32 131.5-46T358-420q62 0 120 14t131 46q32 14 50.5 42.5T678-254v94H38Zm700 0v-94q0-63-32-103.5T622-423q69 8 130 23.5t99 35.5q33 19 52 47t19 63v94H738ZM250-523q-42-42-42-108t42-108q42-42 108-42t108 42q42 42 42 108t-42 108q-42 42-108 42t-108-42Zm426 0q-42 42-108 42-11 0-24.5-1.5T519-488q24-25 36.5-61.5T568-631q0-45-12.5-79.5T519-774q11-3 24.5-5t24.5-2q66 0 108 42t42 108q0 66-42 108ZM98-220h520v-34q0-16-9.5-31T585-306q-72-32-121-43t-106-11q-57 0-106.5 11T130-306q-14 6-23 21t-9 31v34Zm324.5-346.5Q448-592 448-631t-25.5-64.5Q397-721 358-721t-64.5 25.5Q268-670 268-631t25.5 64.5Q319-541 358-541t64.5-25.5ZM358-220Zm0-411Z'};
export async function mountChrome(identity,{development=false,signOut=()=>{}}={}){
 const preference=read('talia.appearance','system'),appearance=ref(['light','dark','system'].includes(preference)?preference:'system');
 const darkMedia=matchMedia('(prefers-color-scheme: dark)'),mobileMedia=matchMedia('(max-width:759px)');
 const systemDark=ref(darkMedia.matches),mobile=ref(mobileMedia.matches),collapsed=ref(read('talia.sidebarCollapsed','false')==='true');
 const active=ref('dashboard'),admin=ref(false),canAlert=ref(development),dialog=ref(false),status=ref('connecting');
 const theme=computed(()=>`blue-${appearance.value==='system'?(systemDark.value?'dark':'light'):appearance.value}`);
 const items=computed(()=>[{id:'dashboard',label:'Dashboard'},...(admin.value?[{id:'chats',label:'Chats'}]:[]),...(canAlert.value?[{id:'alerts',label:'Alerts'}]:[]),{id:'settings',label:'Settings'},...(admin.value?[{id:'reports',label:'Reports'},{id:'sharing',label:'Sharing'},{id:'users',label:'Users'}]:[])].map(i=>({...i,href:'#'+i.id})));
 darkMedia.addEventListener('change',e=>systemDark.value=e.matches);mobileMedia.addEventListener('change',e=>mobile.value=e.matches);
 watch(appearance,v=>save('talia.appearance',v));watch(collapsed,v=>save('talia.sidebarCollapsed',String(v)));
 watch(theme,v=>{document.documentElement.style.colorScheme=v.endsWith('-dark')?'dark':'light';},{immediate:true});
 const island=document.querySelector('#host-content').content.cloneNode(true);let islandRoot;const scroll=new Map();
 function route(focus=false){const desired=location.hash.slice(1)||'dashboard';if(desired.startsWith('lello-main-'))return;const next=items.value.some(i=>i.id===desired)?desired:'dashboard';const main=document.querySelector('.lv-main');if(main)scroll.set(active.value,main.scrollTop);active.value=next;
  document.querySelectorAll('[data-shell-page]').forEach(p=>p.hidden=p.dataset.shellPage!==next);
  document.title=`${items.value.find(i=>i.id===next)?.label||'Dashboard'} · Talìa`;
  if(focus)requestAnimationFrame(()=>{document.querySelector(`[data-shell-page="${next}"]`)?.focus({preventScroll:true});if(main)main.scrollTop=scroll.get(next)||0;});
 }
 const app=createApp({setup(){return()=>h(LelloTheme,{theme:theme.value},{default:()=>[
  h(LelloScaffold,{productName:'Talìa',title:items.value.find(i=>i.id===active.value)?.label,items:items.value,active:active.value,mobileNavigation:'drawer',collapsed:collapsed.value,'onUpdate:collapsed':v=>collapsed.value=v,onNavigate:(item,e)=>{if(e.button!==0||e.ctrlKey||e.metaKey||e.shiftKey||e.altKey)return;e.preventDefault();if(location.hash!==item.href)location.hash=item.href;else route(true);}},{
   logo:()=>h('img',{src:'/assets/brand/brand.svg',alt:'',width:36,height:36}),
   'nav-icon':({item})=>h('svg',{viewBox:'0 -960 960 960',fill:'currentColor'},[h('path',{d:paths[item.id]})]),
   account:({compact})=>h('div',{class:'lv-account-row'},[h(LelloAccount,{name:identity.name,compact,label:development?'Local development':'Lello account',onActivate:()=>dialog.value=true}),...(development?[]:[h(LelloSignOutButton,{onConfirm:signOut})])]),
   'header-actions':()=>[active.value==='chats'?h(LelloButton,{class:'lv-desktop-only',onClick:()=>dispatchEvent(new Event('talia-new-chat'))},{default:()=>'New chat'}):null,h('div',{class:'lv-header-controls'},[h(LelloConnectionStatus,{state:status.value,label:'Talìa connection'})])],
   default:()=>h('div',{class:'talia-host lv-workspace',ref:el=>{if(el&&!islandRoot){islandRoot=el;el.append(island);}}})
  }),
  h(LelloDialog,{title:development?'Development session':'Your Lello account',modelValue:dialog.value,'onUpdate:modelValue':v=>dialog.value=v},{default:()=>[h('p',{id:'account-name'},identity.name),h('p',{id:'account-role',class:'lv-muted'},development?'Development':admin.value?'Administrator':'Viewer')],actions:()=>h(LelloButton,{variant:'neutral',onClick:()=>dialog.value=false},{default:()=> 'Close'})})
 ]});}});
 app.mount('#app');await nextTick();
 document.querySelectorAll('[data-lello-section]').forEach(root=>{
  const heading=root.querySelector('summary'),title=heading.textContent;heading.remove();
  const content=document.createDocumentFragment();while(root.firstChild)content.append(root.firstChild);
  const sectionApp=createApp({render:()=>h(LelloSection,{title,description:root.dataset.description},{default:()=>h('div',{class:'talia-section-content',ref:el=>{if(el&&content.childNodes.length)el.append(content);}})})});
  sectionApp.config.idPrefix='talia-'+root.id;sectionApp.mount(root);
 });
 // Appearance belongs to Settings; the header keeps only the screen's action and the connection.
 const appearanceRoot=document.getElementById('appearance');
 if(appearanceRoot)createApp({render:()=>h(LelloSegmentedControl,{name:'talia-appearance',label:'Appearance',modelValue:appearance.value,options:[{value:'light',label:'Light'},{value:'dark',label:'Dark'},{value:'system',label:'System'}],'onUpdate:modelValue':v=>appearance.value=v})}).mount(appearanceRoot);
 const emptyRoot=document.getElementById('empty-dashboard');
 if(emptyRoot)createApp({render:()=>h(LelloState,{illustration:'empty',headingLevel:2,title:'No dashboards available yet',description:'An admin can create a dashboard with MCP and share it with you. It will appear here when available.'},{action:()=>h(LelloButton,{id:'refresh-dashboards',variant:'neutral'},{default:()=>'Refresh dashboards'})})}).mount(emptyRoot);
 if(development)document.getElementById('agent-access').hidden=true;route();addEventListener('hashchange',()=>route(true));
 window.taliaShell={update({isAdmin=admin.value,alerts=canAlert.value,connected}={}){admin.value=isAdmin;canAlert.value=alerts;if(connected!==undefined)status.value=connected?'connected':'disconnected';route();},status(value){status.value=value==='connecting...'?'connecting':value==='disconnected'?'disconnected':'connected';}};
 addEventListener('talia-connection',e=>window.taliaShell.status(e.detail));
 window.taliaReportSchedules=account=>mountReportSchedules(account,identity.subject);
 window.taliaChats=account=>mountChats(account,identity.subject);
 return window.taliaShell;
}
