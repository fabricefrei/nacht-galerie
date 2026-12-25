/* Schreibt ein GIF, Bild für Bild. Jedes bekommt seine eigenen 256 Farben (Median-Schnitt) und eine leichte Rasterung,
   damit Himmel und Haut keine Stufen zeigen. */
let teile=[];
const u16=n=>[n&255,n>>8&255];
/* Farben auf 5 Bit je Kanal zählen und die Kiste mit der grössten Streuung immer wieder teilen */
function palette(d){const z=new Uint32Array(32768);for(let i=0;i<d.length;i+=4)z[d[i]>>3<<10|d[i+1]>>3<<5|d[i+2]>>3]++;const f=[];for(let k=0;k<32768;k++)if(z[k])f.push([k>>10,k>>5&31,k&31,z[k]]);
const kiste=l=>{let b=0,a=0;const n=l.reduce((s,x)=>s+x[3],0);for(let c=0;c<3;c++){let m=0,v=0;for(const x of l)m+=x[c]*x[3];m/=n;for(const x of l)v+=(x[c]-m)**2*x[3];if(v>b){b=v;a=c}}return{l,v:b,a,n}},k=[kiste(f)];
while(k.length<256){let i=-1,b=0;k.forEach((x,j)=>{if(x.l.length>1&&x.v>b){b=x.v;i=j}});if(i<0)break;const{l,a,n}=k[i];l.sort((x,y)=>x[a]-y[a]);let s=0,m=0;while(m<l.length-1&&(s+=l[m][3])<n/2)m++;m=Math.max(1,Math.min(l.length-1,m+(m?0:1)));k.splice(i,1,kiste(l.slice(0,m)),kiste(l.slice(m)))}
return k.map(({l,n})=>[0,1,2].map(c=>Math.min(255,Math.round(l.reduce((s,x)=>s+x[c]*x[3],0)/n*8+4))))}
const B8=[0,32,8,40,2,34,10,42,48,16,56,24,50,18,58,26,12,44,4,36,14,46,6,38,60,28,52,20,62,30,54,22,3,35,11,43,1,33,9,41,51,19,59,27,49,17,57,25,15,47,7,39,13,45,5,37,63,31,55,23,61,29,53,21];
function punkte(d,W,H,p){const o=new Uint8Array(W*H),nah=new Int16Array(32768).fill(-1);for(let y=0,i=0;y<H;y++)for(let x=0;x<W;x++,i++){const r_=(B8[(y&7)*8+(x&7)]-31.5)/7,q=[0,1,2].map(c=>Math.max(0,Math.min(255,d[i*4+c]+r_))),k=q[0]>>3<<10|q[1]>>3<<5|q[2]>>3;let n=nah[k];if(n<0){let b=1e9;for(let j=0;j<p.length;j++){const a=p[j],s=(a[0]-q[0])**2*2+(a[1]-q[1])**2*4+(a[2]-q[2])**2;if(s<b){b=s;n=j}}nah[k]=n}o[i]=n}return o}
/* LZW, wie es GIF verlangt: Code-Länge wächst bis 12 Bit, dann beginnt das Wörterbuch neu */
function lzw(o){const aus=[];let blk=[],bits=0,anz=0,len=9,naechst=258,m=new Map;const raus=c=>{bits|=c<<anz;anz+=len;while(anz>=8){blk.push(bits&255);bits>>>=8;anz-=8;if(blk.length===255){aus.push(255,...blk);blk=[]}}};raus(256);let v=o[0];for(let i=1;i<o.length;i++){const k=v<<8|o[i],c=m.get(k);if(c!==undefined){v=c;continue}raus(v);if(naechst<4096){m.set(k,naechst);if(naechst===1<<len&&len<12)len++;naechst++}else{raus(256);m=new Map;len=9;naechst=258}v=o[i]}raus(v);raus(257);if(anz)blk.push(bits&255);if(blk.length)aus.push(blk.length,...blk);aus.push(0);return aus}
onmessage=e=>{const m=e.data;if(m.ende){teile.push(new Uint8Array([0x3B]));let n=0;for(const t of teile)n+=t.length;const b=new Uint8Array(n);n=0;for(const t of teile){b.set(t,n);n+=t.length}teile=[];postMessage(b.buffer,[b.buffer]);return}
const{W,H}=m,d=new Uint8ClampedArray(m.d),p=palette(d);if(m.erst)teile=[new Uint8Array([71,73,70,56,57,97,...u16(W),...u16(H),0x70,0,0,0x21,0xFF,11,...'NETSCAPE2.0'].map(x=>typeof x==='string'?x.charCodeAt(0):x).concat([3,1,0,0,0]))];
const f=new Uint8Array(768);p.forEach((c,i)=>f.set(c,i*3));teile.push(new Uint8Array([0x21,0xF9,4,4,...u16(Math.round(m.dt/10)),0,0,0x2C,0,0,0,0,...u16(W),...u16(H),0x87]),f,new Uint8Array([8]),new Uint8Array(lzw(punkte(d,W,H,p))));postMessage(1)};
