/* ---- Rechenkern und HDR im Bildeditor ----
   Der Rechenkern (kern/…, Rust) entwickelt RAW und liest die Gainmap von HDR-Fotos. Fehlt er, rechnet rawdecoder.js.
   Quelle Q: {o Eintrag, i Bild, gm Gainmap {c Fläche, g Angaben, fest}, R Sensordaten von rawdecoder.js, h Kennung im Kern,
   kante der Vorschau, auto Vorschlag, neutral Bild ohne Bearbeitung, kein = Kern kann diese Datei nicht, lauf = Anfrage unterwegs} */
const FEIN=3000,GROB=1000;let KST=null;
const kernDa=()=>KST||(KST=hol('kern/stand').then(x=>!!x.da).catch(()=>{KST=null;return false}));
const kernF=async(was,q)=>{const r=await fetch('kern/'+was,{method:'POST',body:JSON.stringify(q)});if(!r.ok)throw Object.assign(Error(await r.text()),{code:r.status});return r};
const kernAuf=async(q,voll)=>(await kernF('oeffne',{id:String(q.o.id),voll:!!voll})).json(),kernZu=h=>kernF('schliesse',{h}).catch(()=>{});
/* Was die Entwicklung schon gerechnet hat, überspringt farbe(). i.drin steht am entwickelten Bild. */
const DRINK=new Set(['ex','hi','sh','ct','bp','wa','ti','sa','vi','sf','gl','hm']),DRINR=new Set(['ex','hi','sh','ct','wa','ti']);
const rest=(e,i)=>{const D=i?.drin;if(!D)return e;return{...e,a:Object.fromEntries(Object.entries(e.a).filter(([k])=>!D.has(k))),hm:D.has('hm')?null:e.hm}};
/* Regler des Editors in Regler des Kerns: 100 bei der Belichtung sind 4 Blenden */
const reglerK=e=>{const a=e.a,v=k=>a[k]||0,hd=a.hd??100;return{belichtung:v('ex')/25,lichter:v('hi'),schatten:v('sh'),kontrast:v('ct'),schwarz:-v('bp'),temperatur:v('wa'),toenung:v('ti'),saettigung:v('sa'),lebendigkeit:v('vi'),schaerfe:25+.75*v('sf'),entrauschen:v('gl'),hdr:hd>0,hdrStaerke:hd,...(hmLeer(e.hm)?{}:{farben:e.hm})}},reglerT=e=>JSON.stringify(reglerK(e));
/* Paket des Kerns lesen. Beide Bilder bekommen die Masse des ganzen Fotos, danach richtet sich die Geometrie. */
function ausPaket(b,nat,mitGain,roh){const n=new DataView(b).getUint32(4,true),k=JSON.parse(new TextDecoder().decode(new Uint8Array(b,8,n))),a=8+n,fl=(o,w,h,weich)=>{const c=cv(w,h,weich);c.getContext('2d').putImageData(new ImageData(new Uint8ClampedArray(b,o,w*h*4),w,h),0,0);[c.naturalWidth,c.naturalHeight]=nat||k.ganz;return c};
/* roh: nur die Bytes, bildF() macht bei Bedarf eine Fläche daraus */
return{i:!k.w?null:roh?{bytes:new Uint8ClampedArray(b,a,k.w*k.h*4),width:k.w,height:k.h,naturalWidth:(nat||k.ganz)[0],naturalHeight:(nat||k.ganz)[1]}:fl(a,k.w,k.h),gm:mitGain&&k.gain?{c:fl(a+k.w*k.h*4,k.gw,k.gh,k.gw*k.gh>1e6),g:k.gain}:null}}
const bildF=E=>{const r=E.i;if(!r.bytes)return;const c=cv(r.width,r.height);c.getContext('2d').putImageData(new ImageData(r.bytes,r.width,r.height),0,0);c.naturalWidth=r.naturalWidth;c.naturalHeight=r.naturalHeight;c.drin=r.drin;E.i=c};
const kernBild=async(h,e,kante,mitGain,feld)=>{const x=ausPaket(await(await kernF('rechne',{h,regler:reglerK(e),kante,...(feld?{ausschnitt:feld}:{})})).arrayBuffer(),e.n,mitGain,kante===GROB);x.i.drin=DRINK;if(x.gm)x.gm.fest=true;return x};
/* Vorschau entwickeln. null: von etwas Neuerem überholt */
async function entwK(q,e,kante,mitGain,feld){for(let n=0;;n++)try{return await kernBild(q.h,e,kante,mitGain,feld)}catch(x){if(x.code===409)return null;if(x.code!==410||n)throw x;/* ein anderes Fenster der App hat die Aufnahme geschlossen */q.h=(await kernAuf(q)).h;if(q.zu){aufnahmeZu(q);return null}}}
/* Fürs Sichern in voller Auflösung öffnen, rechnen und gleich wieder schliessen */
async function entwV(q,e){const{h}=await kernAuf(q,true);try{if(q.zu)throw Error('zu');return await kernBild(h,e,GL.max,true)}finally{kernZu(h)}}
/* RAW mit rawdecoder.js entwickeln: alte Bearbeitungen mit e.raw, neue als Ersatz für den Kern */
function entwR(R,e,voll){if(!e.v)return entw(R,e.raw||{},voll);const v=k=>e.a[k]||0,i=entw(R,{ev:v('ex'),hl:v('hi')/.8,sh:v('sh'),ko:v('ct'),te:v('wa')/1.2,ti:v('ti')/1.7},voll);if(!i)return i;if(e.n)[i.naturalWidth,i.naturalHeight]=e.n;i.drin=DRINR;return i}
const neutralE=e=>({...kop(LEER),v:e.v,n:e.n}),kleinC=(i,K,weich)=>{const m=Math.min(1,K/Math.max(i.width,i.height)),c=cv(i.width*m,i.height*m,weich);c.getContext('2d').drawImage(i,0,0,c.width,c.height);c.naturalWidth=i.naturalWidth;c.naturalHeight=i.naturalHeight;return c};
/* Beim Kern öffnen. false: Er fehlt oder kennt die Datei nicht. nur: noch nichts entwickeln */
async function quelleK(q,e,nur){if(!await kernDa()){q.kein=true;return false}let a;try{a=await kernAuf(q)}catch(x){if(![422,503,507].includes(x.code))throw x;q.kein=true;return false}
q.h=a.h;q.auto=a.auto;q.kante=a.kante;if(q.zu){aufnahmeZu(q);return true}e.n||=[a.w,a.h_];{const g=Math.max(a.w,a.h_),m=Math.min(1,kante()/g);q.o.rawi=`${q.o.name.split('.').pop().toUpperCase()}, ${a.w} × ${a.h_}`+(m<1?`, gesichert mit ${Math.round(a.w*m)} × ${Math.round(a.h_*m)}`:'')}if(nur)return true;
const x=await entwK(q,e,FEIN,true);if(!x)throw Error('überholt');Object.assign(q,x);q.da=reglerT(e);q.fein=true;const n=neutralE(e);q.neutral=reglerT(n)===q.da?kleinC(q.i,1400):(await entwK(q,n,1400))?.i;return true}
/* Aufnahme im Kern schliessen. Läuft gerade noch ein Öffnen, schliesst es danach selbst. */
function aufnahmeZu(q){if(!q)return;q.zu=true;if(q.h)kernZu(q.h);q.h=0}

/* ---- Beim Bearbeiten neu entwickeln ----
   Höchstens eine Anfrage ist unterwegs, danach zählt nur die neueste. Beim Ziehen klein, in Ruhe gross. */
function entwNeu(E){const q=E.Q,e=E.e;if(e.v&&!q.kein){entwN(E);return}if(!E.R)return;(E.alt||=[]).push(E.i);E.i=entwR(E.R,e,false);q.da='';gmWeg(E)}
const gmWeg=E=>{leerC(E.gm?.c);E.gm=null};
function entwN(E){const q=E.Q;if(E.busy||q.zu)return;if(q.lauf){q.noch=true;return}q.lauf=(async()=>{/* erst nach dem Zuweisen von q.lauf weitermachen */await 0;try{do{q.noch=false;const e=E.e;if(!e.v)break;
if(!q.h){/* Alte Bearbeitung zurückgesetzt: ab jetzt entwickelt der Kern */if(!await quelleK(q,e,true)){neu(4);break}if(ED!==E)break;E.alt=[...(E.alt||[]),E.neutral];E.neutral=null}
const fein=!E.rad?.zieht(),t=reglerT(e);if(q.da===t&&(q.fein||!fein))continue;const x=await entwK(q,e,fein?FEIN:GROB,fein);if(!x)continue;if(ED!==E||!E.e.v){leerC(x.i);leerC(x.gm?.c);continue}
(E.alt||=[]).push(E.i);E.i=x.i;q.da=t;q.fein=fein;if(fein){gmWeg(E);E.gm=x.gm;if(!E.neutral&&t===reglerT(neutralE(e)))E.neutral=kleinC(x.i,1400)}if(fein&&E.t==='fi')pan();neu(3)}while(q.noch&&ED===E&&!E.busy)}
catch(x){console.warn(x);if(x.code!==409&&ED===E)toast('Das Foto konnte nicht entwickelt werden')}finally{q.lauf=null;if(ED===E)hlBald(E)}})()}
/* Nach dem Verstellen von k: Rechnet das die Entwicklung, muss sie neu laufen */
const aend=(E,k)=>{if(E.Q.h&&E.e.v&&(DRINK.has(k)||k==='hd'))entwN(E);else neu(k==='hd'?1:E.i.drin?.has(k)?4:2)};
const hatHdr=E=>!!(E.gm||E.Q.h&&E.e.v);

/* ---- Automatik ---- */
function autoF(q,e,b){if(q.h&&e.v){const r=q.auto;return{ex:Math.round(r.belichtung*25),hi:Math.round(r.lichter),sh:Math.round(r.schatten),ct:Math.round(r.kontrast),bp:Math.round(-r.schwarz)||0}}
if(!q.R||!e.v)return autoW(probe(e,b));const i=entwR(q.R,neutralE(e),false),w=autoW(probe(e,i));leerC(i);/* Der Ersatz rechnet mit 4 statt 1,8 Blenden */w.ex=Math.round(w.ex*.45);return w}

/* ---- Graupunkt: Wärme und Tönung so setzen, dass die Stelle u, v grau wird ---- */
const mittelF=(c,x,y,n)=>{const d=c.getContext('2d').getImageData(Math.max(0,Math.min(c.width-n,Math.round(x-n/2))),Math.max(0,Math.min(c.height-n,Math.round(y-n/2))),n,n).data,m=[0,0,0];for(let i=0;i<d.length;i++)if(i%4<3)m[i%4]+=d[i]/n/n/255;return m},grenz=v=>Math.round(Math.max(-100,Math.min(100,v)))||0;
async function grauP(E,u,v){const e=E.e,q=E.Q;let w;if(q.h&&e.v){await q.lauf;if(ED!==E||E.busy)return;const[x,y]=ortP(E,u,v),f=4/1200,a={...e.a,sa:0,vi:0,hd:0},feld=[Math.max(0,x-f),Math.max(0,y-f),Math.min(1,x+f),Math.min(1,y+f)];
/* Kurve und Kamerafarben kommen erst nach dem Weissabgleich, darum in einigen Schritten annähern */
q.lauf=(async()=>{let wa=a.wa||0,ti=a.ti||0;for(let n=0;n<6;n++){const k=await entwK(q,{...e,a:{...a,wa,ti},hm:null},1200,false,feld);if(!k||ED!==E)return null;const[r,g,b]=mittelF(k.i,k.i.width/2,k.i.height/2,Math.min(k.i.width,k.i.height)).map(v=>Math.max(1e-4,v)**2.2);leerC(k.i);const dr=Math.log2(g/r),db=Math.log2(g/b),t=(dr-db)/1.25;if(Math.abs(dr)+Math.abs(db)<.02)break;wa=Math.max(-100,Math.min(100,wa+t*75));ti=Math.max(-100,Math.min(100,ti+(dr-.55*t)/.35*75))}return[wa,ti]})();try{w=await q.lauf}catch(x){console.warn(x)}finally{q.lauf=null}if(!w||ED!==E)return}
else if(E.R&&e.v){const s=E.R.small,[x0,y0]=rohP(u,v),cx=Math.round(x0*s.w),cy=Math.round(y0*s.h),m=[0,0,0];for(let j=-3;j<4;j++)for(let k=-3;k<4;k++){const a=(Math.max(0,Math.min(s.h-1,cy+j))*s.w+Math.max(0,Math.min(s.w-1,cx+k)))*3;for(let c=0;c<3;c++)m[c]+=Math.max(1,s.d[a+c]-256)}const[r,g,b]=m.map((x,c)=>x*E.R.wb[c]),T=Math.log2(b/r)/1.5;w=[T*120,Math.log2(g/(r*2**(.75*T)))/.6*170]}
else sauber(E,()=>{/* Gerechnet wird mit dem Bild, wie es vor Wärme und Tönung aussieht */const f=farbe(E.roh,{...LEER,a:Object.fromEntries(['bp','wp','ex','sh','hi','ct'].map(k=>[k,e.a[k]||0]))}),[r,g,b]=mittelF(f,u*f.width,v*f.height,7),A=.2*r-.02*g,B=.06*r+.13*g,C=-.22*b-.02*g,D=.06*b+.13*g,d=A*D-B*C;E.roh=null;w=Math.abs(d)<1e-6?[0,0]:[((g-r)*D-B*(g-b))/d*100,(A*(g-b)-C*(g-r))/d*100]});
E.e.a.wa=grenz(w[0]);E.e.a.ti=grenz(w[1]);E.pip=false;E.reg=E.regs.fb='wa';pan();neu(4);merk()}

/* ---- Gainmap ----
   Sie sagt, wie viel heller als Weiss jede Stelle leuchtet. Darauf wirken nur Geometrie und Retusche. Übermaltes und Verpixeltes
   bekommt «kein Gewinn», mit reichlich Rand, sonst liesse sich dort noch erkennen, was verdeckt ist. Retuschiertes wird mit demselben Rand wie im
   Bild von nebenan gefüllt, sonst bliebe im hellen Himmel ein dunkler Fleck. */
const hatGain=async b=>{const t=new TextDecoder('latin1').decode(await b.arrayBuffer());return/hdrgm|iso:ts:21496|tmap/.test(t)};
async function gainL(q,b){if(!/jpe?g|hei|avif/.test(q.o.mime)||!await kernDa())return null;/* Von Immich lädt der Kern das Original nochmals, darum zuerst nachsehen. b.hdr: Die App hat das Zusatzbild schon entfernt */if(b&&!b.hdr&&!await hatGain(b))return null;
try{const r=await fetch('kern/gain/'+q.o.id);if(r.status===404||r.status===503)return null;if(!r.ok)throw Error(await r.text());return ausPaket(await r.arrayBuffer(),null,true).gm}catch(x){console.warn(x);q.ohneHdr=true;return null}}
const istGrau=e=>(e.a.sa||0)<=-100||e.fi>0&&FIL[e.fi]?.[1]===0&&e.fs>=100;
/* Gainmap zum Ausschnitt c eines Bilds mit W × H Punkten: {c Fläche, g Angaben} oder null */
function gainZu({e,i,gm},c,W,H){const hd=gm?.fest?1:(e.a.hd??100)/100;if(!gm||!hd)return null;let g=gm.g;if(hd<1)g={...g,min:g.min.map(v=>v*hd),max:g.max.map(v=>v*hd)};
const nw=i.naturalWidth,nh=i.naturalHeight,[fw]=mass(e,i),d=gm.c.width/nw,k=Math.min(.5,c.w*fw*d/W),leerW=[0,1,2].map(n=>{const a=g.min[n],b=g.max[n];return b>a?Math.round(Math.max(0,Math.min(1,-a/(b-a)))**g.gamma[n]*255):0}),leer=`rgb(${leerW.join()})`,o=cv(W*k,H*k),x=o.getContext('2d'),dicht=Math.min(d,o.width/(c.w*fw)),rand=3/dicht,breit=b=>b*1.15+2*rand;
/* weg: Strich mit Rand ganz auf «kein Gewinn», aussen herum weich auslaufend */
const weg=(x,s,m)=>{const b=breit(s.b);x.strokeStyle=leer;x.filter=`blur(${Math.max(1,rand*m*.7).toFixed(1)}px)`;linie(x,{p:s.p,b:b+2*rand});x.filter='none';linie(x,{p:s.p,b})};
/* Fläche unter einem Text, samt Rand */const textF=(x,s)=>{x.font=`700 ${s.g}px Inter,sans-serif`;const t=Math.hypot(s.m[0],s.m[1])||1;return[x.measureText(s.t).width+2*rand/t+s.g*.3,s.g*1.5+2*rand/t]};
let q=gm.c;[q.naturalWidth,q.naturalHeight]=[nw,nh];const zw=[],nat=n=>{[n.naturalWidth,n.naturalHeight]=[nw,nh];zw.push(n);return n};
if(e.re?.length){const n=nat(cv(q.width,q.height)),y=n.getContext('2d');y.drawImage(q,0,0);
/* Verdecktes darf auch nicht als Quelle an eine andere Stelle geraten. Gemaltes liegt im entzerrten Bild, Punkte und Breite darum umrechnen */let K=null;if(e.m.length){K=nat(cv(n.width,n.height));const x=K.getContext('2d'),f=(a,b)=>entzerr(e,i,a,b);x.scale(n.width/nw,n.height/nh);x.fillStyle=x.strokeStyle='#fff';
for(const s of e.m)if(s.k==='text'){const[w,h]=textF(x,s),T=new DOMMatrix(s.m);x.beginPath();for(const[a,b]of[[-w,-h],[w,-h],[w,h],[-w,h]]){const q=new DOMPoint(a/2,b/2).matrixTransform(T);x.lineTo(...f(q.x,q.y))}x.fill()}
else{let m=1;const p=s.p.map(([a,b])=>{const o=f(a,b);for(const[u,v]of[[1,0],[0,1],[-1,0],[0,-1]]){const z=f(a+u*s.b/2,b+v*s.b/2);m=Math.max(m,Math.hypot(z[0]-o[0],z[1]-o[1])/(s.b/2))}return o});linie(x,{p,b:breit(s.b*m)})}}
for(const s of e.re)heilenG(n,s,n.width/nw,breit(2*s.r),K,leerW);q=n}
const[a,b]=pAB(e);if(a||b)q=nat(schritt('w',FSW,[q],(g,U)=>g.uniform2f(U('ab'),a,b)));
/* von der Lage im Bild ausgehen, sonst verschiebt das Runden der Masse die Gainmap zum Rand hin */const M=new DOMMatrix().scale(o.width/W,o.height/H).multiply(mat(e,q,W,c));x.fillStyle=leer;x.fillRect(0,0,o.width,o.height);x.imageSmoothingQuality='high';x.setTransform(M);x.drawImage(q,0,0,nw,nh);zw.forEach(leerC);const ms=Math.hypot(M.a,M.b);
for(const s of e.m)if(s.k==='text'){x.setTransform(M.multiply(new DOMMatrix(s.m)));const[w,h]=textF(x,s);x.fillRect(-w/2,-h/2,w,h);x.setTransform(M)}else weg(x,s,ms);x.setTransform(1,0,0,1,0,0);
if(istGrau(e)){/* Schwarzweiss soll auch im Hellen keine Farbe haben */const D=x.getImageData(0,0,o.width,o.height),p=D.data,mi=Math.min(...g.min),ma=Math.max(...g.max),L=[.2126,.7152,.0722],T=[0,1,2].map(n=>Float32Array.from({length:256},(_,v)=>L[n]*(g.min[n]+(g.max[n]-g.min[n])*(v/255)**(1/g.gamma[n]))));for(let n=0;n<p.length;n+=4)p[n]=p[n+1]=p[n+2]=ma>mi?Math.round((T[0][p[n]]+T[1][p[n+1]]+T[2][p[n+2]]-mi)/(ma-mi)*255):0;x.putImageData(D,0,0);const f=v=>[v,v,v];g={...g,min:f(mi),max:f(ma),gamma:f(1),versatzSdr:f(g.versatzSdr[1]),versatzHdr:f(g.versatzHdr[1])}}
return{c:o,g}}

/* ---- HDR beim Bearbeiten ----
   Steht alles still, zeichnet Android das Bild mit seinem HDR unter der Seite, und die Seite wird dort durchsichtig. Beim Ziehen ist
   das normale Bild zu sehen. hlStopp: gleich geht es weiter, der Bildschirm bleibt im HDR-Modus. hlAus: HDR ist vorbei. */
let hlNr=0,hlT,hlWar=false;const hlAuf=an=>document.documentElement.classList.toggle('hdl',an);
function hlStopp(){clearTimeout(hlT);hlNr=0;hlAuf(false)}
function hlAus(){hlStopp();if(!hlWar)return;hlWar=false;hdBald(()=>{if(!hlNr)Hdr.liveAus(0)})}
const hlRuhe=E=>ED===E&&!E.busy&&!E.vgl&&!E.zg&&!E.finger&&!E.rad?.zieht()&&!E.Q.lauf&&!E.rf;
function hlBald(E){clearTimeout(hlT);if(!window.Hdr?.liveNr||!hdGeht())return;if(!E.gm||E.t==='zu'||E.t==='su'||(E.e.a.hd??100)===0){hlAus();return}if(!hlRuhe(E)||E.t==='be'&&E.bs!==null)return;hlT=setTimeout(()=>hlZeige(E),250)}
async function hlZeige(E){if(!hlRuhe(E))return;const z=$('#bue canvas'),nr=Hdr.liveNr();if(!nr||!z.width)return;hlNr=nr;hlWar=true;let ok=false;
try{const x=sauber(E,()=>{const k=gainZu(E,E.c,z.width,z.height);return k&&{g:k.g,gm:k.c.getContext('2d').getImageData(0,0,k.c.width,k.c.height)}});if(!x)return;const s=z.getContext('2d').getImageData(0,0,z.width,z.height),r=z.getBoundingClientRect();
ok=(await fetch('hdr/live?'+new URLSearchParams({nr,w:s.width,h:s.height,gw:x.gm.width,gh:x.gm.height,x:r.left,y:r.top,b:r.width,ho:r.height,gain:JSON.stringify(x.g)}),{method:'POST',body:new Blob([s.data,x.gm.data])})).ok}catch(x){console.warn(x)}
if(!ok||hlNr!==nr||ED!==E)return;const n=z.getBoundingClientRect();Hdr.liveLage(nr,n.left,n.top,n.width,n.height);Hdr.hell(EIN.hell?EIN.nit:0);hlAuf(true)}
