/* ---- Was Immich in Bildern erkennt, Einzelbild aus einem Video, Diashow und HDR ---- */
/* KOEN: was der Server kann. Ist etwas dort ausgeschaltet, bietet die App es nicht an. */
let KOEN={},KOENZ='';
async function koenHol(){if(!IM.da){KOEN={};KOENZ='';return}if(KOENZ===IM.adresse)return;try{KOEN=await hol('immich/koennen');KOENZ=IM.adresse}catch(e){console.warn(e)}}
/* Nach dem Start und nach jedem Abgleich nachholen, was nicht zur Hauptliste gehört */
async function nachStart(){if(!IM.da)return;await fremdHol(false);await stHol(false)}
async function nachAbgl(){if(!IM.da)return;await koenHol();await stHol(true);await fremdHol(true);offHol()}
const neuL=()=>{const s=Date.now()/1000-30*86400;return alle().filter(p=>p.neu>s).sort((a,b)=>b.neu-a.neu||nachZeit(a,b)).slice(0,500)};

/* ---- Liste von Treffern als eigene Seite. Zurück führt genau dorthin, wo sie herkam. ---- */
let LI=null;
function zeigListe(t,l,hin){const v=suchAuf?$('.deck'):$('#haupt .view');LI={t,l,hin,ret:{tab:S.tab,alb:S.alb,li:LI&&S.alb==='liste'?LI:null,y:v?.scrollTop||0,such:suchAuf,b:B?{v:B.v,p:B.l[B.i]}:null}};if(KA.an&&!KA.tab)karZu();B=null;zoomLeer();$('#ebene').innerHTML='';suchAuf=false;S.wahl=null;S.tab='album';S.alb='liste';RICHT=1;zeig()}
const liV=()=>{liste=LI.l.filter(p=>!p.weg);return`<header class="kopf">${knopf('albzu','zur','Zurück')}<h1 class="kl2">${esc(LI.t)}</h1><div>${kopfK(true)}</div></header>${LI.hin?`<p class="hin">${esc(LI.hin)}</p>`:''}${liste.length?gitter(liste,sp()):'<p class="leer">Nichts gefunden.</p>'}`};
function liZu(){const r=LI.ret;LI=r.li;S.wahl=null;S.tab=r.tab;S.alb=r.alb;RICHT=-1;zeig();const v=$('#haupt .view');if(r.such)suche(true);else{v.scrollTop=r.y;beob(v)}if(r.b){const l=r.b.v.filter(p=>!p.weg),i=l.indexOf(r.b.p);if(l.length)betr(l,Math.max(0,i))}}

/* ---- Knöpfe in den Details ---- */
const bildK=p=>IM.da&&imK(p)&&!FREMD()?`${KOEN.bild?`<button data-a="aehn">${ic('stapel')}Ähnliche Bilder</button>`:''}${KOEN.text&&!p.vid?`<button data-a="btext">${ic('text')}Text im Bild</button>`:''}`:'';
Object.assign(A,{
async aehn(){const p=B.l[B.i];zuBl();toast('Sucht ähnliche Bilder …',0,0,1);try{const n=ALBX.size,l=(await hol('immich/aehnlich?id='+imK(p))).map(albP).filter(q=>q!==p&&!q.weg);$('#toast').hidden=true;if(ALBX.size!==n)metaAn();if(!B||B.l[B.i]!==p)return;if(!l.length){toast('Immich findet keine ähnlichen Bilder');return}zeigListe('Ähnliche Bilder',l,'Die ähnlichsten zuerst')}catch(e){toast(e.message)}},
async btext(){const p=B.l[B.i];try{const t=zeilenT(await hol('immich/text?id='+imK(p)));if(!B||B.l[B.i]!==p)return;if(!t){toast('Immich hat in diesem Bild keinen Text erkannt');return}
blatt(`<h2>Text im Bild</h2><p class="in txt">${esc(t)}</p><div class="in"><button class="pill pri" id="tk" style="width:100%">Alles kopieren</button></div><p class="in">Zum Kopieren einzelner Stellen lang auf ein Wort drücken.</p>`);$('#tk').onclick=async e=>{e.stopPropagation();try{await hol('kopieren',{method:'POST',body:JSON.stringify({text:t})});zuBl();toast('Text kopiert')}catch(x){toast(x.message)}}}catch(e){toast(e.message)}},
/* Genau das Bild, das gerade zu sehen ist, samt Farben */
async vbild(){const p=B.l[B.i],v=B.box.querySelector(`.s[data-j="${B.i}"] video`);if(!v||v.dataset.s)return;v.pause();if(v.readyState<2||v.seeking)await Promise.race([new Promise(r=>{for(const x of['loadeddata','seeked'])v.addEventListener(x,r,{once:true})}),warte(4000)]);if(v.readyState<2||!v.videoWidth){toast('Das Video ist noch nicht geladen');return}
v.dataset.s=1;const t=v.currentTime,c=document.createElement('canvas');c.width=v.videoWidth;c.height=v.videoHeight;const g=c.getContext('2d');g.filter=v.style.filter||'none';g.drawImage(v,0,0);anim(v,[{opacity:.2},{opacity:1}],260);
try{const b=await new Promise(r=>c.toBlob(r,'image/jpeg',.95)),im=p.srv&&!p.frd,zeit=+p.d+Math.round(t*1000),name=p.name.replace(/\.[^.]+$/,'')+'_'+dau(t).replace(/:/g,'-')+(im?'_'+Date.now().toString(36):'')+'.jpg',u=new URLSearchParams({name,zeit});if(hatOrt(p))u.set('ort',p.lat+','+p.lon);const a=await hol((im?'immich/sichern?':'sichern?')+u,{method:'POST',body:b});let n;
if(im){n=eintrag([a.id,0,name,zeit,c.width,c.height,0,a.gr,'Immich','image/jpeg',0,0,0,'']);P.push(n);PM.set(n.id,n);cAlle=null;setTimeout(()=>abgleich(true),4000)}else{listeAlt='';await laden();n=PM.get(a.id)}veraltet=true;toast(im?'Als Foto auf Immich gesichert':'Als Foto gesichert',n&&!FREMD()?'Ansehen':'',()=>{if(B&&n)frisch(n,p)})}catch(e){console.warn(e);toast('Das Foto konnte nicht gesichert werden')}finally{delete v.dataset.s}}});
/* Erkannte Textstücke in Lesereihenfolge: was auf gleicher Höhe steht, gehört in eine Zeile */
function zeilenT(l){const z=[];for(const[t,x,o,u]of[...l].sort((a,b)=>a[2]+a[3]-b[2]-b[3])){const m=(o+u)/2,r=z.at(-1);if(r&&m<r.u&&m>r.o)r.l.push([x,t]);else z.push({o,u,l:[[x,t]]})}return z.map(r=>r.l.sort((a,b)=>a[0]-b[0]).map(x=>x[1]).join(' ')).join('\n')}

/* ---- Diashow: alle Bilder und Videos einer Seite, eins nach dem anderen ---- */
const kopfK=dia=>liste.length?(dia&&!S.wahl&&!S.pick?knopf('diaan','dia','Diashow'):'')+waehl():'';
let DIA=null;
function diaAuf(l,i=0){if(!l.length)return;clearInterval(sto);tu('wach');DIA={v:l,l:[...l],i,dt:DIA?.dt||5,mix:false,halt:false,t:0};$('#ebene').innerHTML=`<div id="dia" role="dialog" aria-label="Diashow"><button class="df" data-a="diat" aria-label="Bedienung zeigen"></button><div class="dk"><div class="chips"><button data-a="diamix">Gemischt</button>${[3,5,10].map(s=>`<button data-a="diadt" data-k="${s}">${s} s</button>`).join('')}</div>${knopf('diaz','zur','Voriges')}${knopf('diap','pause','Pause')}${knopf('diav','vor','Nächstes')}</div>${knopf('diazu','x','Diashow beenden')}</div>`;suchAuf=false;anim($('#dia'),[{opacity:0},{opacity:1}],300,'ease-out');diaKn();diaBild();diaRuhe()}
function diaKn(){const d=$('#dia');if(!d)return;d.querySelector('[data-a=diamix]').classList.toggle('an',DIA.mix);for(const k of d.querySelectorAll('[data-a=diadt]'))k.classList.toggle('an',+k.dataset.k===DIA.dt);const k=d.querySelector('[data-a=diap]');k.innerHTML=ic(DIA.halt?'play':'pause');k.setAttribute('aria-label',DIA.halt?'Weiter':'Pause')}
const diaRuhe=()=>{clearTimeout(DIA.kt);$('#dia').classList.remove('ruhe');DIA.kt=setTimeout(()=>{if(DIA&&!DIA.halt)$('#dia')?.classList.add('ruhe')},2600)};
/* Weiter geht es erst, wenn das Bild da ist und seine Zeit hatte. Ein Video läuft bis zu seinem Ende. */
function diaBild(){const d=$('#dia'),D=DIA;if(!d||!D)return;const p=D.l[D.i],alt=d.querySelector('.ds:not(.alt)'),s=document.createElement('div'),nr=D.nr=(D.nr||0)+1,da=()=>DIA===D&&D.nr===nr;clearTimeout(D.w);D.bereit=false;s.className='ds';s.innerHTML=`<img class="dh" alt="" src="${p.src}">${p.vid?`<video src="${p.vid}" poster="${p.src}" muted playsinline ${fil(p)}></video>`:`<img alt="" src="${p.gross}">`}`;d.prepend(s);
const m=s.lastChild,zeigen=()=>{if(!da()||D.bereit)return;D.bereit=true;if(alt){alt.classList.add('alt');s.before(alt);anim(s,[{opacity:0},{opacity:1}],700,'ease-in-out').then(()=>{vidStill(alt);alt.remove()})}diaZeit()};
if(p.vid){m.currentTime=p.von||0;m.onloadeddata=()=>{zeigen();if(!D.halt)m.play().catch(()=>{})};m.ontimeupdate=()=>{if(p.bis&&m.currentTime>=p.bis&&da()){m.pause();diaGeh(1)}};m.onended=()=>{if(da())diaGeh(1)}}else{m.onload=zeigen;const n=D.l[(D.i+1)%D.l.length];if(!n.vid)new Image().src=n.gross}
m.onerror=()=>{if(da()&&!D.bereit)D.w=setTimeout(()=>{if(da())D.f=(D.f||0)+1,D.f>D.l.length?diaZu():diaGeh(1)},900)}}
function diaZeit(){const D=DIA,nr=D.nr;clearTimeout(D.w);if(D.halt||!D.bereit||D.l[D.i].vid)return;D.f=0;D.w=setTimeout(()=>{if(DIA!==D||D.nr!==nr)return;if(document.hidden)diaZeit();else diaGeh(1)},D.dt*1000)}
function diaGeh(n){if(DIA.l.length===1&&!DIA.l[0].vid)return;DIA.i=(DIA.i+n+DIA.l.length)%DIA.l.length;diaBild()}
/* Ein Video, das beim Entfernen noch läuft, kann den Bildschirm wach halten */
const vidStill=e=>{for(const v of e?.querySelectorAll('video')||[]){v.onended=v.ontimeupdate=v.onerror=v.onloadeddata=null;v.pause();v.removeAttribute('src');v.load()}};
function diaZu(){vidStill($('#dia'));clearTimeout(DIA.w);clearTimeout(DIA.kt);tu('schlaf');geist($('#dia'),[{opacity:1},{opacity:0}],220);$('#ebene').innerHTML='';const dt=DIA.dt;DIA={dt}}
Object.assign(A,{diaan(){if($('#blatt .sheet'))zuBl();diaAuf(liste)},diazu:diaZu,diat(){if($('#dia').classList.contains('ruhe'))diaRuhe();else if(!DIA.halt)$('#dia').classList.add('ruhe')},diav(){diaGeh(1);diaRuhe()},diaz(){diaGeh(-1);diaRuhe()},
diap(){DIA.halt=!DIA.halt;const v=$('#dia .ds:not(.alt) video');if(v)DIA.halt?v.pause():v.play().catch(()=>{});diaKn();diaZeit();diaRuhe()},diadt(e){DIA.dt=+e.dataset.k;diaKn();diaZeit();diaRuhe()},
diamix(){const D=DIA,p=D.l[D.i];D.mix=!D.mix;D.l=[...D.v];if(D.mix){for(let i=D.l.length-1;i>0;i--){const j=Math.floor(Math.random()*(i+1));[D.l[i],D.l[j]]=[D.l[j],D.l[i]]}}D.i=D.l.indexOf(p);diaKn();diaRuhe()}});

/* ---- HDR in voller Helligkeit ----
   Die Webansicht zeigt HDR-Fotos nur in normaler Helligkeit. Steht ein Foto still, legt die App es darum selbst hinter die
   durchsichtig gemachte Seite. Bei der ersten Bewegung ist wieder das normale Bild da. */
let hdrT,hdrAn=false,hdrNr=0;
function hdrAus(){clearTimeout(hdrT);hdrNr++;if(!hdrAn)return;hdrAn=false;$('#app').classList.remove('hdr');document.documentElement.classList.remove('hdr');hol('hdr',{method:'POST'}).catch(()=>{})}
function hdrBald(){clearTimeout(hdrT);if(!STAT.hdr||!EIN.hdr)return;hdrT=setTimeout(async()=>{const p=B&&B.l[B.i],nr=++hdrNr,still=()=>nr===hdrNr&&B&&B.l[B.i]===p&&!Z&&!ED&&!$('#blatt .sheet');if(hdrAn||!p||p.vid||p.raw||p.hdrN||!/jpe?g|hei[cf]|avif/.test(p.mime)||!still())return;
try{const x=await hol('hdr/'+p.id+p.q,{method:'POST'});if(!x.ok){p.hdrN=true;return}if(!still()){if(!hdrAn)hol('hdr',{method:'POST'}).catch(()=>{});return}hdrAn=true;$('#app').classList.add('hdr');document.documentElement.classList.add('hdr')}catch(e){p.hdrN=true;console.warn(e)}},450)}
