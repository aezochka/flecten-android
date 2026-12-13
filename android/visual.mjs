import { chromium } from "@playwright/test";
import { spawn } from "node:child_process";
import { createInterface } from "node:readline";
import { mkdtempSync, mkdirSync, readFileSync, rmSync } from "node:fs";
import { resolve } from "node:path";
const home = mkdtempSync("/tmp/flecten-ui-");
const cwd = home + "/profile/projectless";
mkdirSync(cwd, { recursive: true });
const browser = await chromium.launch({executablePath: process.env.CHROME});
const page = await browser.newPage({viewport:{width:360,height:720},hasTouch:true,isMobile:true,locale:"ru-RU"});
page.setDefaultTimeout(6000);
const child = spawn("bun", ["run",resolve("android/build/agent.js")],{cwd:home,env:{PATH:process.env.PATH,HOME:home,TMPDIR:home,FLECTEN_PROFILE:home+"/profile",FLECTEN_CWD:cwd,FLECTEN_PROJECTLESS:"1",FLECTEN_PROMPTS_DIR:resolve("prompts"),FLECTEN_ANDROID:"1",DO_NOT_TRACK:"1"}});
child.stderr.pipe(process.stderr);
try {
  page.on("pageerror", e => console.error("pageerror",e.message));
  page.on("console",e=> {if(e.type()==="error") console.log(e.text().slice(0,200))});
  await page.route("**/*",route=>{
    const url = new URL(route.request().url());
    if (url.origin!=="https://appassets.androidplatform.net") return route.abort();
    const path = url.pathname;
    if(path==="/index.html") return route.fulfill({ contentType:"text/html",body:readFileSync("ui/dist/index.html","utf8").replace("</title>",'</title><script src="./preload.js"></script><link rel="stylesheet" href="./mobile.css">')});
    return route.fulfill({path:(["/mobile.css","/preload.js"].includes(path)?"android":"ui/dist")+path});
  });
  await page.exposeFunction("nativeSend", data => {
    const packet=JSON.parse(data);
    if(packet.method==="agent") child.stdin.write(JSON.stringify(packet.value)+"\n");
  });
  await page.goto("https://appassets.androidplatform.net/index.html");
  await page.evaluate(()=>{
    const pair = new MessageChannel();
    window.nativePort=pair.port1;
    pair.port1.onmessage=e=>window.nativeSend(e.data);
    window.dispatchEvent(new MessageEvent("message",{data:"flecten.android",ports:[pair.port2]}));
  });
  createInterface({input:child.stdout}).on("line",line=>{console.log(JSON.parse(line).type,JSON.parse(line).code || ""); return page.evaluate(line=>window.nativePort.postMessage(line),line).catch(()=>{});});
  async function shot(name) {
    await page.waitForTimeout(600);
    await page.screenshot({path:"/tmp/fl-"+name+".png"});
    console.log(name,(await page.locator("body").innerText()).slice(0,160));
  }
  await shot("initial");
  await page.locator(".ob-ghost").first().waitFor({timeout:20000});
  if(await page.locator(".ob-ghost").count()){
  await shot("setup");
  await page.locator(".ob-ghost").first().click();
  for(let i=0;i<2;i++) {
    await page.waitForTimeout(450);
    if(!await page.locator(".onboarding").count())break;
    await shot("stage"+i);
    await page.locator(".onboarding .ob-primary").first().click();
  }
  }
  await shot("phone");
  await page.locator(".tb-left .tb-btn").last().click();
  await shot("settings");
  await page.keyboard.press("Escape");
  for (const [width,height] of [[1480,940],[1180,640]]) {
    await page.setViewportSize({width,height});
    await shot(width);
  }
} finally {
  child.stdin.end();
  await browser.close();
  rmSync(home,{recursive:true,force:true});
}
