const {chromium}=require('playwright');
const stub=(cut)=>`window.SimonAndroid={requestPermission(k,id){setTimeout(()=>window.__simonPerm(id,'granted'),50)},listApps(){return '[]'},appIcon(){return ''},launchApp(){},isDefaultHome(){return true},setVoiceStyle(){},getContacts(){return '[]'},notify(){},getBattery(){return JSON.stringify({level:80,charging:false})},listen(){},stopListening(){},speak(){},stopSpeaking(){},call(){},openUrl(){},getCutout(){return '${cut}'},httpGet(){}};`;
(async()=>{const b=await chromium.launch();
const cases=[['punch-center',{width:393,height:851},'{"l":176,"t":12,"w":40,"h":40,"dpr":1}'],['corner-hole',{width:393,height:851},'{"l":330,"t":14,"w":36,"h":36,"dpr":1}'],['tablet-nocut',{width:1280,height:800},'{}'],['tall',{width:360,height:900},'{}']];
for(const [n,vp,cut] of cases){
 const c=await b.newContext({viewport:vp,hasTouch:true});const p=await c.newPage();const errs=[];p.on('pageerror',e=>errs.push(e.message));await p.addInitScript(stub(cut));
 await p.goto('file:///tmp/claude-0/-home-claude/5bf94cc7-00cb-5dad-85c0-9a7005cd99f8/scratchpad/t/test.html');await p.waitForTimeout(700);
 await p.evaluate(()=>{__t.unlock(true);Object.keys(__t.S.perms).forEach(k=>__t.S.perms[k]=true);document.querySelector('#setup').classList.remove('on')});
 await p.waitForTimeout(400);await p.screenshot({path:'fit-'+n+'.png'});
 const g=await p.evaluate(()=>{const ph=document.querySelector('#phone').getBoundingClientRect(),i=document.querySelector('#island').getBoundingClientRect();return{phone:[ph.left,ph.top,ph.width,ph.height].map(Math.round),island:[i.left,i.top,i.width,i.height].map(Math.round)}});
 console.log(n,JSON.stringify(g),'errors',JSON.stringify(errs));await c.close()}
await b.close()})();
