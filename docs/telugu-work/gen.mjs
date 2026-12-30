import fs from 'fs';
const [,,dir,root]=process.argv,p=root+'/src/main/resources/static/',src=fs.readFileSync(p+'labels.js','utf8');
const L=new Function(src+';return LABELS')(),nl=src.includes('\r\n')?'\r\n':'\n';
const rows=f=>fs.readFileSync(`${dir}/${f}.txt`,'utf8').split(/\r?\n/).filter(Boolean).map(l=>l.split('|'));
const te={...L.te},en={};
for(const f of ['1','2'])for(const [k,...v] of rows(f))te[k]=v.join('|');
for(const [k,e,t] of rows('new')){en[k]=e;te[k]=t}
const all={...L.en,...en},ph=s=>(s.match(/\{\w+}/g)||[]).sort().join();
for(const k in all)if(!te[k])console.log('MISSING',k);
for(const k in te)if(!all[k])console.log('UNKNOWN',k);else if(ph(te[k])!==ph(all[k]))console.log('PLACE',k,ph(all[k]),'/',ph(te[k]));
for(const k in en)if(L.en[k])console.log('TWICE',k);
console.log(Object.keys(all).length,Object.keys(te).length);
fs.writeFileSync(dir+'/te.json',JSON.stringify(te));fs.writeFileSync(dir+'/en-new.json',JSON.stringify(en));
