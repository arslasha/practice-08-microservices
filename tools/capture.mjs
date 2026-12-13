import fs from 'node:fs';
import {setTimeout as wait} from 'node:timers/promises';
import {pathToFileURL} from 'node:url';
import {resolve} from 'node:path';
const profile=process.argv[2];
for(let i=0;i<80 && !fs.existsSync(profile+'/DevToolsActivePort');i++)await wait(150);
let port=fs.readFileSync(profile+'/DevToolsActivePort','utf8').split('\n')[0];
let pages=await (await fetch('http://127.0.0.1:'+port+'/json/list')).json();
const ws=new WebSocket(pages.find(x=>x.type==='page').webSocketDebuggerUrl);
await new Promise(r=>ws.onopen=r);
let counter=0, callbacks={};
ws.onmessage=({data})=>{const m=JSON.parse(data);if(m.id)callbacks[m.id](m.result)};
function cmd(method,params={}){return new Promise(r=>{let id=++counter;callbacks[id]=r;ws.send(JSON.stringify({id,method,params}))})}
async function js(expression){let r=await cmd('Runtime.evaluate',{expression,returnByValue:true,awaitPromise:true});if(r.exceptionDetails)throw Error(r.exceptionDetails.exception.description);return r.result.value}
const titles=['Каталог и авторизация','Регистрация заказа','Маршрут доставки','События заказа',
  'Состояние контейнеров','Путь одного запроса','Повтор через RabbitMQ','Отказ и восстановление','Курс','Minikube'];
await cmd('Emulation.setDeviceMetricsOverride',{width:1070,height:260,deviceScaleFactor:1.5,mobile:false});
async function capture(file){
  await wait(180);
  const height=await js('Math.ceil(document.body.getBoundingClientRect().height)');
  const {data}=await cmd('Page.captureScreenshot',{captureBeyondViewport:true,clip:{x:0,y:0,width:1070,height,scale:1}});
  fs.writeFileSync(file,Buffer.from(data,'base64'));
  console.log(file,height);
}
await cmd('Page.navigate',{url:pathToFileURL(resolve('tools/architecture.html')).href});
await wait(300);
await capture('architecture.png');
for(const file of fs.readdirSync('evidence').filter(f=>/^\d\d-.*\.txt$/.test(f))){
  const txt=fs.readFileSync('evidence/'+file,'utf8').trimEnd();
  const id=file.slice(0,2);
  const template=`<!doctype html><meta charset="utf-8"><style>
    *{box-sizing:border-box}
    body{margin:0;background:#112a3c;color:#f0f7ff;font:19px/1.53 Menlo,monospace}
    header{background:#e8f0f7;color:#17374e;display:flex;align-items:center;justify-content:space-between;padding:18px 30px}
    strong{font:650 25px system-ui}pre{padding:24px 30px;margin:0;font:inherit;white-space:pre-wrap;overflow-wrap:anywhere;tab-size:17}
    span{display:block} .ok{color:#86ecd1}.warn{color:#ffbd83}
    </style><header><strong>${titles[Number(id)-1]}</strong>evidence / ${file}</header><pre></pre>`;
  await js(`document.open();document.write(${JSON.stringify(template)});document.close();
    for(const line of ${JSON.stringify(txt.split('\n'))}){
      const el=document.createElement('span');
      el.textContent=line||' ';
      el.className=/503|401|WARN|OPEN$/.test(line)?'warn':/HTTP 20|ACK queue|DELIVERED_SUCCESS|healthy|CLOSED$|Running/.test(line)?'ok':'';
      document.querySelector('pre').append(el);
    }`);
  await capture('screenshots/'+file.replace('.txt','.png'));
}
ws.close();
