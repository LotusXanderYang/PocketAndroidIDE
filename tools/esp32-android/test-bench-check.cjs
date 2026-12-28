// Offline checks for the exact analyzer delivered to the phone. No packages or network.
const fs=require("node:fs"),vm=require("node:vm"),path=require("node:path"),assert=require("node:assert/strict");
const html=fs.readFileSync(process.argv[2] || path.join(__dirname,"S3Bench-Check.html"),"utf8");
const scripts=[...html.matchAll(/<script[^>]*>([\s\S]*?)<\/script>/g)].map(m=>m[1]);
assert.equal(scripts.length,2);
const analyze=vm.runInNewContext(scripts[0]+"\nanalyze");
new vm.Script(scripts[1]);
const id="1020304050";
const header=t=>"S3Bench id="+id+" C17=OK timer=OK ticks="+t+" heap=137500";
const lines=[header(42),"pong",header(117)];
function value(i){const n=i%100;return n<50?n*2:(100-n)*2;}
for(let i=49;i<299;i++)lines.push("red:"+value(i)+" green:"+value(i+33)+" blue:"+value(i+66));
const log=lines.join("\r\n")+"\r\n";
const normal=analyze(log,id);
assert.equal(normal.state,"good");
assert.equal(normal.points.length,200);
assert.equal(normal.rows.length,5);
assert.equal(analyze(lines.map(s=>"[01:02:03.456] "+s).join("\n"),id).state,"good");
assert.equal(analyze(log,"").state,"wait");
assert.equal(analyze(log,"000").state,"bad");
assert.equal(analyze(log.replace(id,"123"),id).state,"bad");
assert.equal(analyze(log.replace("C17=OK","C17=FAIL"),id).state,"bad");
assert.equal(analyze(log.replace("timer=OK","timer=FAIL"),id).state,"bad");
assert.equal(analyze(log.replace("ticks=117","ticks=1"),id).state,"bad");
assert.equal(analyze(log.replace("ticks=117","ticks=42"),id).state,"wait");
assert.equal(analyze(log.replace("pong","ping"),id).state,"wait");
assert.equal(analyze(log.replace("red:98","red:99"),id).state,"bad");
assert.equal(analyze(lines.slice(0,12).join("\n"),id).state,"wait");
assert.equal(analyze(lines.slice(0,13).join("\n"),id).state,"good");
assert.equal(analyze("<script>untouched</script>\x00",id).state,"wait");
assert.equal(analyze("",id).state,"wait");
console.log("S3Bench offline analyzer: 17 synthetic log checks passed, both scripts parsed");

// Test file selection and stale reads without a browser, real logs or device access.
async function exercisePage(){
  const nodes={};
  const canvas={clearRect(){},beginPath(){},moveTo(){},lineTo(){},stroke(){}};
  const element=()=>({value:"",append(){},getContext:()=>canvas});
  const document={getElementById:key=>nodes[key]??=element(),createElement:element};
  vm.runInNewContext(scripts.join("\n"),{document});
  nodes.id.value=id;
  nodes.file.files=[{size:log.length,text:async()=>log}];
  await nodes.file.onchange();
  assert.equal(nodes.chart.hidden,false);
  assert.equal(nodes.status.className,"good");
  nodes.id.value="invalid";
  nodes.id.onchange();
  assert.equal(nodes.chart.hidden,true);
  nodes.id.value="123";
  nodes.id.onchange();
  assert.equal(nodes.status.className,"bad");
  nodes.file.files=[{size:4194304}];
  await nodes.file.onchange();
  assert.match(nodes.status.textContent,/2 MiB/);
  let finish;
  nodes.file.files=[{size:100,text:()=>new Promise(resolve=>{finish=resolve;})}];
  const reading=nodes.file.onchange();
  nodes.reset.onclick();
  finish(log);
  await reading;
  assert.equal(nodes.chart.hidden,true);
  assert.equal(nodes.id.value,"");
  assert.equal(nodes.status.textContent,"等待选择日志");
  console.log("S3Bench page handlers: 8 simulated UI checks passed");
}
exercisePage().catch(error=>{console.error(error);process.exitCode=1;});
