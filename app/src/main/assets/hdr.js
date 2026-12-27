/* ---- HDR im Betrachter ----
   Das HDR-Foto zeichnet Android auf einer Fläche unter dieser Seite (window.Hdr, siehe HdrSteuerung.java).
   Die Seite wird an der Stelle durchsichtig und meldet bei jedem Bild, wo das Foto gerade liegt.
   HD.was: da, wlan (Original wartet auf WLAN), laedt oder leer. HD.grob: Vergrössert ist die normale Fassung schärfer. */
let HD=null,hdNr=0;
const hdGeht=()=>!!window.Hdr&&!!STAT.hdr,hdSeite=()=>HD&&HD.box.querySelector(`.s[data-j="${HD.box===B?.box?B.i:-1}"]`),hdDa=()=>!!HD&&HD.an;
const hdBald=f=>requestAnimationFrame(()=>requestAnimationFrame(f));
/* Wird nach jedem Bildwechsel aufgerufen */
function hdStart(erst){const p=B&&B.l[B.i];if(!hdGeht()||!p)return;
if(HD&&HD.p===p&&HD.q===p.q){/* dasselbe Foto, höchstens der Betrachter ist neu */if(HD.box!==B.box){const war=HD.an;hdZu();HD.box=B.box;if(war)hdAn()}hdKnopf();return}
hdAus();if(p.vid||p.hdrN===p.q)return;const h=HD={nr:++hdNr,p,q:p.q,box:B.box,was:'',an:false,letzte:''};
/* Beim schnellen Blättern nicht jedes Foto laden */
setTimeout(()=>{if(HD===h)Hdr.zeige(h.nr,String(p.id),String(p.mime),String(p.g),!!p.raw)},erst?60:180)}
/* Antwort von Android: da, nein (kein HDR im Foto), wlan, grob, fehler oder weg (gerade nicht erreichbar) */
window.hdrMeldung=(nr,was)=>{const h=HD;if(!h||h.nr!==nr)return;if(was==='grob'){h.grob=true;return}if(was==='nein')h.p.hdrN=h.q;h.was=was==='fehler'?'wlan':was;hdKnopf();if(was==='da')hdAn();else if(was==='fehler')toast('Das HDR-Original liess sich nicht laden')};
/* Knopf oben im Foto: Ein Tipp schaltet HDR ein oder aus (gilt wie unter «Allgemein» für alle Fotos) oder lädt es über mobile Daten.
   Die Helligkeit steht in den Details, langes Drücken auf den Knopf öffnet sie direkt. */
function hdKnopf(){const k=HD&&HD.box.querySelector('#hdk');if(!k)return;const w=HD.was,l=w==='laedt',da=w==='da';k.hidden=!l&&!da&&w!=='wlan';k.disabled=l;k.classList.toggle('laedt',l);k.classList.toggle('an',da&&EIN.hdr);k.classList.toggle('aus',da&&!EIN.hdr);
k.setAttribute('aria-label',da?'HDR':l?'HDR lädt':'HDR über mobile Daten laden');if(da)k.setAttribute('aria-pressed',!!EIN.hdr);else k.removeAttribute('aria-pressed')}
A.hdr=()=>{const h=HD;if(h?.was==='wlan'){if(!EIN.hdr){EIN.hdr=true;speichern()}h.was='laedt';hdKnopf();Hdr.laden(h.nr);return}if(h?.was!=='da')return;EIN.hdr=!EIN.hdr;speichern();hdKnopf();if(EIN.hdr)hdAn();else{hdZu();hdNormal()}};
const hdHell=()=>HD?.was==='da'&&EIN.hdr;
A.hell=()=>{blatt(`<h2>Helligkeit bei HDR</h2><div class="liste"><button data-a="hellan" role="switch" aria-checked="${!!EIN.hell}">Feste Helligkeit<i class="sw ${EIN.hell?'an':''}"></i></button></div><p class="in">HDR-Fotos sehen damit immer gleich hell aus.</p>${hellK()}`);/* Der Grund bleibt klar, damit man die Wirkung sieht */$('#ab').style.background='transparent';hellAn()};
A.hellan=()=>{EIN.hell=!EIN.hell;speichern();if(hdDa())Hdr.hell(EIN.hell?EIN.nit:0);A.hell()};
/* Vergrössert ohne HDR: Dann schärft wieder die Seite */
function hdNormal(){if(!Z)return;if(Z.s>1.4)vollAn();scharf()}
/* Darf HDR jetzt zu sehen sein? Beim Wegziehen, im Editor und unter anderen Ansichten nicht. */
const hdOk=()=>HD&&B&&B.box===HD.box&&B.l[B.i]===HD.p&&!ED&&$('#edi').hidden&&!B.box.matches('.zieht,.kehrt')&&!$('#st,#dia,#aw,#col,#kar.hoch')&&!FLUG&&!(HD.grob&&Z);
function hdAn(){const h=HD;if(!h||h.an||!EIN.hdr||h.was!=='da')return;if(!hdOk()){hdWarte();return}h.an=true;h.letzte='';hdLage();Hdr.hell(EIN.hell?EIN.nit:0);Hdr.sichtbar(true);
hdBald(()=>{if(HD!==h||!h.an)return;hdSeite()?.classList.add('hd');document.documentElement.classList.add('hdr');hdTakt()})}
/* Zurück zur normalen Fassung. Die Fläche verschwindet erst, wenn das normale Bild wieder davor steht. */
function hdZu(){if(HD)HD.an=false;document.documentElement.classList.remove('hdr');for(const e of $$('.s.hd'))e.classList.remove('hd');if(window.Hdr)hdBald(()=>{if(!hdDa())Hdr.sichtbar(false)})}
function hdAus(){if(!HD)return;const h=HD;HD=null;clearTimeout(h.t);Hdr.ende(h.nr);hdZu()}
/* Die feste Helligkeit gilt, bis der Betrachter zugeht. Sonst flackert sie beim Blättern. */
function hdEnde(){hdAus();if(window.Hdr)hdBald(()=>{if(!B)Hdr.hell(0)})}
function hdWarte(){const h=HD;clearTimeout(h.t);h.t=setTimeout(()=>{if(HD!==h||h.an)return;if(!B||!h.box.isConnected){hdAus();return}hdAn()},200)}
function hdTakt(){const h=HD;if(!h||!h.an)return;if(!hdOk()){hdZu();hdWarte();if(h.grob)hdNormal();return}hdLage();requestAnimationFrame(hdTakt)}
function hdLage(){const s=hdSeite(),b=HD.box.querySelector('#bahn');if(!s)return;const z=s.querySelector('.zf'),m=z?new DOMMatrix(getComputedStyle(z).transform):null,/* genau messen, clientWidth ist gerundet */x=(m?m.e:0)+s.getBoundingClientRect().left-b.getBoundingClientRect().left,y=m?m.f:0,k=m?m.a:1,t=x.toFixed(2)+' '+y.toFixed(2)+' '+k.toFixed(4);
if(t===HD.letzte)return;HD.letzte=t;Hdr.lage(x,y,k);if(k>1.3&&!HD.gross){HD.gross=true;Hdr.scharf(HD.nr)}}
/* ---- Feste Bildschirmhelligkeit ----
   Sonst hängt der Eindruck eines HDR-Fotos davon ab, wie dunkel das Handy gerade eingestellt ist. Der Regler geht von 80 bis 800 Nits,
   gleiche Wege für gleiche Verhältnisse. 203 Nits ist das Weiss, auf das HDR-Fotos ausgelegt sind. */
const nitV=n=>Math.round(Math.log10(n/80)*100),vNit=v=>{const n=80*10**(v/100);return Math.abs(n/203-1)<.035?203:Math.round(n/5)*5};
const hellK=()=>STAT.hdr&&EIN.hdr&&EIN.hell?`<div class="in"><p class="hlw"><b id="hlt"></b><small>üblich sind 203</small></p><input type="range" id="hln" min="0" max="100" value="${nitV(EIN.nit)}" aria-label="Helligkeit bei HDR-Fotos"></div>`:'';
/* Beim Schieben zeigt der Bildschirm die Helligkeit, ausserhalb des Betrachters nur kurz */
let hellU;function hellAn(){const e=$('#hln');if(!e)return;const t=()=>{const n=EIN.nit+' Nits';$('#hlt').textContent=n;e.setAttribute('aria-valuetext',n)};fuell(e);t();e.oninput=()=>{EIN.nit=vNit(+e.value);t();speichern();if(!window.Hdr)return;Hdr.hell(EIN.nit);clearTimeout(hellU);hellU=setTimeout(()=>{if(!B)Hdr.hell(0)},1500)}}
