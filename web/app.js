(function(){
'use strict';
var KEY='ph_token',PREV='ph_prev_ip',SRC='ph_src';
var tok=null,health=null,telem=null,status=null,hubBusy=false;

// token from "Add another device" link: /#t=<32 hex>; never from the query string
(function(){
  var m=/^#t=([0-9a-f]{32})$/.exec(location.hash);
  if(m){try{localStorage.setItem(KEY,m[1])}catch(e){}history.replaceState(null,'',location.pathname)}
  try{tok=localStorage.getItem(KEY)}catch(e){}
})();

function $(id){return document.getElementById(id)}
function h(tag,props){
  var e=document.createElement(tag),k,i,c;
  for(k in props||{}){if(k==='cls')e.className=props[k];else if(k==='text')e.textContent=props[k];else if(k.slice(0,2)==='on')e.addEventListener(k.slice(2),props[k]);else e.setAttribute(k,props[k])}
  for(i=2;i<arguments.length;i++){c=arguments[i];if(c!=null)e.appendChild(typeof c==='string'?document.createTextNode(c):c)}
  return e;
}
var tt;
function toast(msg){var t=$('toast');t.textContent=msg;t.className='show';clearTimeout(tt);tt=setTimeout(function(){t.className=''},2400)}

function api(path,opt){
  return fetch(path,opt).then(function(r){return r.json().catch(function(){return{}}).then(function(j){return{status:r.status,j:j}})});
}
function post(path,body){
  if(!tok){toast('Pair this phone first');return Promise.resolve({status:401,j:{}})}
  return api(path,{method:'POST',headers:{'Content-Type':'application/json','X-Bridge-Token':tok},body:JSON.stringify(body)}).then(function(r){
    if(r.status===401){toast('Not authorised. Pair again or use Add another device.')}
    else if(r.status===429){toast('Slow down: 20 changes per minute')}
    else if(r.status>=400){toast((r.j&&r.j.error)||('Error '+r.status))}
    return r;
  }).catch(function(){toast('Cannot reach the TV');return{status:0,j:{}}});
}
function get(path){return api(path).then(function(r){return r.j})}

// ---------- cards ----------
var app=$('app');
function card(title){var c=h('section',{cls:'card'},h('h2',{text:title}));app.appendChild(c);return c}

// Pair
var pairCard=card('This phone'),pairBody=h('div');pairCard.appendChild(pairBody);
function renderPair(){
  pairBody.textContent='';
  if(!health){pairBody.appendChild(h('p',{text:'Looking for the TV...'}));return}
  if(!health.paired){
    if(health.pairingOpen){
      pairBody.appendChild(h('p',{text:'Reading works without setup. To change settings, pair this phone once. The first phone to tap this wins, and it locks right after.'}));
      pairBody.appendChild(h('button',{cls:'primary',text:'Pair this phone',onclick:doPair}));
    }else pairBody.appendChild(h('p',{cls:'warn',text:'The pairing window is closed. Relaunch the PanelPilot app on the TV to open it for 10 minutes.'}));
  }else if(tok){
    pairBody.appendChild(h('p',{text:'Paired. This phone can change settings.'}));
    pairBody.appendChild(h('button',{text:'Add another device',onclick:showAdd}));
    pairBody.appendChild(h('div',{id:'addbox'}));
  }else pairBody.appendChild(h('p',{cls:'warn',text:'This TV is paired to another phone. On that phone tap Add another device, then open the link here.'}));
  setWrites();
}
function doPair(){
  api('/pair',{method:'POST',headers:{'Content-Type':'application/json'},body:'{}'}).then(function(r){
    if(r.status===200&&r.j.token){tok=r.j.token;try{localStorage.setItem(KEY,tok)}catch(e){}toast('Paired');refresh()}
    else toast((r.j&&r.j.error)||'Could not pair');
  }).catch(function(){toast('Cannot reach the TV')});
}
function showAdd(){
  var url=location.origin+'/#t='+tok,box=$('addbox');box.textContent='';
  box.appendChild(h('p',{cls:'warn',text:'Anyone with this link can change TV settings. Open it on the new device, then delete the message.'}));
  box.appendChild(h('pre',{text:url}));
  box.appendChild(h('button',{text:'Copy link',onclick:function(){copy(url)}}));
}
function copy(text){
  function fallback(){var t=h('textarea',{style:'position:fixed;opacity:0'});t.value=text;document.body.appendChild(t);t.select();t.setSelectionRange(0,text.length);var ok=false;try{ok=document.execCommand('copy')}catch(e){}document.body.removeChild(t);toast(ok?'Copied':'Copy failed: select the text manually')}
  if(navigator.clipboard&&window.isSecureContext)navigator.clipboard.writeText(text).then(function(){toast('Copied')},fallback);else fallback();
}

// Panel health
var panelCard=card('Panel hours and pixel refresh'),panelBody=h('div');panelCard.appendChild(panelBody);
function ago(hrs){if(hrs==null)return null;if(hrs<1)return'just now';if(hrs<48)return Math.round(hrs)+' h ago';return Math.round(hrs/24)+' days ago'}
function stat(label,val){return val==null?null:h('div',{cls:'stat'},h('b',{text:String(val)}),h('span',{text:label}))}
function renderPanel(){
  panelBody.textContent='';
  if(!telem||!telem.ok){panelBody.appendChild(h('p',{text:'No data yet.'}));return}
  var t=telem;
  if(t.panelHours!=null)panelBody.appendChild(h('div',{cls:'big'},Math.round(t.panelHours).toLocaleString(),h('small',{text:' panel hours'})));
  var bad=(t.pmicErrors>0)||(t.micomErrors>=5)||t.shortCompPass===false||t.longCompPass===false;
  var msg=bad?'Something reported an error. Copy a compatibility probe if you ask for help.':(t.micomErrors>0?'All clear ('+t.micomErrors+' historical MICOM event'+(t.micomErrors>1?'s':'')+', normal).':'All clear: no panel errors reported.');
  panelBody.appendChild(h('p',{cls:bad?'warn':'',text:msg}));
  var g=h('div',{cls:'grid'});
  [stat('last pixel refresh',ago(t.longCompHoursSince)),stat('pixel refreshes',t.longComps),stat('short compensations',t.shortComps),
   stat('compensation result',t.shortCompPass==null?null:(t.shortCompPass?'pass':'fail')),stat('PMIC errors',t.pmicErrors),stat('MICOM errors',t.micomErrors),
   stat('screensaver runs',t.screensaverCount),stat('SoC temp',t.socTempC==null?null:t.socTempC+' C')].forEach(function(s){if(s)g.appendChild(s)});
  panelBody.appendChild(g);
}

// Game bar and picture
var GAME=[
 {n:'Game Mode',k:'gameMode',m:'SetGameMode',o:[['Off',[0,0],0],['On',[0,1],1],['Auto',[0,2],2]]},
 {n:'HDR10+ Gaming',k:'hdr10PlusGaming',m:'SetHdr10PlusGaming',o:[['Off',[0],0],['Basic',[1],1],['Advanced',[2],2]]},
 {n:'HGiG',k:'hgigMode',m:'SetHgigMode',o:[['Off',[0,0],0],['On',[0,1],1]]},
 {n:'HDMI Black Level',k:'hdmiBlackLevel',m:'SetHdmiBlackLevel',o:[['Normal',[0,1],0],['Low',[1,1],1],['Auto',[2,1],2]]},
 {n:'Peak brightness',k:'peakBrightness',m:'SetPeakBrightness',o:[['Off',[0,0],0],['Medium',[1,0],1],['High',[2,0],2]]},
 {n:'Picture mode',k:'pictureMode',m:'SetPictureMode',o:[['Game',[65547,0],65547],['Movie',[65538,0],65538],['Standard',[65537,0],65537],['Natural',[65542,0],65542]]}
];
var gameCard=card('Game bar and picture'),gameBody=h('div');gameCard.appendChild(gameBody);
var srcRow=h('div',{cls:'row'});
function curSrc(){var s='hdmi4';try{s=localStorage.getItem(SRC)||s}catch(e){}return s}
function renderGame(){
  gameBody.textContent='';
  srcRow.textContent='';
  srcRow.appendChild(h('label',{text:'Read settings from input'}));
  ['hdmi1','hdmi2','hdmi3','hdmi4'].forEach(function(s){
    srcRow.appendChild(h('button',{cls:'chip'+(curSrc()===s?' on':''),text:s.toUpperCase(),onclick:function(){try{localStorage.setItem(SRC,s)}catch(e){}loadStatus()}}));
  });
  gameBody.appendChild(srcRow);
  if(!status||!status.ok){gameBody.appendChild(h('p',{text:'Picture settings are not readable on this TV yet.'}));return}
  GAME.forEach(function(c){
    if(status[c.k]==null)return;
    var row=h('div',{cls:'row'},h('label',{text:c.n}));
    c.o.forEach(function(o){
      row.appendChild(h('button',{cls:'chip wr'+(status[c.k]===o[2]?' on':''),text:o[0],onclick:function(){
        post('/avoc/set',{method:c.m,args:o[1]}).then(function(r){if(r.status===200){toast(c.n+': '+o[0]+(r.j.elapsedMs!=null?' ('+Math.round(r.j.elapsedMs)+' ms)':''));loadStatus()}})
      }}));
    });
    gameBody.appendChild(row);
  });
  setWrites();
}

// Screensaver work mode
var ssCard=card('OLED screensaver'),ssBody=h('div');ssCard.appendChild(ssBody);
function fmt(sec){var m=Math.floor(sec/60),s=sec%60;return m+':'+(s<10?'0':'')+s}
function renderSS(){
  ssBody.textContent='';
  var t=telem||{};
  ssBody.appendChild(h('p',{text:t.screensaverMode==='work'?(t.screensaverWorkRemainingSec>0?'Work mode: '+fmt(t.screensaverWorkRemainingSec)+' left. The normal screensaver comes back by itself.':'Work mode is on.'):'Normal screensaver is active.'}));
  var row=h('div',{cls:'row'});
  [2,20].forEach(function(m){row.appendChild(h('button',{cls:'chip wr',text:'Work '+m+' min',onclick:function(){ss({mode:'work',minutes:m})}}))});
  row.appendChild(h('button',{cls:'chip wr',text:'Back to normal',onclick:function(){ss({mode:'default'})}}));
  ssBody.appendChild(row);
  ssBody.appendChild(h('p',{text:'Pauses the screensaver while you work. It always restores itself when the timer ends, when the TV goes to standby, and when the app stops.'}));
  setWrites();
}
function ss(b){post('/system/screensaver',b).then(function(r){if(r.status===200){toast(b.mode==='work'?'Work mode on':'Normal screensaver');loadTelem()}})}

// Dev mode IP
var devCard=card('Developer mode IP'),devBody=h('div');devCard.appendChild(devBody);
function isValidDevIp(ip){
  if(!ip||ip.length>15)return false;
  var p=ip.split('.');if(p.length!==4)return false;
  var o=[],i,n;
  for(i=0;i<4;i++){if(!/^(0|[1-9]\d{0,2})$/.test(p[i]))return false;n=Number(p[i]);if(n>255)return false;o.push(n)}
  if(o[0]===127)return o[1]===0&&o[2]===0&&o[3]===1;
  return o[0]===10||(o[0]===192&&o[1]===168)||(o[0]===172&&o[1]>=16&&o[1]<=31);
}
function renderDev(){
  var t=telem||{};
  var cur=$('devip-cur'),existing=$('devip');
  if(existing&&cur){
    cur.textContent='Current: '+(t.devIp||'not set');
    setWrites();
    return;
  }
  devBody.textContent='';
  devBody.appendChild(h('p',{id:'devip-cur',text:'Current: '+(t.devIp||'not set')}));
  var inp=h('input',{type:'text',id:'devip',placeholder:'e.g. 192.168.1.20',inputmode:'decimal',autocomplete:'off',autocapitalize:'off'});
  devBody.appendChild(inp);
  var row=h('div',{cls:'row'});
  row.appendChild(h('button',{cls:'primary wr',text:'Set',onclick:function(){setIp(inp.value.trim())}}));
  var prev=null;try{prev=localStorage.getItem(PREV)}catch(e){}
  if(prev)row.appendChild(h('button',{cls:'wr',text:'Restore previous ('+prev+')',onclick:function(){setIp(prev)}}));
  row.appendChild(h('button',{cls:'wr',text:'127.0.0.1',onclick:function(){setIp('127.0.0.1')}}));
  devBody.appendChild(row);
  devBody.appendChild(h('p',{cls:'warn',text:'Takes effect after the TV restarts. The IP must be your PC, or your PC cannot install apps. Only private LAN addresses are accepted.'}));
  setWrites();
}
function setIp(ip){
  if(!isValidDevIp(ip)){toast('Use a private LAN address (10.x, 172.16-31.x, 192.168.x)');return}
  if(!confirm('Set developer IP to '+ip+'? Takes effect after the TV restarts.'))return;
  post('/system/devip',{ip:ip}).then(function(r){if(r.status===200){if(r.j.previousIp&&r.j.previousIp!==ip){try{localStorage.setItem(PREV,r.j.previousIp)}catch(e){}}devBody.textContent='';toast('Saved. Restart the TV to apply.');loadTelem()}});
}

// Smart Hub
var hubCard=card('Smart Hub'),hubBody=h('div');hubCard.appendChild(hubBody);
function download(name,text){
  var a=h('a',{href:URL.createObjectURL(new Blob([text],{type:'application/json'})),download:name});
  document.body.appendChild(a);a.click();document.body.removeChild(a);setTimeout(function(){URL.revokeObjectURL(a.href)},4000);
}
function isStubTile(item){
  if(!item||typeof item!=='object')return false;
  var cid=String(item.component_id||'');
  return cid==='s/livetv@TVPLUS'||cid.indexOf('d/webapp@')===0;
}
function pruneLauncher(raw){
  if(typeof raw!=='string'||!raw)return null;
  var doc;try{doc=JSON.parse(raw)}catch(e){return null}
  var layer=doc&&doc.app_layer;
  if(!layer||!Array.isArray(layer.list))return null;
  var orig=layer.list,kept=[],removed=0,hasHdmi=false,i,it;
  for(i=0;i<orig.length;i++){
    it=orig[i];
    if(isStubTile(it)){removed++;continue}
    kept.push(it);
    if(it&&((it.t==='src')||String(it.id||'').indexOf('HDMI')>=0))hasHdmi=true;
  }
  if(!hasHdmi||!kept.length||!removed)return null;
  var out={};for(var k in doc)out[k]=doc[k];
  out.app_layer={};for(var lk in layer)out.app_layer[lk]=layer[lk];
  out.app_layer.list=kept;out.app_layer.count=kept.length;
  return{json:JSON.stringify(out),before:orig.length,after:kept.length,removed:removed};
}
function renderHub(){
  hubBody.textContent='';
  hubBody.appendChild(h('p',{text:'Prune uninstalled app stubs & TV Plus (keeping HDMI inputs) and hide the home recommendation row. A backup JSON is saved to your phone first; Restore puts everything back in one tap.'}));
  var row=h('div',{cls:'row'});
  row.appendChild(h('button',{cls:'primary wr',text:'Tidy Smart Hub',onclick:tidy}));
  row.appendChild(h('button',{text:'Download backup',onclick:function(){backup().then(function(b){if(b)toast('Backup saved')})}}));
  var f=h('input',{type:'file',accept:'application/json,.json',id:'hubfile',class:'hide'});
  f.addEventListener('change',restore);
  row.appendChild(h('button',{cls:'wr',text:'Restore from JSON',onclick:function(){f.click()}}));
  hubBody.appendChild(row);hubBody.appendChild(f);
  setWrites();
}
function backup(){
  return get('/system/smarthub').then(function(s){
    if(!s||!s.ok){toast('Could not read Smart Hub');return null}
    var b={panelpilotBackup:1,savedAt:new Date().toISOString(),homeRecommendation:s.homeRecommendation,launcherList:s.launcherList};
    download('panelpilot-smarthub-backup-'+b.savedAt.slice(0,10)+'.json',JSON.stringify(b,null,2));
    return b;
  });
}
function tidy(){
  if(hubBusy)return;hubBusy=true;
  backup().then(function(b){
    if(!b){hubBusy=false;return}
    var pr=pruneLauncher(b.launcherList);
    var msg=pr?('Backup downloaded. Remove '+pr.removed+' app/TV Plus stub tiles ('+pr.before+' -> '+pr.after+' tiles, keeping HDMI) and hide recommendations?'):'Backup downloaded. Hide the Smart Hub home recommendation row now?';
    if(!confirm(msg)){hubBusy=false;return}
    var body={homeRecommendation:'false'};
    if(pr)body.launcherList=pr.json;
    post('/system/smarthub',body).then(function(r){hubBusy=false;if(r.status===200)toast(pr?('Tidied ('+pr.before+' -> '+pr.after+' tiles). Use Restore from JSON to undo.'):'Done. Use Restore from JSON to undo.')});
  }).catch(function(){hubBusy=false});
}
function restore(ev){
  var f=ev.target.files&&ev.target.files[0];if(!f)return;
  var rd=new FileReader();
  rd.onload=function(){
    var b;try{b=JSON.parse(rd.result)}catch(e){toast('Not a valid backup file');return}
    if(!b||typeof b!=='object'||Array.isArray(b)){toast('Not a valid backup file');return}
    var body={};
    if(typeof b.homeRecommendation==='string')body.homeRecommendation=b.homeRecommendation;
    if(typeof b.launcherList==='string')body.launcherList=b.launcherList;
    if(!body.homeRecommendation&&!body.launcherList){toast('Backup has nothing to restore');return}
    if(!confirm('Restore Smart Hub from '+f.name+'?'))return;
    post('/system/smarthub',body).then(function(r){if(r.status===200)toast('Smart Hub restored')});
  };
  rd.onerror=function(){toast('Could not read backup file')};
  rd.readAsText(f);ev.target.value='';
}

// Probe
var probeCard=card('Compatibility probe'),probeBody=h('div');probeCard.appendChild(probeBody);
var probeText='';
function renderProbe(){
  probeBody.textContent='';
  probeBody.appendChild(h('p',{text:'Read-only. Shows which features your TV model supports. Contains no IP address, name or serial number.'}));
  var row=h('div',{cls:'row'});
  row.appendChild(h('button',{text:'Run compatibility probe',onclick:runProbe}));
  if(probeText)row.appendChild(h('button',{text:'Copy JSON',onclick:function(){copy(probeText)}}));
  probeBody.appendChild(row);
  if(probeText)probeBody.appendChild(h('pre',{text:probeText}));
}
function runProbe(){get('/probe').then(function(j){probeText=JSON.stringify(j,null,2);renderProbe()}).catch(function(){toast('Probe failed')})}

function setWrites(){
  var els=document.querySelectorAll('.wr'),i;
  for(i=0;i<els.length;i++)els[i].disabled=!tok;
}

// ---------- data ----------
function loadHealth(){return get('/health').then(function(j){health=j;var c=$('conn');c.textContent=j.ok?'connected':'TV bus down';c.className='pill '+(j.ok?'ok':'bad');renderPair()}).catch(function(){var c=$('conn');c.textContent='offline';c.className='pill bad'})}
function loadTelem(){return get('/system/telemetry').then(function(j){telem=j;renderPanel();renderSS();renderDev()}).catch(function(){})}
function loadStatus(){return get('/avoc/status?source='+curSrc()).then(function(j){status=j;renderGame()}).catch(function(){})}
function refresh(){loadHealth();loadTelem();loadStatus()}

renderPair();renderPanel();renderGame();renderSS();renderDev();renderHub();renderProbe();
refresh();
setInterval(function(){if(!document.hidden){loadTelem()}},15000);
document.addEventListener('visibilitychange',function(){if(!document.hidden)refresh()});
})();
