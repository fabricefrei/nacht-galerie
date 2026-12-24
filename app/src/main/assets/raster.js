/* ---- Bildgrösse im Raster: mit zwei Fingern spreizen oder in den Einstellungen wählen ----
   Während der Geste wird die Ansicht nur skaliert. Neu aufgebaut wird sie erst beim Loslassen, sonst verschwände das Element
   unter den Fingern und mit ihm die Geste. */
const SPMIN=2,SPMAX=6;
function spalten(n,p,y){n=Math.max(SPMIN,Math.min(SPMAX,n));if(n===EIN.sp)return;EIN.sp=n;if(suchAuf)erg();else zeig(true);speichern();
/* Das Bild zwischen den Fingern bleibt an seiner Stelle */
const v=suchAuf?$('.deck'):$('#haupt .view'),e=p&&kachelZu(p);if(e){const r=e.getBoundingClientRect();v.scrollTop+=r.top+r.height/2-y;beob(v)}anim(v,[{opacity:.35},{opacity:1}],220,'ease-out')}
let ZO=null;
document.addEventListener('touchstart',e=>{if(e.touches.length!==2||B||ED||ZG)return;const v=e.target.closest('#haupt .view,.deck.view');if(!v||!v.querySelector('.g4'))return;clearTimeout(hal);sperr=true;const[x,y]=mitte(e.touches),k=document.elementFromPoint(x,y)?.closest('.z[data-p]'),r=v.getBoundingClientRect();ZO={v,d:weite(e.touches)||1,s:1,y,p:k&&von(k.dataset.p)};v.style.transformOrigin=`${x-r.left}px ${y-r.top}px`},{passive:true});
document.addEventListener('touchmove',e=>{if(!ZO||e.touches.length<2)return;if(e.cancelable)e.preventDefault();ZO.s=weite(e.touches)/ZO.d;ZO.v.style.willChange='transform';ZO.v.style.transform=`scale(${Math.max(.5,Math.min(2,ZO.s))})`},{passive:false});
for(const x of['touchend','touchcancel'])document.addEventListener(x,e=>{if(!ZO||e.touches.length>1)return;const{v,s,p,y}=ZO;ZO=null;v.style.transform=v.style.transformOrigin=v.style.willChange='';if(x==='touchcancel')return;const n=Math.round(EIN.sp/s);spalten(n!==EIN.sp?n:s>1.15?EIN.sp-1:s<.87?EIN.sp+1:EIN.sp,p,y)});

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
