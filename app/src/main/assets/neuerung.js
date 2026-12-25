/* ---- Neue Versionen der App: Neuerung.java sucht sie auf GitHub oder im Projekte-Dashboard und legt sie bereit ----
   Von selbst sucht die App höchstens alle drei Stunden und still: Ohne Verbindung gibt es einfach keinen Hinweis. */
let NEU={},neuV=0,neuLf=false;
const neuK=()=>NEU.neu&&!NEU.neu.spaeter&&!S.pick?`<button class="nk" data-a="neue">${ic('laden')}<span><b>Version ${esc(NEU.neu.v)} ist da</b><small>Antippen zum Aktualisieren</small></span></button>`:'',
neuM=()=>NEU.neu?esc(NEU.neu.v)+' ist da':esc(NEU.v||'');
const neuTu=(was,d={})=>hol('update/'+was,{method:'POST',body:JSON.stringify(d)});
/* Die Karte über den Fotos zeigen oder wegnehmen, ohne eine offene Ansicht zu stören */
function neuSetz(x){const war=neuK();NEU=x;if(war===neuK()||!bereit)return;if(B||ED||suchAuf||S.wahl||S.tab!=='foto')veraltet=true;else zeig(true)}
async function neuHol(){if(S.pick||document.hidden)return;try{if(!NEU.v)neuSetz(await hol('update'));if(neuLf||Date.now()-Math.max(neuV,0)<6e5||Date.now()-NEU.zeit<108e5)return;neuV=Date.now();neuLf=true;try{neuSetz(await neuTu('pruefen'))}finally{neuLf=false}}catch(e){console.warn(e)}}
document.addEventListener('visibilitychange',()=>{if(!document.hidden&&bereit)neuHol()});
/* Steht Immich im selben Tailnet, läuft das Dashboard meist auf demselben Gerät */
const neuRat=()=>{try{const h=new URL(IM.adresse).hostname;return h.endsWith('.ts.net')?`https://${h}:8443`:''}catch(e){return''}};
function neuB(form){const n=NEU.neu;
if(form){blatt(`<h2>Updates vom Dashboard</h2><p class="in">Trag die Adresse des Projekte-Dashboards ein, dann holt die App neue Versionen von dort statt von GitHub. Das Handy muss dafür mit Tailscale verbunden sein.</p><form data-f="neue"><label class="in">Adresse des Dashboards<input type="text" id="nadr" inputmode="url" autocapitalize="off" autocomplete="off" spellcheck="false" placeholder="https://name.tailnet.ts.net:8443" value="${esc(NEU.adresse||neuRat())}" style="margin-top:8px"></label><p class="in" id="nfe" style="color:#FF9F8A" role="alert" hidden></p><div class="in"><button class="pill pri" style="width:100%">Verbinden</button></div></form>${NEU.adresse?`<div class="liste"><button data-a="neuaus" class="rotT">Wieder von GitHub holen</button></div>`:''}`);return}
if(n){const l=n.text.split('\n').map(x=>x.trim()).filter(Boolean);blatt(`<h2>Version ${esc(n.v)} ist da</h2>${l.length?`<ul class="nl">${l.map(x=>`<li>${esc(x)}</li>`).join('')}</ul>`:''}<p class="in">${NEU.darf?'Android fragt noch kurz nach.':'Beim ersten Mal fragt Android, ob die Nacht Galerie Apps installieren darf. Erlaube es, danach geht es von selbst weiter. Sonst tippe nochmals auf «Jetzt aktualisieren».'} Alben, Favoriten und Einstellungen bleiben.</p><div class="in" style="display:grid;gap:8px"><button class="pill pri" data-a="neuja">Jetzt aktualisieren</button><button class="pill" data-a="neunein">Später</button></div>`);return}
blatt(`<h2>App-Version ${esc(NEU.v)}</h2><p class="in" id="nst" role="status">${NEU.zeit?'Das ist die neueste. Geprüft '+zp(NEU.zeit)+'.':'Noch nicht geprüft.'}</p><div class="liste"><button data-a="neupr">${ic('laden')}Jetzt nach Updates suchen</button><button data-a="neuadr">${ic('regler')}Updates vom Dashboard<small>${NEU.adresse?'Ein':'Aus'}</small></button></div>`)}
Object.assign(A,{async neue(){try{neuSetz(await hol('update'))}catch(e){toast(e.message);return}neuB()},neuadr(){neuB(true)},
async neupr(e){e.disabled=true;$('#nst').textContent='Sucht …';try{neuSetz(await neuTu('pruefen'));if($('#nst'))neuB()}catch(x){if($('#nst')){$('#nst').textContent=x.message;e.disabled=false}}},
async neuja(){try{await neuTu('installieren')}catch(x){toast(x.message)}},
async neunein(){zuBl();try{neuSetz(await neuTu('spaeter'))}catch(x){console.warn(x)}},
async neuaus(){zuBl();try{neuSetz(await neuTu('adresse',{adresse:''}));toast('Updates kommen wieder von GitHub')}catch(x){toast(x.message)}}});
document.addEventListener('submit',e=>{if(e.target.dataset.f!=='neue')return;const k=e.target.querySelector('button'),h=$('#nfe'),a=$('#nadr').value.trim();if(!a)return;k.disabled=true;k.textContent='Verbinde …';h.hidden=true;neuTu('adresse',{adresse:a}).then(x=>{neuSetz(x);if(k.isConnected)neuB()}).catch(x=>{h.textContent=x.message;h.hidden=false;k.disabled=false;k.textContent='Verbinden'})});
