/* ---- Bildgrösse im Raster: mit zwei Fingern spreizen oder in den Einstellungen wählen ----
   Titel, Tage und Knöpfe bleiben stehen, nur die Bilder ändern ihre Grösse, und zwar schon während der Geste. */
const SPMIN=2,SPMAX=6;
function spalten(n,p,y){n=Math.max(SPMIN,Math.min(SPMAX,n));if(n===EIN.sp)return;const k=n/EIN.sp;EIN.sp=n;if(suchAuf)erg();else zeig(true);speichern();
/* Das Bild zwischen den Fingern bleibt an seiner Stelle */
const v=suchAuf?$('.deck'):$('#haupt .view'),e=p&&kachelZu(p);if(e){const r=e.getBoundingClientRect();v.scrollTop+=r.top+r.height/2-y;beob(v)}
/* Erst alle messen, dann bewegen */
const da=[...v.querySelectorAll('.g4 .z')].filter(z=>{const r=z.getBoundingClientRect();return r.bottom>0&&r.top<innerHeight});for(const z of da)anim(z,k<1?[{transform:`scale(${k})`},{transform:'none'}]:[{opacity:.4},{opacity:1}],200)}
let ZO=null;
/* Liegen die Finger über einer Lücke oder einem Titel, zählt das nächste Bild */
function beiF(v,x,y){let b=null,n=1/0;for(const z of v.querySelectorAll('.g4 .z[data-p]')){const r=z.getBoundingClientRect(),d=Math.hypot(Math.max(r.left-x,0,x-r.right),Math.max(r.top-y,0,y-r.bottom));if(d<n){n=d;b=z}}return b}
const spreiz=e=>{if(!ZO||e.touches.length<2)return;if(e.cancelable)e.preventDefault();const n=ZO.n*ZO.d/(weite(e.touches)||1);
/* Erst deutlich über der Mitte wechseln, sonst springt es an der Grenze hin und her */
if(Math.abs(n-EIN.sp)>.6)spalten(Math.round(n),ZO.p,ZO.y)},spreizAus=e=>{if(!ZO||e.touches.length>1)return;ZO=null;nachziehen()};
document.addEventListener('touchstart',e=>{if(e.touches.length!==2||B||ED||ZG)return;const v=e.target.closest('#haupt .view,.deck.view');if(!v||!v.querySelector('.g4'))return;clearTimeout(hal);sperr=true;const[x,y]=mitte(e.touches),/* Ganz oben bleiben Titel und Knöpfe an ihrem Platz */k=v.scrollTop<4?null:beiF(v,x,y);ZO={n:EIN.sp,d:weite(e.touches)||1,y,p:k&&von(k.dataset.p)};
/* Beim Neuaufbau verschwinden die berührten Elemente. Ihre Ereignisse kommen dann nur noch bei ihnen selbst an. */
for(const t of new Set([...e.touches].map(t=>t.target))){t.addEventListener('touchmove',spreiz,{passive:false});for(const x of['touchend','touchcancel'])t.addEventListener(x,spreizAus)}},{passive:true});
document.addEventListener('touchmove',spreiz,{passive:false});for(const x of['touchend','touchcancel'])document.addEventListener(x,spreizAus);

/* ---- Mehrere Bilder auswählen: gedrückt halten und über die Bilder ziehen ----
   Alles zwischen dem ersten Bild und dem Finger wird gewählt. War das erste schon gewählt, wird der Bereich abgewählt.
   Am oberen und unteren Rand läuft die Ansicht von selbst weiter. */
let ZG=null;
function wahlZieh(e,id){let an=true;if(S.wahl){an=!S.wahl.has(id);druck(id)}else{S.wahl=new Set([id]);zeig(true)}WI=null;if(e.pointerType!=='touch')return;
const l=liste,ix=new Map(l.map((p,i)=>[p.id,i])),a=ix.get(id),basis=new Set(S.wahl),ziel=e.target;if(a===undefined)return;an?basis.delete(id):basis.add(id);const g=ZG={x:e.clientX,y:e.clientY,j:a,r:0};
const malen=()=>{for(const z of $$('#haupt .z[data-p]')){const w=S.wahl.has(pid(z.dataset.p));if(z.classList.contains('on')===w)continue;z.classList.toggle('on',w);z.querySelector('.k').innerHTML=w?ic('ok',16):''}navV()};
const bis=j=>{if(j===g.j)return;const lo=Math.min(a,j),hi=Math.max(a,j);for(let i=Math.min(lo,g.j),z=Math.max(hi,g.j);i<=z;i++){const q=l[i].id;(i>=lo&&i<=hi?an:basis.has(q))?S.wahl.add(q):S.wahl.delete(q)}g.j=j;malen()};
/* Trifft der Finger eine Lücke oder das leere Ende einer Zeile, zählt das nächste Bild links davon */
const unter=()=>{const y=Math.max(8,Math.min(innerHeight-130,g.y));for(const dy of[0,6])for(let x=g.x;x>0;x-=36){const z=document.elementFromPoint(x,y+dy)?.closest('#haupt .z[data-p]');if(z)return ix.get(pid(z.dataset.p))}};
const treffer=()=>{const j=unter();if(j!==undefined)bis(j)};
const lauf=()=>{if(ZG!==g)return;const v=$('#haupt .view'),o=130,u=innerHeight-190,s=g.y<o?(g.y-o)/7:g.y>u?(g.y-u)/7:0;if(s&&g.los){v.scrollTop+=Math.max(-22,Math.min(22,s));treffer()}g.r=requestAnimationFrame(lauf)};lauf();
/* Die Ereignisse hängen am berührten Element. Es bekommt sie auch dann noch, wenn die Ansicht dabei neu aufgebaut wurde. */
const zug=q=>{if(q.cancelable)q.preventDefault();const t=q.touches[0];g.x=t.clientX;g.y=t.clientY;if(!g.los&&Math.hypot(g.x-e.clientX,g.y-e.clientY)<9)return;g.los=true;treffer()},aus=()=>{ziel.removeEventListener('touchmove',zug);ziel.removeEventListener('touchend',aus);ziel.removeEventListener('touchcancel',aus);cancelAnimationFrame(g.r);if(ZG===g)ZG=null;nachziehen()};
ziel.addEventListener('touchmove',zug,{passive:false});ziel.addEventListener('touchend',aus);ziel.addEventListener('touchcancel',aus)}
