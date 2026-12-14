#!/usr/bin/env node
"use strict";

// Read-only latest-index audit. No deep-history crawl and no Canonical/Training writes.
// Each provider is inspected independently; a short source does not block another.
const fs = require("node:fs/promises");
const path = require("node:path");
const crypto = require("node:crypto");
const { chromium } = require("playwright");

const OUT = path.resolve("pagination-probe");
const ROOTS = ["xskt.com.vn", "xosominhngoc.net.vn", "minhchinh.com"];
const PRODUCTS = [
  {id:"MEGA_6_45", xskt:"https://xskt.com.vn/xsmega645/200-ngay", mn:"https://xosominhngoc.net.vn/kqxs-mega-645", mc:"https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-mega-645.html"},
  {id:"POWER_6_55", xskt:"https://xskt.com.vn/xspower/200-ngay", mn:"https://xosominhngoc.net.vn/kqxs-power-655", mc:"https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-power-655.html"},
  {id:"MAX_3D", xskt:"https://xskt.com.vn/xsmax3d/200-ngay", mn:"https://xosominhngoc.net.vn/kqxs-max3d", mc:"https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-max-3d.html"},
  {id:"MAX_3D_PRO", xskt:"https://xskt.com.vn/xsmax3dpro/200-ngay", mn:"https://xosominhngoc.net.vn/kqxs-max3d-pro", mc:"https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-max3d-pro.html"},
  {id:"LOTTO_5_35", xskt:"https://xskt.com.vn/xslotto-5-35/200-ngay", mn:"https://xosominhngoc.net.vn/kqxs-lotto-535", mc:"https://www.minhchinh.com/truc-tiep-xo-so-tu-chon-lotto-5-35.html"}
];
function allowed(host) { host=String(host||"").toLowerCase(); return ROOTS.some(root=>host===root||host.endsWith("."+root)); }
function safeUrl(value) {
  try { const u=new URL(value); for(const k of [...u.searchParams.keys()]) if(/token|auth|secret|password|session|cookie|signature/i.test(k)) u.searchParams.set(k,"[REDACTED]"); return u.toString(); }
  catch { return String(value).slice(0,2000); }
}
function sha256(b) { return crypto.createHash("sha256").update(b).digest("hex"); }

async function inspect(browser, source, product) {
  const url=product[source.key];
  const label=source.key+"_"+product.id.toLowerCase();
  const context=await browser.newContext({viewport:{width:1440,height:1000}});
  const page=await context.newPage();
  await page.route("**/*", route => {
    let host=""; try { host=new URL(route.request().url()).hostname; } catch {}
    return allowed(host) ? route.continue() : route.abort("blockedbyclient");
  });
  const requests=[], responses=[];
  page.on("request", req => {
    if(!allowed(new URL(req.url()).hostname)) return;
    requests.push({method:req.method(),type:req.resourceType(),url:safeUrl(req.url())});
  });
  page.on("response", res => {
    if(!allowed(new URL(res.url()).hostname)) return;
    responses.push({url:safeUrl(res.url()),status:res.status(),type:res.request().resourceType()});
  });
  const out={source:source.name,productId:product.id,indexUrl:url,requestedAt:new Date().toISOString(),target:200};
  try {
    const nav=await page.goto(url,{waitUntil:"domcontentloaded",timeout:60000});
    out.httpStatus=nav?nav.status():null;
    await page.waitForTimeout(1800);
    const extracted=await page.evaluate(() => {
      const natural=s=>/^\d{1,8}$/.test(String(s||"").trim()) && BigInt(String(s).trim())>0n;
      const nodes=[...document.querySelectorAll("table, .box-ketqua, article, li, .result, .ketqua")];
      const seen=new Set(), records=[];
      for(const node of nodes) {
        const text=(node.innerText||node.textContent||"").replace(/\s+/g," ").trim();
        if(!text || text.length>12000) continue;
        const idMatches=[...text.matchAll(/(?:Kỳ\s*(?:mở\s*thưởng|MT)\s*:\s*)#?\s*(\d{1,8})/gi)];
        for(const m of idMatches) {
          const drawId=m[1];
          if(!natural(drawId)) continue;
          const key=drawId+"|"+text.slice(0,180);
          if(seen.has(key)) continue;
          seen.add(key);
          const date=(text.match(/\b(\d{1,2}[/-]\d{1,2}[/-]\d{4})\b/)||[])[1]||null;
          const session=(text.match(/\b(13h|21h|13:00|21:00)\b/i)||[])[1]||null;
          records.push({drawId,date,session,evidence:text.slice(0,500)});
        }
      }
      // A fallback captures provider issue links when their visible label contains a natural ID.
      for(const a of document.querySelectorAll("a[href]")) {
        const label=(a.innerText||a.textContent||"").trim();
        const m=label.match(/^#?\s*(\d{1,8})(?:\s|$)/);
        if(!m || !natural(m[1])) continue;
        const href=a.href||"";
        const date=(href.match(/(?:ngay-|\/)(\d{1,2})-(\d{1,2})-(\d{4})/i)||[]);
        const key=m[1]+"|"+href;
        if(seen.has(key)) continue;
        seen.add(key);
        records.push({drawId:m[1],date:date.length?date.slice(1).join("-"):null,session:null,evidence:label+" "+href});
      }
      const unique=new Map();
      for(const r of records) if(!unique.has(r.drawId)) unique.set(r.drawId,r);
      return {title:document.title,records:[...unique.values()],bodyTextLength:(document.body?.innerText||"").length};
    });
    const html=await page.content();
    const rawPath=label+".html";
    await fs.writeFile(path.join(OUT,rawPath),html);
    out.title=extracted.title;
    out.candidateDrawIds=extracted.records.slice(0,200);
    out.uniqueCandidateCount=extracted.records.length;
    out.targetReached=extracted.records.length>=200;
    out.rawHtml={file:rawPath,bytes:Buffer.byteLength(html),sha256:sha256(Buffer.from(html))};
    out.requests=requests;
    out.responses=responses;
  } catch(e) { out.error=String(e&&e.stack||e).slice(0,1200); out.requests=requests; out.responses=responses; }
  await fs.writeFile(path.join(OUT,label+".json"),JSON.stringify(out,null,2)+"\n");
  await context.close();
  return out;
}

async function main() {
  await fs.mkdir(OUT,{recursive:true});
  const browser=await chromium.launch({headless:true,args:["--no-sandbox"]});
  const sources=[
    {key:"xskt",name:"XSKT_COM_VN"},
    {key:"mn",name:"MINH_NGOC_NET_VN"},
    {key:"mc",name:"MINH_CHINH"}
  ];
  const report={
    scope:"LATEST_VISIBLE_INDEX_ONLY",
    targetDrawsPerProductSource:200,
    deepHistoryPaginationRequired:false,
    capturedAt:new Date().toISOString(),
    policy:"Inspect each approved source independently. Keep every available valid candidate up to 200; do not wait for other sources. Candidate extraction is evidence only; Android parser and 2-of-3 verifier remain the admission authority.",
    results:[]
  };
  try {
    for(const source of sources) for(const product of PRODUCTS) {
      const result=await inspect(browser,source,product);
      report.results.push({
        source:result.source,productId:result.productId,httpStatus:result.httpStatus||null,
        candidateCount:result.uniqueCandidateCount||0,targetReached:!!result.targetReached,
        drawIds:(result.candidateDrawIds||[]).map(x=>x.drawId),
        rawHtml:result.rawHtml||null,error:result.error||null
      });
    }
  } finally { await browser.close(); }
  await fs.writeFile(path.join(OUT,"manifest.json"),JSON.stringify(report,null,2)+"\n");
  console.log(JSON.stringify(report,null,2));
}
main().catch(async e=>{ await fs.mkdir(OUT,{recursive:true}); await fs.writeFile(path.join(OUT,"fatal-error.txt"),String(e&&e.stack||e)+"\n"); console.error(e); process.exitCode=1; });
