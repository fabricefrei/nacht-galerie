/* ---- Weitere Werkzeuge im Bildeditor ----
   Alles steht als Werte in e, das Original bleibt unberührt:
   px, py  Perspektive waagrecht und senkrecht (-100 bis 100, in der Lage des Originals)
   re      Retusche: [{p:[[x,y]…], r, d:[dx,dy], n}] in Pixeln des Originals, d ist der Abstand zur Quelle, n die wievielte Wahl
   su      Farbsäume: {ca Automatik an, k gemessener Massstab für Rot und Blau, vi, gn, cr, cb}
   hm      einzelne Farben: acht Mal [Farbton, Sättigung, Helligkeit]
   ku      Gradationskurven {l,r,g,b}: Punkte von 0 bis 1
   be      Bereiche: [{k:'lin',p,q} | {k:'rad',x,y,rx,ry} | {k:'pin',s:[{b,p,w}]}, a:{Regler}, um:umgekehrt] im entzerrten Original */

/* ---- Perspektive ----
   Um die Bildmitte, x und y laufen von -1 bis 1. Der Massstab ist so gewählt, dass keine leeren Ecken entstehen. */
const PSP=.003,pAB=e=>[(e.px||0)*PSP,(e.py||0)*PSP];
const entzerr=(e,i,x,y)=>{const[a,b]=pAB(e),w=i.naturalWidth/2,h=i.naturalHeight/2,X=x/w-1,Y=y/h-1,s=(1-Math.abs(a)-Math.abs(b))/(1+a*X+b*Y);return[(X*s+1)*w,(Y*s+1)*h]};
const verzerr=(e,i,x,y)=>{const[a,b]=pAB(e),S=1-Math.abs(a)-Math.abs(b),w=i.naturalWidth/2,h=i.naturalHeight/2,X=x/w-1,Y=y/h-1,z=1/(1-(a*X+b*Y)/S);return[(X*z/S+1)*w,(Y*z/S+1)*h]};
/* Drehen und Spiegeln: Regler gelten so, wie das Bild gerade steht */
const pspA=e=>{let a=e.px||0,b=e.py||0;for(let k=0;k<e.r;k++)[a,b]=[-b,a];return[e.sp?-a:a,b]};
const pspS=(e,i,a,b)=>{if(e.sp)a=-a;for(let k=0;k<e.r;k++)[a,b]=[b,-a];const alt={px:e.px,py:e.py},neu_={px:a||0,py:b||0},f=q=>{const[x,y]=entzerr(alt,i,q[0],q[1]),n=verzerr(neu_,i,x,y);q[0]=+n[0].toFixed(1);q[1]=+n[1].toFixed(1)};
/* Gezeichnetes und Bereiche bleiben an ihrer Stelle im Bild */
for(const s of e.m)if(s.k==='text'){const q=[s.m[4],s.m[5]];f(q);s.m[4]=q[0];s.m[5]=q[1]}else s.p.forEach(f);
for(const s of e.be||[])if(s.k==='lin'){f(s.p);f(s.q)}else if(s.k==='rad'){const q=[s.x,s.y];f(q);[s.x,s.y]=q}else s.s.forEach(t=>t.p.forEach(f));Object.assign(e,neu_)};

/* ---- Eigene Rechenschritte auf der Grafikkarte ---- */
const FSW=`precision highp float;varying vec2 v;uniform sampler2D t;uniform vec2 ab;void main(){vec2 d=v*2.-1.;gl_FragColor=vec4(texture2D(t,d*(1.-abs(ab.x)-abs(ab.y))/(1.+dot(ab,d))*.5+.5).rgb,1.);}`;
const FSB=`precision highp float;varying vec2 v;uniform sampler2D t,m;uniform float um,ex,ct,hi,sh,sa,wa,ti;const vec3 L=vec3(.2126,.7152,.0722);
void main(){vec3 o=texture2D(t,v).rgb,c=o;float a=texture2D(m,v).a;a=a*a*(3.-2.*a);a=mix(a,1.-a,um);
c=clamp(pow(pow(c,vec3(2.2))*pow(2.,ex*1.8),vec3(1./2.2)),0.,1.);float l=dot(c,L),ms=1.-smoothstep(.05,.6,l),mh=smoothstep(.4,.95,l);
vec3 up=1.-pow(1.-c,vec3(1.+abs(sh)*1.1)),dn=pow(c,vec3(1.+abs(sh)*.9));c=mix(c,sh>0.?up:dn,ms);up=1.-pow(1.-c,vec3(1.+abs(hi)*.9));dn=pow(c,vec3(1.+abs(hi)*1.3));c=mix(c,hi>0.?up:dn,mh);
c=(c-.5)*(1.+ct*(ct>0.?.85:.6))+.5;c*=vec3(1.+wa*.2+ti*.06,1.-ti*.13+wa*.02,1.-wa*.22+ti*.06);c=mix(vec3(dot(c,L)),c,1.+sa);gl_FragColor=vec4(mix(o,clamp(c,0.,1.),a),1.);}`;
/* Programm einmal übersetzen und merken. GVF: in eine Textur zeichnen, die oberste Zeile bleibt vorne */
const GVF=GVS.replace('.5-p.y*.5','p.y*.5+.5');
function glProg(G,name,fs,vs=GVS){const{g}=G;let P=(G.zus||={})[name];if(P)return P;const sh=(t,s)=>{const o=g.createShader(t);g.shaderSource(o,s);g.compileShader(o);if(!g.getShaderParameter(o,g.COMPILE_STATUS))console.error(g.getShaderInfoLog(o));return o},p=g.createProgram();g.attachShader(p,sh(g.VERTEX_SHADER,vs));g.attachShader(p,sh(g.FRAGMENT_SHADER,fs));g.bindAttribLocation(p,G.ort,'p');g.linkProgram(p);const u={};return G.zus[name]={p,U:n=>u[n]??(u[n]=g.getUniformLocation(p,n))}}
/* o.da: die Bilder liegen schon auf der Grafikkarte, o.direkt: Ergebnis ohne Zwischenkopie */
function schritt(name,fs,bilder,f,o={}){const G=glInit();if(!G)return bilder[0];const{g,c}=G,q=bilder[0];const P=glProg(G,name,fs);
glGross(c,q);g.viewport(0,0,c.width,c.height);g.useProgram(P.p);G.sk=null;if(!o.da)bilder.forEach((b,n)=>{g.activeTexture(g.TEXTURE3+n);g.texImage2D(g.TEXTURE_2D,0,n?g.RGBA:g.RGB,n?g.RGBA:g.RGB,g.UNSIGNED_BYTE,b)});g.uniform1i(P.U('t'),3);if(bilder[1])g.uniform1i(P.U('m'),4);f(g,P.U);g.drawArrays(g.TRIANGLES,0,3);g.useProgram(G.p);if(o.direkt)return c;const k=cv(q.width,q.height);k.getContext('2d').drawImage(c,0,0);return k}

/* ---- Beim Ziehen ----
   Nach dem Sichern sind 2D-Flächen auf manchen Geräten sehr langsam. Darum liegt das Bild beim Ziehen einmal als Textur bereit, Lage und
   Perspektive rechnet die Grafikkarte, und ihre Fläche liegt über der gewöhnlichen (E.zg). In Ruhe und beim Sichern gilt der bisherige Weg.
   Texturen: 5 das Bild, 0 das Bild in seiner Lage, 1 die Umgebung für Klarheit und Lichter. */
const FSL=`precision highp float;varying vec2 v;uniform sampler2D t;uniform vec2 o,X,Y,ab,st;uniform float z;void main(){vec3 c=vec3(0.);for(int i=0;i<4;i++)for(int j=0;j<4;j++){vec2 n=vec2(float(i),float(j));if(n.x>=z||n.y>=z)continue;vec2 p=v+(n-(z-1.)*.5)*st,d=(o+X*p.x+Y*p.y)*2.-1.;c+=texture2D(t,d*(1.-abs(ab.x)-abs(ab.y))/(1.+dot(ab,d))*.5+.5).rgb;}gl_FragColor=vec4(c/z/z,1.);}`;
const FSU=`precision highp float;varying vec2 v;uniform sampler2D t;uniform vec2 st;void main(){vec3 c=vec3(0.);for(int i=0;i<8;i++)for(int j=0;j<8;j++)c+=texture2D(t,v+(vec2(float(i),float(j))-3.5)*st).rgb;gl_FragColor=vec4(c/64.,1.);}`;
/* Gezeichnetes und Bereiche rechnen weiter auf 2D-Flächen, sonst müssten Masken und Striche jedes Mal neu hoch */
const zugOk=E=>!!(E.rad?.zieht()||E.zoomt||E.dreht||KUV&&E.t==='ku')&&!E.vgl&&!E.busy&&['zu','an','fi','fa','ku','wz'].includes(E.t)&&!E.e.m.length&&!(E.e.be||[]).some(b=>hatW(b.a));
const zugAus=E=>{E.zg?.remove();E.zg=null};
/* Zeichnet das Bild auf die Fläche der Grafikkarte. false: Es geht nur auf dem bisherigen Weg */
function zugMal(E,z,W,H,c,zu,zo,dp){if(!zugOk(E))return false;const G=glInit();if(!G)return false;const{g}=G,{e}=E;
if(e.re?.length||saumAn(e.su))bildF(E);const i=e.re?.length?grund(E,basK(E)):saum(E,basK(E));
const J=e.re?.length?E.b1.J:0;if(G.q?.i!==i||G.q.J!==J){const m=Math.min(1,3000/Math.max(i.width,i.height));let b=i;/* Ein Foto immer über eine Fläche, damit es liegt und aussieht wie sonst */if(!i.bytes&&(m<1||!i.getContext)){b=document.createElement('canvas');b.width=Math.round(i.width*m);b.height=Math.round(i.height*m);const x=b.getContext('2d',{willReadFrequently:true});x.imageSmoothingQuality='high';x.drawImage(i,0,0,b.width,b.height)}
G.q={i,J,w:b.width,h:b.height};G.zk=null;g.activeTexture(g.TEXTURE5);if(i.bytes)g.texImage2D(g.TEXTURE_2D,0,g.RGBA,i.width,i.height,0,g.RGBA,g.UNSIGNED_BYTE,new Uint8Array(i.bytes.buffer,i.bytes.byteOffset,i.bytes.length));else g.texImage2D(g.TEXTURE_2D,0,g.RGB,g.RGB,g.UNSIGNED_BYTE,b);if(b!==i)leerC(b)}
const k=JSON.stringify([W,H,c,e.r,e.sp,e.w,e.px,e.py,zo]);if(G.zk!==k){const f=G.f||=g.createFramebuffer(),nw=i.naturalWidth,nh=i.naturalHeight,[a,b]=pAB(e);
const auf=(n,w,h)=>{g.activeTexture(g.TEXTURE0+n);if(!G.zk||G.zm[n]!==w+'x'+h){g.texImage2D(g.TEXTURE_2D,0,g.RGBA,w,h,0,g.RGBA,g.UNSIGNED_BYTE,null);(G.zm||={})[n]=w+'x'+h}g.bindFramebuffer(g.FRAMEBUFFER,f);g.framebufferTexture2D(g.FRAMEBUFFER,g.COLOR_ATTACHMENT0,g.TEXTURE_2D,g.getParameter(g.TEXTURE_BINDING_2D),0);g.viewport(0,0,w,h)};
/* Auch mit weniger Pixeln so liegen wie nachher in voller Schärfe, samt dem Runden der Masse */const Wv=Math.max(1,Math.round(E.bw*dp)),Hv=Math.max(1,Math.round(E.bh*dp)),lage=c=>{const M=mat(e,i,Wv,c).inverse(),X=[M.a*Wv/nw,M.b*Wv/nh],Y=[M.c*Hv/nw,M.d*Hv/nh],k=Math.max(1,Math.hypot(X[0]*G.q.w,X[1]*G.q.h)/W),n=Math.min(4,Math.ceil(k));/* k-fach verkleinert: n × n Punkte zusammenfassen, sonst flimmert es */
auf(0,W,H);const P=glProg(G,'l',FSL,GVF),U=P.U;g.useProgram(P.p);g.uniform1i(U('t'),5);g.uniform2f(U('o'),M.e/nw,M.f/nh);g.uniform2f(U('X'),...X);g.uniform2f(U('Y'),...Y);g.uniform2f(U('ab'),a,b);g.uniform1f(U('z'),n);g.uniform2f(U('st'),(1-1/k)/n/W,(1-1/k)/n/H);g.drawArrays(g.TRIANGLES,0,3)};
if(!G.zk)G.zm={};const teil=!zu&&zo;if(teil)lage(e.c);else lage(c);
let w=W,h=H;if(teil){w=64;h=Math.max(1,Math.round(64*H/W))}else{const m=64/Math.max(W,H);while(w*.5>W*m&&w>2&&h>2){w=Math.max(1,Math.round(w/2));h=Math.max(1,Math.round(h/2))}}
auf(1,w,h);const P=glProg(G,'u',FSU,GVF);g.useProgram(P.p);g.uniform1i(P.U('t'),0);g.uniform2f(P.U('st'),1/8/w,1/8/h);g.drawArrays(g.TRIANGLES,0,3);if(teil)lage(c);
g.bindFramebuffer(g.FRAMEBUFFER,null);g.useProgram(G.p);G.zv=teil?[zo.x,zo.y,zo.w,zo.h]:[0,0,1,1];G.zk=k}
farbe({width:W,height:H},rest(e,E.i),false,null,G.c);if(g.isContextLost())return false;
if(E.zg!==G.c){zugAus(E);z.after(E.zg=G.c)}G.c.style.cssText=z.style.cssText+';pointer-events:none';z.style.visibility='hidden';return true}

/* ---- Retusche ----
   Die Stelle wird mit einem Stück von nebenan gefüllt. Der Unterschied am Rand wird weich nach innen verteilt, damit Helligkeit
   und Farbe passen (Push-Pull). */
const feldR=s=>{const x=s.p.map(q=>q[0]),y=s.p.map(q=>q[1]);return[Math.min(...x)-s.r,Math.min(...y)-s.r,Math.max(...x)+s.r,Math.max(...y)+s.r]};
const strichM=(w,h,s,k,x0,y0,mehr=0)=>{const c=document.createElement('canvas');c.width=w;c.height=h;const x=c.getContext('2d',{willReadFrequently:true});x.setTransform(k,0,0,k,-x0,-y0);x.strokeStyle='#fff';linie(x,{b:2*s.r+mehr,p:s.p});return x.getImageData(0,0,w,h).data};
function glattF(D,w,h){if(w<2&&h<2)return;const W=Math.ceil(w/2),H=Math.ceil(h/2),K=new Float32Array(W*H*4);for(let y=0;y<h;y++)for(let x=0;x<w;x++){const i=(y*w+x)*4,j=((y>>1)*W+(x>>1))*4,g=D[i+3];if(!g)continue;K[j]+=D[i]*g;K[j+1]+=D[i+1]*g;K[j+2]+=D[i+2]*g;K[j+3]+=g}
for(let j=0;j<K.length;j+=4){const g=K[j+3];if(g){K[j]/=g;K[j+1]/=g;K[j+2]/=g;K[j+3]=Math.min(1,g)}}glattF(K,W,H);
for(let y=0;y<h;y++)for(let x=0;x<w;x++){const i=(y*w+x)*4,g=D[i+3];if(g>=1)continue;const fx=Math.max(0,Math.min(W-1,x/2-.25)),fy=Math.max(0,Math.min(H-1,y/2-.25)),a=Math.floor(fx),b=Math.floor(fy),u=fx-a,v=fy-b,a2=Math.min(W-1,a+1),b2=Math.min(H-1,b+1);for(let k=0;k<3;k++){const n=(K[(b*W+a)*4+k]*(1-u)+K[(b*W+a2)*4+k]*u)*(1-v)+(K[(b2*W+a)*4+k]*(1-u)+K[(b2*W+a2)*4+k]*u)*v;D[i+k]=D[i+k]*g+n*(1-g)}D[i+3]=1}}
function heilen(c,s,k){const g=c.getContext('2d'),[l,o,r,u]=feldR(s),m=s.r*.5+3/k,x0=Math.max(0,Math.floor((l-m)*k)),y0=Math.max(0,Math.floor((o-m)*k)),x1=Math.min(c.width,Math.ceil((r+m)*k)),y1=Math.min(c.height,Math.ceil((u+m)*k)),w=x1-x0,h=y1-y0;if(w<2||h<2)return;
const qx=Math.max(0,Math.min(c.width-w,Math.round(x0+s.d[0]*k))),qy=Math.max(0,Math.min(c.height-h,Math.round(y0+s.d[1]*k))),Z=g.getImageData(x0,y0,w,h),z=Z.data,q=g.getImageData(qx,qy,w,h).data,M=strichM(w,h,s,k,x0,y0),D=new Float32Array(w*h*4);
for(let i=0;i<z.length;i+=4)if(!M[i+3]){D[i]=z[i]-q[i];D[i+1]=z[i+1]-q[i+1];D[i+2]=z[i+2]-q[i+2];D[i+3]=1}glattF(D,w,h);
for(let i=0;i<z.length;i+=4){const a=M[i+3]/255;if(a)for(let n=0;n<3;n++)z[i+n]=z[i+n]*(1-a)+(q[i+n]+D[i+n])*a}g.putImageData(Z,x0,y0)}
/* Dasselbe in der Gainmap c, mit Material von derselben Stelle wie im Bild. b: Breite des Strichs samt Rand. K: was sonst verdeckt ist.
   Verdecktes und die Stelle selbst liefern nichts, dort wird weich ergänzt. Gibt es ringsum gar nichts, gilt leer */
function heilenG(c,s,k,b,K,leer){const g=c.getContext('2d'),W=c.width,H=c.height,mehr=b-2*s.r,[l,o,r,u]=feldR(s),m=mehr/2+Math.max(s.r*.5,4/k),x0=Math.max(0,Math.floor((l-m)*k)),y0=Math.max(0,Math.floor((o-m)*k)),w=Math.min(W,Math.ceil((r+m)*k))-x0,h=Math.min(H,Math.ceil((u+m)*k))-y0;if(w<1||h<1)return;
/* Wie heilen(): Am Bildrand rückt die Quelle nach innen */const q0=(a,z,g_,d)=>{a=Math.max(0,a-s.r*.5);z=Math.min(g_,z+s.r*.5);return Math.max(0,Math.min(g_-(z-a),a+d))-a},qx=x0+Math.round(q0(l,r,W/k,s.d[0])*k),qy=y0+Math.round(q0(o,u,H/k,s.d[1])*k),da=(x,y)=>K?.getContext('2d').getImageData(x,y,w,h).data;
const Z=g.getImageData(x0,y0,w,h),z=Z.data,q=g.getImageData(qx,qy,w,h).data,M=strichM(w,h,s,k,x0,y0,mehr),N=strichM(w,h,s,k,qx,qy,mehr),Kz=da(x0,y0),Kq=da(qx,qy),Q=new Float32Array(w*h*4),D=new Float32Array(w*h*4);let voll=false;
for(let i=0;i<z.length;i+=4)if(q[i+3]&&!N[i+3]&&!Kq?.[i+3]){for(let n=0;n<3;n++)Q[i+n]=q[i+n];Q[i+3]=1;voll=true}glattF(Q,w,h);
for(let i=0;i<z.length;i+=4)if(!M[i+3]&&!Kz?.[i+3]){for(let n=0;n<3;n++)D[i+n]=z[i+n]-Q[i+n];D[i+3]=1;voll=true}glattF(D,w,h);
for(let i=0;i<z.length;i+=4){const a=M[i+3]/255;if(a)for(let n=0;n<3;n++)z[i+n]=z[i+n]*(1-a)+(voll?Q[i+n]+D[i+n]:leer[n])*a}g.putImageData(Z,x0,y0)}
/* Passende Quelle: rundherum suchen, wo der Rand am besten übereinstimmt und innen nichts Auffälliges liegt */
function quelleZu(c,s,k,nte=0){const[l,o,r,u]=feldR(s),f=Math.min(1,9/(s.r*k)),R=s.r*6,x0=Math.max(0,(l-R)*k),y0=Math.max(0,(o-R)*k),x1=Math.min(c.width,(r+R)*k),y1=Math.min(c.height,(u+R)*k),w=Math.max(4,Math.round((x1-x0)*f)),h=Math.max(4,Math.round((y1-y0)*f)),n=document.createElement('canvas');n.width=w;n.height=h;const g=n.getContext('2d',{willReadFrequently:true});g.imageSmoothingQuality='high';g.drawImage(c,x0,y0,x1-x0,y1-y0,0,0,w,h);const B=g.getImageData(0,0,w,h).data,kf=k*f,M=strichM(w,h,s,kf,x0*f,y0*f,2/kf),N=strichM(w,h,s,kf,x0*f,y0*f,9/kf),rand=[],inn=[];
for(let y=0;y<h;y++)for(let x=0;x<w;x++){const i=(y*w+x)*4;if(M[i+3])inn.push([x,y]);else if(N[i+3]>128)rand.push([x,y])}const L=i=>.3*B[i]+.6*B[i+1]+.1*B[i+2],rq=s.r*kf,E=[],ix=inn.length>900?inn.filter((_,i)=>i%Math.ceil(inn.length/900)===0):inn,rx=rand.length>500?rand.filter((_,i)=>i%Math.ceil(rand.length/500)===0):rand;
for(let a=2.3;a<6;a+=.6)for(let t=0;t<24;t++){const dx=Math.round(Math.cos(t*Math.PI/12)*a*rq),dy=Math.round(Math.sin(t*Math.PI/12)*a*rq);let gut=true,A=0,n_=0,mi=0,va=0,rm=0,rv=0;
for(const[x,y]of ix){const X=x+dx,Y=y+dy;if(X<0||Y<0||X>=w||Y>=h||M[(Y*w+X)*4+3]){gut=false;break}const v=L((Y*w+X)*4);mi+=v;va+=v*v}if(!gut)continue;
for(const[x,y]of rx){const X=x+dx,Y=y+dy;if(X<0||Y<0||X>=w||Y>=h)continue;const i=(y*w+x)*4,j=(Y*w+X)*4;for(let q=0;q<3;q++)A+=(B[i+q]-B[j+q])**2;const v=L(j);rm+=v;rv+=v*v;n_++}if(n_<rx.length*.5)continue;
const V=va/ix.length-(mi/ix.length)**2,W=rv/n_-(rm/n_)**2;E.push([A/n_/3+Math.max(0,V-W)*.5+a*2,dx/kf,dy/kf])}
E.sort((p,q)=>p[0]-q[0]);const gew_=[];for(const q of E)if(!gew_.some(p=>Math.hypot(p[1]-q[1],p[2]-q[2])<s.r*1.2)){gew_.push(q);if(gew_.length>nte)break}const e=gew_[Math.min(nte,gew_.length-1)];return e?[+e[1].toFixed(1),+e[2].toFixed(1)]:null}

/* ---- Farbsäume, noch vor der Retusche ----
   Rot und Blau werden gegenüber Grün etwas grösser oder kleiner abgetastet, violette und grüne Säume neben harten Kanten entfärbt. */
const FSS=`precision highp float;varying vec2 v;uniform sampler2D t;uniform vec4 zv;uniform vec2 px,ca;uniform float vi,gn,ra;
void main(){vec2 d=(zv.xy+v*zv.zw-.5)/zv.zw;vec3 c=texture2D(t,v).rgb;c.r=texture2D(t,v+d*ca.x).r;c.b=texture2D(t,v+d*ca.y).b;
if(vi>0.||gn>0.){c=pow(c,vec3(2.2));float a=c.g,b=c.g;for(int i=0;i<16;i++){float w=float(i)*.7854+(i>7?.3927:0.),r=i>7?ra:ra*.5,g=pow(texture2D(t,v+vec2(cos(w),sin(w))*r*px).g,2.2);a=max(a,g);b=min(b,g);}
float kt=smoothstep(.3,.65,(a-b)/(a+b+.01)),q=max(c.r,max(c.g,c.b))+1e-4,m=smoothstep(.02,.16,(min(c.b,c.r*1.6)-c.g)/q)*kt*vi,n=smoothstep(.03,.18,(c.g-max(c.r,c.b))/q)*kt*gn;c.r=mix(c.r,min(c.r,c.g*1.02),m);c.b=mix(c.b,min(c.b,c.g*1.02),m);c.g=mix(c.g,max(c.r,c.b),n);c=pow(c,vec3(1./2.2));}gl_FragColor=vec4(c,1.);}`;
/* zv: Lage des Stücks c im ganzen Bild, ra: so weit reicht ein Saum, in Punkten von c */
const saumS=(c,s,zv,ra)=>schritt('s',FSS,[c],(g,U)=>{const v=k=>(s[k]||0)/100,k=s.ca&&s.k||[0,0];g.uniform4f(U('zv'),...zv);g.uniform2f(U('px'),1/c.width,1/c.height);g.uniform2f(U('ca'),k[0]+v('cr')*.0025,k[1]+v('cb')*.0025);g.uniform1f(U('vi'),v('vi'));g.uniform1f(U('gn'),v('gn'));g.uniform1f(U('ra'),Math.max(1.5,ra))});
/* Kleine Fassung mit linearen Werten, wie sie saeume() und saumOrt() vom Sensor kennen */
function saumP(i){const c=kleinC(i,1600),w=c.width,h=c.height,p=c.getContext('2d').getImageData(0,0,w,h).data;leerC(c);return{w,h,p}}
function saumL({w,h,p}){const d=new Uint16Array(w*h*3),T=Uint16Array.from({length:256},(_,v)=>(v/255)**2.2*21000+256);for(let n=0,m=0;n<p.length;n+=4){d[m++]=T[p[n]];d[m++]=T[p[n+1]];d[m++]=T[p[n+2]]}return{w,h,d}}
const saumK=i=>saumL(saumP(i));
/* Misst einmal je Bild, neben der Oberfläche her: s Verschiebung von Rot und Blau, o Startplatz der Lupe */
function saumMess(E){if(E.sm?.i===E.i)return E.sm.w;const i=E.i,w=(async()=>{await warte(60);if(ED!==E)throw Error('zu');bildF(E);if(E.sm)E.sm.i=E.i;const P=saumP(E.i),u=URL.createObjectURL(new Blob([`${saumL};${saeume};${saumOrt};onmessage=e=>{const R={small:saumL(e.data),wb:[1,1,1]};postMessage({s:saeume(R),o:saumOrt(R)})}`],{type:'text/javascript'})),W=new Worker(u);
try{const r=await new Promise((j,n)=>{W.onmessage=e=>j(e.data);W.onerror=e=>n(Error(e.message));W.postMessage(P,[P.p.buffer])});E.lp||=r.o;return r}finally{W.terminate();URL.revokeObjectURL(u)}})();E.sm={i,w};w.catch(()=>{if(E.sm?.w===w)E.sm=null});return w}
/* So lang ist das Bild, mit dem die Anzeige rechnet. Farbsäume kosten je Pixel viel, dort reicht ohne Vergrösserung, was der Bildschirm zeigt */
const basK=E=>E.t==='zu'||saumAn(E.e.su)&&(!E.zo&&Math.min(E.e.c.w,E.e.c.h)>.8||E.t==='su'&&E.rad?.zieht())?1600:3000;
function saum(E,K){const{e,i}=E;if(!saumAn(e.su))return i;const t=K+JSON.stringify(e.su);if(E.b0?.i===i&&E.b0.t===t)return E.b0.c;const nw=i.naturalWidth,nh=i.naturalHeight,m=Math.min(1,K/Math.max(nw,nh),i.width/nw),W=Math.round(nw*m),da=E.bq?.i===i&&E.bq.c.width===W,q=da?E.bq.c:cv(nw*m,nh*m);if(!da){q.getContext('2d').drawImage(i,0,0,q.width,q.height);if(TMP)E.bq=K>1600?null:{i,c:q}}const c=saumS(q,e.su,[0,0,1,1],9*q.width/nw);if(!TMP)leerC(q);c.naturalWidth=nw;c.naturalHeight=nh;E.b0={i,t,c};E.b1=E.b2=null;return c}

/* Original mit Retusche und Perspektive, höchstens K Pixel lang. Ohne beides bleibt es das Original selbst. */
function grund(E,K){const{e}=E,i=saum(E,K),re=e.re||[],nw=i.naturalWidth,nh=i.naturalHeight,J=re.map(s=>JSON.stringify(s));let q=E.b1;
if(!q||q.i!==i||q.K!==K||q.J.length>J.length||q.J.some((s,n)=>s!==J[n])){const m=Math.min(1,K/Math.max(nw,nh),(i.width||nw)/nw),c=cv(nw*m,nh*m);c.getContext('2d').drawImage(i,0,0,c.width,c.height);c.naturalWidth=nw;c.naturalHeight=nh;q=E.b1={i,K,J:[],c,k:c.width/nw};E.b2=null}
if(q.J.length<J.length){for(const s of re.slice(q.J.length))heilen(q.c,s,q.k);q.J=J;E.b2=null}return q.c}
function basis(E,K){bildF(E);const{e,i}=E,[a,b]=pAB(e);if(!e.re?.length&&!a&&!b)return saum(E,K);const q=grund(E,K);if(!a&&!b)return q;
if(E.b2?.k!==a+'|'+b){const c=schritt('w',FSW,[q],(g,U)=>g.uniform2f(U('ab'),a,b));c.naturalWidth=i.naturalWidth;c.naturalHeight=i.naturalHeight;E.b2={k:a+'|'+b,c}}return E.b2.c}

/* ---- Bereiche ---- */
const BKN=['ex','ct','hi','sh','sa','wa','ti'],BNAM={lin:'Verlauf',rad:'Kreis',pin:'Pinsel'},hatW=a=>Object.values(a||{}).some(Boolean);
function maskeE(b,e,i,W,H,c){const k=Math.min(1,900/Math.max(W,H)),m=cv(W*k,H*k),x=m.getContext('2d'),M=mat(e,i,m.width,c);x.setTransform(M);
if(b.k==='lin'){const g=x.createLinearGradient(...b.p,...b.q);g.addColorStop(0,'rgba(255,255,255,1)');g.addColorStop(1,'rgba(255,255,255,0)');x.fillStyle=g;x.fillRect(-1e5,-1e5,2e5,2e5)}
else if(b.k==='rad'){x.translate(b.x,b.y);x.scale(b.rx,b.ry);const g=x.createRadialGradient(0,0,.35,0,0,1);g.addColorStop(0,'rgba(255,255,255,1)');g.addColorStop(1,'rgba(255,255,255,0)');x.fillStyle=g;x.fillRect(-1,-1,2,2)}
else{const s=Math.hypot(M.a,M.b);x.strokeStyle='#fff';for(const t of b.s){x.globalCompositeOperation=t.w?'destination-out':'source-over';x.filter=`blur(${Math.max(.5,t.b*s*.16).toFixed(1)}px)`;linie(x,{b:t.b*.8,p:t.p})}x.filter='none'}return m}
/* Beim Ziehen am Regler ändern sich weder Masken noch Grundbild: Mit E werden sie gemerkt und nicht nochmals hochgeladen */
function bereiche(f,e,i,c,E,direkt){const l=(e.be||[]).filter(b=>hatW(b.a)),lage=E&&JSON.stringify([f.width,f.height,c,e.r,e.w,e.sp]),alt=E?.masken||[];if(E)E.masken=[];
l.forEach((b,n)=>{const k=E&&lage+JSON.stringify({...b,a:0,um:0}),m=alt.find(q=>E&&q.k===k)?.m||maskeE(b,e,i,f.width,f.height,c),da=E&&l.length===1&&GL?.sk,gl=da&&da[0]===E&&da[1]===E.faN&&da[2]===m;if(E)E.masken.push({k,m});
f=schritt('b',FSB,[f,m],(g,U)=>{g.uniform1f(U('um'),b.um?1:0);BKN.forEach(k=>g.uniform1f(U(k),(b.a[k]||0)/100))},{da:gl,direkt:direkt&&n===l.length-1});if(E&&l.length===1&&GL)GL.sk=[E,E.faN,m]});return f}
/* Griffe und rote Fläche des gewählten Bereichs */
function werkMal(z,E,c){const e=E.e,x=z.getContext('2d'),M=mat(e,E.i,z.width,c),d=z.width/E.bw;x.save();
if(E.reS){x.setTransform(M);x.strokeStyle='rgba(255,69,58,.55)';linie(x,E.reS)}
const b=E.t==='be'&&E.bs!==null&&e.be?.[E.bs];if(b){if(!hatW(b.a)||E.mz){const m=maskeE(b,e,E.i,z.width,z.height,c),y=m.getContext('2d');y.setTransform(1,0,0,1,0,0);if(b.um){y.globalCompositeOperation='source-out';y.fillStyle='#fff';y.fillRect(0,0,m.width,m.height)}y.globalCompositeOperation='source-in';y.fillStyle='rgba(255,69,58,.5)';y.fillRect(0,0,m.width,m.height);x.setTransform(1,0,0,1,0,0);x.drawImage(m,0,0,z.width,z.height)}
x.setTransform(1,0,0,1,0,0);const T=(X,Y)=>{const q=new DOMPoint(X,Y).matrixTransform(M);return[q.x,q.y]},punkt=([X,Y],voll)=>{x.beginPath();x.arc(X,Y,(voll?9:11)*d,0,7);x.fillStyle=voll?'#fff':'rgba(255,255,255,.25)';x.fill();x.lineWidth=2*d;x.strokeStyle='#fff';x.stroke()};x.shadowColor='rgba(0,0,0,.6)';x.shadowBlur=3*d;x.strokeStyle='#fff';x.lineWidth=1.5*d;
if(b.k==='lin'){const p=T(...b.p),q=T(...b.q),n=Math.hypot(q[0]-p[0],q[1]-p[1])||1,nx=-(q[1]-p[1])/n*4e3,ny=(q[0]-p[0])/n*4e3;x.beginPath();for(const[X,Y]of[p,q]){x.moveTo(X-nx,Y-ny);x.lineTo(X+nx,Y+ny)}x.stroke();punkt(p,true);punkt(q)}
else if(b.k==='rad'){x.beginPath();for(let t=0;t<=48;t++){const[X,Y]=T(b.x+Math.cos(t*Math.PI/24)*b.rx,b.y+Math.sin(t*Math.PI/24)*b.ry);t?x.lineTo(X,Y):x.moveTo(X,Y)}x.stroke();punkt(T(b.x,b.y),true);punkt(T(b.x+b.rx,b.y));punkt(T(b.x,b.y+b.ry))}}x.restore()}

/* ---- Einzelne Farben ---- */
const FMI=[['Rot',0,'#FF453A'],['Orange',30,'#FF9F0A'],['Gelb',58,'#FFD60A'],['Grün',120,'#34C759'],['Türkis',180,'#40C8E0'],['Blau',225,'#3B7BF2'],['Violett',275,'#A35BFF'],['Magenta',325,'#FF4FA8']],FMA=['Farbton','Sättigung','Helligkeit'],hsl=(h,s=80,l=58)=>`hsl(${(h+360)%360} ${s}% ${l}%)`;
const farbtonV=(r,g,b)=>{const m=Math.max(r,g,b),d=m-Math.min(r,g,b);if(d<14)return null;return((m===r?(g-b)/d:m===g?2+(b-r)/d:4+(r-g)/d)*60+360)%360};
const hmV=(e,k,m)=>e.hm?.[k]?.[m]||0;

/* ---- Gradationskurve ---- */
const KUK=[['l','Alle','#fff'],['r','Rot','#FF6961'],['g','Grün','#4CD964'],['b','Blau','#5AA9FF']],KU0=()=>[[0,0],[1,1]];
/* Monoton gerechnet: Die Kurve schwingt zwischen den Punkten nicht über */
function kurvF(P){const n=P.length,d=[],m=[];for(let i=0;i<n-1;i++)d.push((P[i+1][1]-P[i][1])/(P[i+1][0]-P[i][0]));for(let i=0;i<n;i++)m.push(i===0?d[0]:i===n-1?d[n-2]:d[i-1]*d[i]<=0?0:2*d[i-1]*d[i]/(d[i-1]+d[i]));
return x=>{if(x<=P[0][0])return P[0][1];if(x>=P[n-1][0])return P[n-1][1];let i=0;while(x>P[i+1][0])i++;const h=P[i+1][0]-P[i][0],t=(x-P[i][0])/h,u=t*t,w=u*t;return Math.max(0,Math.min(1,(2*w-3*u+1)*P[i][1]+(w-2*u+t)*h*m[i]+(3*u-2*w)*P[i+1][1]+(w-u)*h*m[i+1]))}}
function kurvT(k){const o=new Uint8Array(1024),f=Object.fromEntries(KUK.map(([n])=>[n,kurvF(k[n]||KU0())]));for(let i=0;i<256;i++){const l=f.l(i/255);['r','g','b'].forEach((n,j)=>o[i*4+j]=Math.round(f[n](l)*255));o[i*4+3]=255}return o}
/* Die Verteilung auszulesen kostet Zeit, darum bleibt sie beim Ziehen stehen und wird beim Loslassen neu gezählt */
let KUV=null,KUH=null,kuT;function kurvMal(){const E=ED,c=$('#kuv');if(!E||!c||!E.fa&&KUH?.E!==E)return;const w=c.clientWidth,h=c.clientHeight,x=c.getContext('2d');if(c.width!==w*2||c.height!==h*2){c.width=w*2;c.height=h*2}x.setTransform(2,0,0,2,0,0);x.clearRect(0,0,w,h);
const jz=performance.now();if(E.fa&&(KUH?.E!==E||jz-KUH.t>160)){const k=cv(150,150*E.fa.height/E.fa.width),g=k.getContext('2d',{willReadFrequently:true});g.drawImage(E.fa,0,0,k.width,k.height);const d=g.getImageData(0,0,k.width,k.height).data,N=[0,1,2].map(()=>new Float32Array(64));for(let i=0;i<d.length;i+=4)for(let j=0;j<3;j++)N[j][d[i+j]>>2]++;const s=N.flatMap(q=>[...q.slice(1,63)]).sort((a,b)=>a-b);KUH={E,t:jz,H:N,mx:Math.max(1,s[Math.floor(s.length*.985)])}}else if(E.fa){clearTimeout(kuT);kuT=setTimeout(kurvMal,180)}const{H,mx}=KUH;
x.globalCompositeOperation='lighter';H.forEach((q,j)=>{if(E.kk!=='l'&&'rgb'[j]!==E.kk)return;x.fillStyle=['rgba(200,60,60,.55)','rgba(50,150,70,.55)','rgba(60,90,210,.55)'][j];x.beginPath();x.moveTo(0,h);q.forEach((v,i)=>x.lineTo(i/63*w,h-Math.min(1,v/mx)*h*.8));x.lineTo(w,h);x.fill()});x.globalCompositeOperation='source-over';
x.strokeStyle='rgba(255,255,255,.14)';x.lineWidth=1;x.beginPath();for(const t of[.25,.5,.75]){x.moveTo(t*w,0);x.lineTo(t*w,h);x.moveTo(0,t*h);x.lineTo(w,t*h)}x.moveTo(0,h);x.lineTo(w,0);x.stroke();
const P=E.e.ku?.[E.kk]||KU0(),f=kurvF(P);x.strokeStyle=KUK.find(q=>q[0]===E.kk)[2];x.lineWidth=2.5;x.beginPath();for(let i=0;i<=100;i++)x.lineTo(i/100*w,h-f(i/100)*h);x.stroke();x.fillStyle='#fff';P.forEach(([a,b],i)=>{x.beginPath();x.arc(a*w,h-b*h,KUV?.n===i?8:6,0,7);x.fill()})}
/* ausserhalb gemerkt, weil das Bedienfeld nach jedem Loslassen neu aufgebaut wird */
let KUTIPP=null;
function kurvAn(){const c=$('#kuv');if(!c)return;const E=ED,ort=x=>{const r=c.getBoundingClientRect();return[(x.clientX-r.left)/r.width,1-(x.clientY-r.top)/r.height]};
c.onpointerdown=x=>{c.setPointerCapture(x.pointerId);const[a,b]=ort(x),k=E.e.ku||={},P=k[E.kk]||=KU0();let n=P.findIndex(q=>Math.hypot(q[0]-a,(q[1]-b)*.8)<.075);const nah=n<0?P.findIndex(q=>Math.abs(q[0]-a)<.05):-1;/* über oder unter einem Punkt angefasst: diesen nehmen, daneben hätte kein neuer Platz */if(nah>=0)n=nah;if(nah<0&&n>0&&n<P.length-1&&KUTIPP?.P===P&&KUTIPP.n===n&&x.timeStamp-KUTIPP.t<400){P.splice(n,1);KUTIPP=KUV=null;neu(2);merk();return}KUTIPP=nah<0?{P,n,t:x.timeStamp}:null;
if(n<0){const y=kurvF(P)(a);if(P.length>8||P.some(q=>Math.abs(q[0]-a)<.03))return;n=P.findIndex(q=>q[0]>a);if(n<0||!n)return;P.splice(n,0,[+a.toFixed(3),+(Math.abs(y-b)<.12?y:b).toFixed(3)])}KUV={n,P,x:a,y:b,p:[...P[n]]};neu(2)};
c.onpointermove=x=>{const K=KUV;if(!K)return;const[a,b]=ort(x),{P}=K;if(K.weg===undefined&&Math.hypot(a-K.x,b-K.y)<.012)return;K.weg=false;const n=K.n,l=n?P[n-1][0]+.03:0,r=n<P.length-1?P[n+1][0]-.03:1;P[n]=[+Math.max(l,Math.min(r,K.p[0]+a-K.x)).toFixed(3),+Math.max(0,Math.min(1,K.p[1]+b-K.y)).toFixed(3)];K.weg=n>0&&n<P.length-1&&(b<-.22||b>1.22);neu(2)};
c.onpointerup=c.onpointercancel=()=>{if(!KUV)return;if(KUV.weg)KUV.P.splice(KUV.n,1);KUV=null;pan();neu(2);merk()}}

/* ---- Horizont: die Richtung suchen, in der viele Kanten auf gemeinsamen Linien liegen ---- */
function gerade(k){const w=k.width,h=k.height,d=k.getContext('2d').getImageData(0,0,w,h).data,G=new Float32Array(w*h),T=[];for(let i=0;i<w*h;i++)G[i]=(.3*d[i*4]+.6*d[i*4+1]+.1*d[i*4+2]);
for(let y=2;y<h-2;y++)for(let x=2;x<w-2;x++){const i=y*w+x,gx=G[i-w+1]+2*G[i+1]+G[i+w+1]-G[i-w-1]-2*G[i-1]-G[i+w-1],gy=G[i+w-1]+2*G[i+w]+G[i+w+1]-G[i-w-1]-2*G[i-w]-G[i-w+1],m=Math.hypot(gx,gy);if(m<70)continue;const f=Math.atan2(-gx,gy)*180/Math.PI,q=((f+90)%180+180)%180-90;/* Richtung der Kante: 0 waagrecht */if(Math.abs(q)<19)T.push([x-w/2,y-h/2,q,Math.min(m,400),0]);else if(Math.abs(q)>71)T.push([x-w/2,y-h/2,q>0?q-90:q+90,Math.min(m,400)*.8,1])}
if(T.length<w*.4)return null;const N=Math.ceil(Math.hypot(w,h))+4,wert=t=>{const c=Math.cos(t*Math.PI/180),s=Math.sin(t*Math.PI/180),A=[new Float32Array(N),new Float32Array(N)];for(const[x,y,q,m,v]of T){if(Math.abs(q-t)>4)continue;const r=(v?x*c+y*s:y*c-x*s)+N/2;A[v][r|0]+=m}let S=0;for(const a of A)for(let i=1;i<N-1;i++){const q=a[i]+.5*(a[i-1]+a[i+1]);S+=q*q}return S};
const W=[];for(let t=-15;t<=15;t+=.5)W.push([t,wert(t)]);const best=W.reduce((a,b)=>b[1]>a[1]?b:a),med=W.map(q=>q[1]).sort((a,b)=>a-b)[W.length>>1];if(best[1]<med*1.8)return null;let b=best;for(let t=best[0]-.5;t<=best[0]+.5;t+=.1){const v=wert(t);if(v>b[1])b=[t,v]}return Math.abs(b[0])>14.5?null:b[0]}

/* ---- Look: was ein eigener Filter umfasst und was «Werte kopieren» überträgt ---- */
const LOOK=['a','fi','fs','hm','ku'],lookV=e=>{const o={};for(const k of LOOK)if(e[k]!==undefined)o[k]=kop(e[k]);return o},lookS=(e,l)=>{for(const k of LOOK)delete e[k];delete e.es;delete e.ek;Object.assign(e,{a:{},fi:0,fs:100},kop(l))};
const kurvLeer=k=>!k||Object.values(k).every(P=>JSON.stringify(P)==='[[0,0],[1,1]]'),hmLeer=h=>!h||h.flat().every(v=>!v),/* Leuchten steht ohne Eintrag auf 100, 0 ist also auch eine Änderung */aL=a=>Object.entries(a||{}).filter(([k,v])=>k==='hd'?v!==100:v),lookLeer=e=>!e.fi&&!aL(e.a).length&&hmLeer(e.hm)&&kurvLeer(e.ku);
const lookT=l=>JSON.stringify([aL(l.a).sort(),l.fi||0,l.fi?l.fs:0,hmLeer(l.hm)?0:l.hm,kurvLeer(l.ku)?0:l.ku]),eigF=e=>{const t=lookT(e),p=(f,s)=>!!f&&lookT(lookMix(f.l,s))===t;return e.es<100?p(EIN.fil[e.ek],e.es)?e.ek:-1:EIN.fil.findIndex(f=>p(f,100))};
/* Eigener Filter Nummer e.ek mit Stärke s (e.es): alle Werte rücken gegen neutral, bei der Kurve die Punkte gegen die Gerade */
function lookMix(l,s){if(s>=100)return l;const m=v=>Math.round(v*s/100)||0,p=(v,n)=>+(n+(v-n)*s/100).toFixed(3),o={...l,a:Object.fromEntries(Object.entries(l.a||{}).map(([k,v])=>[k,k==='hd'?100-m(100-v):m(v)]))};if(l.fi)o.fs=m(l.fs);if(l.hm)o.hm=l.hm.map(x=>x.map(m));if(l.ku)o.ku=Object.fromEntries(Object.entries(l.ku).map(([k,P])=>[k,P.map(([x,y],i)=>i&&i<P.length-1?[x,p(y,x)]:[p(x,i?1:0),p(y,i?1:0)])]));return o}
const nichtsE=e=>lookLeer(e)&&!e.m.length&&!e.r&&!e.sp&&!e.w&&!e.px&&!e.py&&!(e.re||[]).length&&!(e.be||[]).some(b=>hatW(b.a))&&e.c.w>.999&&e.c.h>.999&&!hatW(e.raw)&&!saumAn(e.su);

/* ---- Bedienfelder ---- */
const wzKn=(a,i,n,x='',k='')=>`<button class="kn ${k}" data-a="${a}" ${x}><span>${i}</span>${n}</button>`;
const PANW={
fa(E,e){const k=E.fk,h=FMI[k][1];return`<div class="zl mitte" style="gap:0">${FMI.map(([n,,f],i)=>`<button class="fa ${i===k?'an':''}" data-a="hmk" data-k="${i}" aria-label="${n}"><i style="background:${f}"></i>${e.hm?.[i]?.some(Boolean)?'<u></u>':''}</button>`).join('')}</div><div class="zl mitte">${FMA.map((n,i)=>`<button class="ch ${E.fm===i?'an':''}" data-a="hmm" data-k="${i}">${n}</button>`).join('')}</div>${rad('eh',-100,100,hmV(e,k,E.fm),{name:FMI[k][0]+', '+FMA[E.fm],farbe:E.fm===0?hsl(h-30)+','+hsl(h)+','+hsl(h+30):E.fm===1?'#8A8A90,'+hsl(h):hsl(h,60,25)+','+hsl(h,80,80)})}`},
ku(E,e){return`<div class="zl mitte">${KUK.map(([k,n])=>`<button class="ch ${E.kk===k?'an':''}" data-a="kuk" data-k="${k}">${n}</button>`).join('')}<button class="rund" data-a="kuz" aria-label="Kurve zurücksetzen" ${kurvLeer(e.ku&&{l:e.ku[E.kk]||KU0()})?'disabled style="opacity:.35"':''}>${ic('undo')}</button></div><canvas id="kuv" aria-label="Kurve. Antippen setzt einen Punkt, zweimal antippen entfernt ihn"></canvas>`},
be(E,e){const l=e.be||[],b=E.bs!==null&&l[E.bs];if(!b)return`<div class="zl mitte">${[['lin','verl'],['rad','kreis'],['pin','pinsel']].map(([k,i])=>wzKn('beneu',ic(i),BNAM[k],`data-k="${k}"`)).join('')}</div>${l.length?`<div class="zl">${l.map((q,i)=>`<button class="ch" data-a="bewa" data-k="${i}">${BNAM[q.k]} ${i+1}</button>`).join('')}</div>`:'<p class="eh">Nur einen Teil des Bildes heller, dunkler oder farbiger machen.</p>'}`;
return`<div class="zl sc">${BKN.map(k=>wzKn('bereg',b.a[k]||0,REG.find(r=>r[0]===k)[1],`data-k="${k}"`,(E.br===k?'an ':'')+(b.a[k]?'ge':''))).join('')}</div>${rad('eb',-100,100,b.a[E.br]||0,{name:REG.find(r=>r[0]===E.br)[1],farbe:TON[E.br]})}${b.k==='pin'?`<div class="regl"><span style="font-size:calc(14px*var(--k,1));font-weight:600">Dicke</span>${regler('ebg',20,300,E.bg)}</div>`:''}<div class="zl mitte">${b.k==='pin'?`<button class="ch ${E.bw_?'':'an'}" data-a="bemal" data-k="0">Malen</button><button class="ch ${E.bw_?'an':''}" data-a="bemal" data-k="1">Radieren</button>`:''}<button class="ch ${b.um?'an':''}" data-a="beum">Umkehren</button>${knopf('beweg','weg','Bereich löschen')}</div>`},
re(E,e){const n=(e.re||[]).length;return`<p class="eh">Flecken antippen oder überstreichen. Mit zwei Fingern vergrössern.</p><div class="regl"><span style="font-size:calc(14px*var(--k,1));font-weight:600">Grösse</span>${regler('erg',8,140,E.rg)}</div><div class="zl mitte"><button class="ch" data-a="reand" ${n?'':'disabled style="opacity:.4"'}>Andere Quelle</button><button class="ch" data-a="reweg" ${n?'':'disabled style="opacity:.4"'}>Letzte entfernen</button></div>`}};
const PANN={
fa(E,e){radAn('eh',v=>(v>0?'+':'')+v,v=>{e.hm||=FMI.map(()=>[0,0,0]);e.hm[E.fk][E.fm]=v;aend(E,'hm')})},ku(){kurvAn();requestAnimationFrame(kurvMal)},
be(E,e,q){const b=E.bs!==null&&e.be?.[E.bs];if(!b)return;radAn('eb',v=>(v>0?'+':'')+v,v=>{b.a[E.br]=v;const k=q.querySelector('.kn.an');k.firstElementChild.textContent=v;k.classList.toggle('ge',!!v);neu(2)});reglAn('ebg',v=>{E.bg=v;kringel(v)})},
re(E){reglAn('erg',v=>{E.rg=v;kringel(v)})}};
/* Grösse des Pinsels kurz zeigen */
function kringel(n){const E=ED,w=$('#wert'),p=n/1000*E.bw;w.hidden=false;w.innerHTML=`<i style="display:block;width:${p}px;height:${p}px;border-radius:50%;background:rgba(255,69,58,.7)"></i>`;clearTimeout(E.wt);E.wt=setTimeout(()=>w.hidden=true,700)}

/* ---- Finger auf dem Bild. ort gibt [u,v] von 0 bis 1, inv rechnet ins Original zurück ---- */
function wzAn(E,u,v,inv,H){const e=E.e,q=new DOMPoint(u*1000,v*H).matrixTransform(inv),s=Math.hypot(inv.a,inv.b),p=[+q.x.toFixed(1),+q.y.toFixed(1)];
if(E.t==='fa'){const x=E.roh.getContext('2d').getImageData(Math.max(0,Math.min(E.roh.width-5,u*E.roh.width-2)),Math.max(0,Math.min(E.roh.height-5,v*E.roh.height-2)),5,5).data,m=[0,0,0];for(let i=0;i<x.length;i++)if(i%4<3)m[i%4]+=x[i]/25;const h=farbtonV(...m);if(h===null)toast('Diese Stelle ist fast grau');else{const ab=f=>Math.min(Math.abs(h-f),360-Math.abs(h-f));E.fk=FMI.reduce((a,f,i)=>ab(f[1])<ab(FMI[a][1])?i:a,0);pan()}return{k:'nix'}}
if(E.t==='re'){E.reS={b:E.rg*s,p:[p]};neu(1);return{k:'re'}}
const b=E.bs!==null&&e.be?.[E.bs];if(!b)return null;if(b.k==='pin'){b.s.push({b:E.bg*s,p:[p],...(E.bw_?{w:1}:{})});E.mz=true;neu(2);return{k:'pin',b,s:b.s.at(-1)}}
const nah=34/E.bw*1000*s,ab=(x,y)=>Math.hypot(x-p[0],y-p[1]),start=kop(b);if(b.k==='lin'){const a=ab(...b.p),z=ab(...b.q);return{k:'lin',b,start,p,w:Math.min(a,z)>nah?'':a<z?'p':'q'}}
const a=ab(b.x+b.rx,b.y),z=ab(b.x,b.y+b.ry);return{k:'rad',b,start,p,w:Math.min(a,z)>nah?'':a<z?'rx':'ry'}}
function wzZug(E,g,punkte){const q=punkte.at(-1),b=g.b;if(g.k==='re'||g.k==='pin'){(g.k==='re'?E.reS:g.s).p.push(...punkte);neu(g.k==='re'?1:2);return}if(!b)return;const dx=q[0]-g.p[0],dy=q[1]-g.p[1],t=g.start;
if(b.k==='lin'){for(const k of['p','q'])if(!g.w||g.w===k)b[k]=[+(t[k][0]+dx).toFixed(1),+(t[k][1]+dy).toFixed(1)]}else if(!g.w){b.x=+(t.x+dx).toFixed(1);b.y=+(t.y+dy).toFixed(1)}else{const m=20*E.i.naturalWidth/1000;if(g.w==='rx')b.rx=Math.max(m,Math.round(t.rx+dx));else b.ry=Math.max(m,Math.round(t.ry+dy))}neu(2)}
function wzAus(E,g){E.mz=false;if(g.k==='re'){const s=E.reS;E.reS=null;if(g.ab){neu(1);return}/* Punkte ausdünnen und in die Lage des unverzerrten Originals rechnen */const l=[];for(const q of s.p){const n=entzerr(E.e,E.i,...q);if(!l.length||Math.hypot(n[0]-l.at(-1)[0],n[1]-l.at(-1)[1])>s.b*.15)l.push(n.map(v=>+v.toFixed(1)))}retusche({p:l,r:+(s.b/2).toFixed(1),n:0})}else if(g.k==='pin'){if(g.ab)g.b.s.splice(g.b.s.indexOf(g.s),1);neu(2)}}
/* Die Quelle wird im Bild mit den früheren Stellen gesucht, aber ohne Perspektive */
function retusche(s){const E=ED,re=E.e.re||=[],c=grund(E,3000);
const d=quelleZu(c,s,c.width/E.i.naturalWidth,s.n);if(!d){toast('Dafür ist daneben kein passendes Stück. Nimm einen kleineren Pinsel.');neu(1);return false}re.push({...s,d});pan();neu(3);merk();return true}

/* ---- Vergrössern mit zwei Fingern (ausser beim Zuschnitt). E.zo = Ausschnitt innerhalb von e.c, 0 bis 1 ---- */
function zoomZug(E,z,pts){const d=weite(pts)||1,[x,y]=mitte(pts),r=$('#bue').getBoundingClientRect(),w=Math.max(.12,Math.min(1,z.w*z.d/d)),u=(x-r.left-E.x)/E.bw,v=(y-r.top-E.y)/E.bh,k=(p,m)=>Math.max(0,Math.min(1-w,p-m*w));E.zo=w>.98?null:{x:k(z.px,u),y:k(z.py,v),w,h:w};neu(3)}
const wzZoom=(E,pts)=>{const o=E.zo||{x:0,y:0,w:1},[x,y]=mitte(pts),r=$('#bue').getBoundingClientRect(),u=(x-r.left-E.x)/E.bw,v=(y-r.top-E.y)/E.bh;return{k:'zoom',w:o.w,d:weite(pts)||1,px:o.x+u*o.w,py:o.y+v*o.w}};

/* ---- Denselben Look auf mehrere Bilder anwenden ---- */
let MEHR=null;
async function mehrAuf(l){l=l.filter(p=>!p.vid&&!p.frd);if(!l.length){toast('Dafür braucht es eigene Fotos');return}if(!glInit()){toast('Der Bildeditor braucht WebGL, das ist auf diesem Handy nicht verfügbar');return}
MEHR={l,w:[...(S.kop?[['Kopierte Werte',S.kop]]:[]),['Automatisch','auto'],...EIN.fil.map(f=>[f.n,f.l]),...FIL.map((f,i)=>[f[0],{a:{},fi:i,fs:100}]).slice(1)]};
blatt(`<h2>${mz(l.length,'Bild','Bilder')} gleich bearbeiten</h2><p class="in">Die Originale bleiben erhalten. Zuschnitt und Gezeichnetes werden nicht übertragen.</p><div class="mbr">${MEHR.w.map(([n],i)=>`<button class="fi" data-a="mbt" data-k="${i}"><canvas width="148" height="148"></canvas>${esc(n)}</button>`).join('')}</div>`);
try{const b=await colBild(l[0]),s=148/Math.min(b.width,b.height),k=cv(b.width*s,b.height*s);k.getContext('2d').drawImage(b,0,0,k.width,k.height);document.querySelectorAll('#blatt .mbr canvas').forEach((z,i)=>{const w=MEHR.w[i][1],e={...kop(LEER),...(w==='auto'?{a:autoW(k)}:w)},o=farbe(k,e,i===0,null,GL.c);z.getContext('2d',{willReadFrequently:true}).drawImage(o,(o.width-148)/2,(o.height-148)/2,148,148,0,0,148,148)})}catch(x){console.warn(x)}finally{if(!ED)glFrei()}}
async function mehrTu(w){const{l}=MEHR;MEHR=null;zuBl();if(laeuft)return;laeuft=true;const L=ladeAuf('Bilder werden bearbeitet'),fert=[];let fehl=0,knapp=0;try{for(const[n,p]of l.entries()){if(LA!==L)break;let Q=null;const wo=`Bild ${n+1} von ${l.length}`;ladePhase(wo);await warte(30);
try{const o=p.ed&&PM.get(p.orig)||p,e=kop(o!==p?p.ed:LEER),halt=()=>{if(LA!==L)throw Error('ab')};Q=await quelleE(o,L,e,halt,()=>ladePhase(wo),true);if(w==='auto')Object.assign(e.a,autoF(Q,e,Q.i));else lookS(e,w);let b;try{b=await rechneE(Q,e,halt)}catch(x){if(x.code!==507)throw x;/* Speicher knapp: was die grössere Fassung ergibt */const alt=altG(Q,e)>Q.kante;try{b=await rechneE(Q,e,halt,alt?'alt':'klein')}catch(y){halt();if(!Q.nurKlein)throw y;b=await rechneE(Q,e,halt,'klein')}knapp++}if(LA!==L)break;ladePhase(wo+' wird gesichert');fert.push(await sendE(p,o,e,false,b));if(o.raw)RC=null}catch(x){if(LA!==L)break;console.warn(x);fehl++}finally{aufnahmeZu(Q);leerC(Q?.i);leerC(Q?.gm?.c)}}
const neu_=await eintragE(fert);fertig();speicherFrei();if(LA===L)ladeZu();const nn=neu_.filter(q=>q);toast(nn.length?`${mz(nn.length,'Bild','Bilder')} bearbeitet`+(fehl?`, ${fehl} nicht möglich`:'')+(knapp?`, ${knapp} wegen knappem Speicher kleiner oder ohne HDR`:'')+(fert.some(q=>q.ohneHdr)?', ein Teil ohne HDR':''):'Kein Bild konnte bearbeitet werden',nn.length&&fert.every(q=>!q.s)?'Rückgängig':'',()=>wegE(nn))}finally{laeuft=false;if(LA===L)ladeZu()}}
async function wegE(l){const s=l.filter(p=>p.srv),h=l.filter(p=>!p.srv);if(s.length)try{await imTu('papierkorb',{ids:s.map(p=>p.id)})}catch(e){toast(e.message);return false}if(h.length&&!await tu('eigenesWeg',h))return false;for(const p of l){P.splice(P.indexOf(p),1);PM.delete(p.id)}cAlle=null;if(!B)zeig(true);return true}

Object.assign(A,{
elage(x){ED.lage=x.dataset.k;pan();rollAn()},
eger(){const E=ED,e=E.e,[fw,fh]=mass(e,E.i),W=Math.min(700,700*fw/fh),g=gerade(geo({...e,w:0},basis(E,1600),W,W*fh/fw,VOLL));if(g===null){toast('Keine klare Linie gefunden, bitte von Hand neigen');return}e.w=Math.round(-g*2)/2||0;E.lage='w';pan();neu(3);merk();toast(e.w?`Um ${Math.abs(e.w).toFixed(1).replace('.',',')}° gerade gerichtet`:'Das Bild ist schon gerade')},
hmk(x){ED.fk=+x.dataset.k;pan()},hmm(x){ED.fm=+x.dataset.k;pan()},
kuk(x){ED.kk=x.dataset.k;pan()},kuz(){delete ED.e.ku[ED.kk];if(!Object.keys(ED.e.ku).length)delete ED.e.ku;pan();neu(2);merk()},
beneu(x){const E=ED,e=E.e,H=1000*E.bh/E.bw,inv=mat(e,E.i,1000,E.c).inverse(),o=(u,v)=>{const q=new DOMPoint(u*1000,v*H).matrixTransform(inv);return[+q.x.toFixed(1),+q.y.toFixed(1)]},s=Math.hypot(inv.a,inv.b),k=x.dataset.k,b={k,a:{}};if(k==='lin'){b.p=o(.5,.12);b.q=o(.5,.55)}else if(k==='rad'){[b.x,b.y]=o(.5,.5);b.rx=b.ry=Math.round(280*Math.min(1,H/1000)*s)}else b.s=[];(e.be||=[]).push(b);E.bs=e.be.length-1;E.br='ex';E.bw_=false;pan();neu(2);merk()},
bewa(x){ED.bs=+x.dataset.k;pan();neu(2)},bezu(){ED.bs=null;pan();neu(2)},bereg(x){ED.br=x.dataset.k;pan();rollAn()},bemal(x){ED.bw_=x.dataset.k==='1';pan()},beum(){const b=ED.e.be[ED.bs];b.um=b.um?0:1;pan();neu(2);merk()},beweg(){ED.e.be.splice(ED.bs,1);ED.bs=null;pan();neu(2);merk()},
reweg(){ED.e.re.pop();pan();neu(3);merk()},reand(){const re=ED.e.re,alt=re.pop(),s={...alt,n:(alt.n+1)%6};delete s.d;/* ohne passende Stelle bleibt die bisherige */if(!retusche(s))re.push(alt)},
efeig(x){lookS(ED.e,EIN.fil[+x.dataset.k].l);ED.e.es=100;ED.e.ek=+x.dataset.k;pan();neu(4);merk()},
efsich(){blatt('<h2>Filter sichern</h2><p class="in">Er enthält Regler, Filter, Farben und Kurve und steht dann bei allen Bildern bereit.</p><form class="in" data-f="efn" style="display:flex;gap:8px"><input type="text" id="efn" aria-label="Name" placeholder="Name" maxlength="24" autocomplete="off"><button class="pill pri">Sichern</button></form>');$('#efn').focus()},
efmehr(){blatt(`<div class="liste"><button data-a="efum">${ic('stift')}Umbenennen</button><button data-a="efweg">${ic('weg')}Löschen</button></div>`)},
efum(){const i=eigF(ED.e);if(i<0)return;blatt(`<h2>Filter umbenennen</h2><form class="in" data-f="efn" data-k="${i}" style="display:flex;gap:8px"><input type="text" id="efn" aria-label="Name" maxlength="24" autocomplete="off" value="${esc(EIN.fil[i].n)}"><button class="pill pri">Sichern</button></form>`);$('#efn').focus()},
efweg(){const i=eigF(ED.e);if(i<0)return;zuBl();const[f]=EIN.fil.splice(i,1);speichern();pan();toast(`«${f.n}» gelöscht`,'Rückgängig',()=>{EIN.fil.splice(i,0,f);speichern();if(ED?.t==='fi')pan()})},
mban(){const l=ERST;mehrAuf(l)},mbt(x){mehrTu(MEHR.w[+x.dataset.k][1])}});
document.addEventListener('submit',x=>{if(x.target.dataset.f!=='efn')return;x.preventDefault();const n=$('#efn').value.trim(),k=x.target.dataset.k;if(!n)return;if(k!==undefined)EIN.fil[+k].n=n;else {EIN.fil.push({n,l:lookV(ED.e)});ED.e.es=100;ED.e.ek=EIN.fil.length-1}zuBl();speichern();if(ED)pan();if(k===undefined)toast(`«${n}» gesichert`)});
const rollAn=()=>{const a=$('#pan .sc .an:not([data-a=eauto],[data-a=esaum])'),z=$('#pan .sc');if(a)zurMitte(z,a)};
