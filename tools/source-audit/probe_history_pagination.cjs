#!/usr/bin/env node
"use strict";

// Read-only browser probe: records real network requests made by approved providers.
// It does not write Canonical History, Data Pool, Feature Store, or AI Training.
const fs = require("node:fs/promises");
const path = require("node:path");
const crypto = require("node:crypto");
const { chromium } = require("playwright");

const OUT = path.resolve("pagination-probe");
const USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
const ROOTS = ["xskt.com.vn", "xosominhngoc.net.vn", "minhchinh.com"];

const PRODUCTS = [
  {id:"MEGA_6_45", name:"Mega 6/45", xskt:"https://xskt.com.vn/xsmega645/200-ngay", mn:"https://xosominhngoc.net.vn/kqxs-mega-645", slug:"kqxs-mega-645"},
  {id:"POWER_6_55", name:"Power 6/55", xskt:"https://xskt.com.vn/xspower/200-ngay", mn:"https://xosominhngoc.net.vn/kqxs-power-655", slug:"kqxs-power-655"},
  {id:"MAX_3D", name:"Max 3D", xskt:"https://xskt.com.vn/xsmax3d/200-ngay", mn:"https://xosominhngoc.net.vn/kqxs-max3d", slug:"kqxs-max3d"},
  {id:"MAX_3D_PRO", name:"Max 3D Pro", xskt:"https://xskt.com.vn/xsmax3dpro/200-ngay", mn:"https://xosominhngoc.net.vn/kqxs-max3d-pro", slug:"kqxs-max3d-pro"},
  {id:"LOTTO_5_35", name:"Lotto 5/35", xskt:"https://xskt.com.vn/xslotto-5-35/200-ngay", mn:"https://xosominhngoc.net.vn/kqxs-lotto-535", slug:"kqxs-lotto-535"}
];

function allowed(host) {
  host = String(host || "").toLowerCase();
  return ROOTS.some(root => host === root || host.endsWith("." + root));
}
function cleanUrl(value) {
  try {
    const u = new URL(value);
    for (const key of [...u.searchParams.keys()]) {
      if (/(token|auth|secret|password|session|cookie|signature)/i.test(key)) u.searchParams.set(key, "[REDACTED]");
    }
    return u.toString();
  } catch { return String(value).slice(0, 2000); }
}
function cleanPost(value) {
  if (!value) return null;
  const raw = String(value).slice(0, 8000);
  try {
    const obj = JSON.parse(raw);
    const walk = v => {
      if (Array.isArray(v)) return v.map(walk);
      if (v && typeof v === "object") {
        const out = {};
        for (const [k, x] of Object.entries(v)) out[k] = /(token|auth|secret|password|session|cookie|signature)/i.test(k) ? "[REDACTED]" : walk(x);
        return out;
      }
      return v;
    };
    return JSON.stringify(walk(obj));
  } catch {
    return raw.replace(/((?:token|auth|secret|password|session|cookie|signature)[^=&:\s]*[=:]\s*)[^&\s]*/ig, "$1[REDACTED]");
  }
}
function safeHeaders(h) {
  const keep = new Set(["accept","content-type","x-requested-with","origin","referer","user-agent","sec-fetch-mode","sec-fetch-site"]);
  const out = {};
  for (const [k,v] of Object.entries(h || {})) if (keep.has(k.toLowerCase())) out[k.toLowerCase()] = String(v).slice(0,1000);
  return out;
}
function relevant(req) {
  try {
    const u = new URL(req.url());
    return allowed(u.hostname) && ["document","xhr","fetch","script"].includes(req.resourceType());
  } catch { return false; }
}
async function initPage(browser, label) {
  const context = await browser.newContext({userAgent:USER_AGENT, viewport:{width:1440,height:1000}});
  const page = await context.newPage();
  await page.route("**/*", route => {
    let host = "";
    try { host = new URL(route.request().url()).hostname; } catch {}
    return allowed(host) ? route.continue() : route.abort("blockedbyclient");
  });
  const requests = [];
  const responses = [];
  const tasks = [];
  page.on("request", req => {
    if (!relevant(req)) return;
    requests.push({
      label:label, method:req.method(), resourceType:req.resourceType(),
      url:cleanUrl(req.url()), postData:cleanPost(req.postData()),
      headers:safeHeaders(req.headers())
    });
  });
  page.on("response", res => {
    const req = res.request();
    if (!relevant(req)) return;
    const task = (async () => {
      const record = {
        label:label, method:req.method(), resourceType:req.resourceType(),
        url:cleanUrl(res.url()), status:res.status(),
        contentType:(await res.headerValue("content-type")) || "",
        bodyBytes:null, sha256:null, bodyFile:null
      };
      try {
        const body = await res.body();
        record.bodyBytes = body.length;
        record.sha256 = crypto.createHash("sha256").update(body).digest("hex");
        if (body.length <= 2*1024*1024) {
          const filename = label + "_" + (responses.length+1) + ".body";
          await fs.writeFile(path.join(OUT,filename), body);
          record.bodyFile = filename;
        }
      } catch (e) { record.bodyError = String(e).slice(0,200); }
      responses.push(record);
    })();
    tasks.push(task.catch(e => responses.push({label:label,error:String(e).slice(0,200)})));
  });
  return {context,page,requests,responses,tasks,flush:async()=>Promise.all(tasks)};
}
async function xsktState(page) {
  return page.evaluate(() => {
    const html = document.documentElement.innerHTML;
    const links = [...document.querySelectorAll("a[href]")]
      .map(a => ({label:(a.textContent||"").trim(),href:a.getAttribute("href")||""}))
      .filter(x => /^#?\s*0*\d+/.test(x.label) && /\/ngay-\d{1,2}-\d{1,2}-\d{4}/.test(x.href));
    return {
      lastDateStr:document.querySelector("#lastDateStr")?.value || null,
      resultMarkerCount:(html.match(/Kỳ\s*(?:mở thưởng|MT)\s*:/gi)||[]).length,
      datedResultLinks:links.length,
      firstLinks:links.slice(0,2), lastLinks:links.slice(-2),
      loadMorePresent:!!document.querySelector("#xemthem"),
      loadMoreOnclick:document.querySelector("#xemthem")?.getAttribute("onclick")||null
    };
  });
}
async function xsktProbe(browser, product) {
  const label = "xskt_" + product.id.toLowerCase();
  const s = await initPage(browser,label);
  const out = {source:"XSKT_COM_VN",productId:product.id,url:product.xskt,clicks:[]};
  try {
    const nav = await s.page.goto(product.xskt,{waitUntil:"domcontentloaded",timeout:60000});
    out.httpStatus = nav ? nav.status() : null;
    await s.page.waitForTimeout(1800);
    out.handler = await s.page.evaluate(() => {
      const button = document.querySelector("#xemthem");
      const fn = window.viewMorePrvPC;
      return {
        buttonOnclick: button?.getAttribute("onclick") || null,
        handlerType: typeof fn,
        handlerSource: typeof fn === "function" ? String(fn).slice(0,12000) : null,
        sourceScripts: [...document.scripts].map(x => x.src).filter(Boolean)
      };
    });
    // Invoke the exact inline handler programmatically. A normal pointer click
    // was intercepted by an XSKT ad interstitial before reaching this control.
    for (let n=1;n<=10;n++) {
      const reqStart=s.requests.length, resStart=s.responses.length;
      const before=await xsktState(s.page);
      try {
        const moreResponsePromise = s.page.waitForResponse(response => {
          try { return new URL(response.url()).pathname === "/moreLr.jsp"; }
          catch { return false; }
        }, {timeout:12000}).catch(() => null);
        const invoked = await s.page.evaluate(() => {
          const button = document.querySelector("#xemthem");
          if (!button) return {status:"BUTTON_NOT_PRESENT"};
          if (typeof button.onclick !== "function" || typeof window.viewMorePrvPC !== "function") {
            return {
              status:"HANDLER_UNAVAILABLE",
              inline:button.getAttribute("onclick") || "",
              handlerType:typeof window.viewMorePrvPC,
              onclickType:typeof button.onclick
            };
          }
          // Invoke the browser-compiled inline handler exactly as authored by the provider.
          button.onclick.call(button);
          return {
            status:"HANDLER_INVOKED",
            lrPositionBefore:window.lrPosition ?? null,
            lastDateBefore:document.querySelector("#lastDateStr")?.value || null
          };
        });
        const moreResponse = await moreResponsePromise;
        if (!moreResponse) await s.page.waitForTimeout(1200);
        else await s.page.waitForTimeout(350);
        const after=await xsktState(s.page);
        out.clicks.push({
          click:n,status:invoked.status,invoked:invoked,before:before,after:after,
          newResultMarkers:after.resultMarkerCount-before.resultMarkerCount,
          newDatedResultLinks:after.datedResultLinks-before.datedResultLinks,
          requests:s.requests.slice(reqStart),responses:s.responses.slice(resStart)
        });
        if (invoked.status!=="HANDLER_INVOKED" ||
            (after.resultMarkerCount<=before.resultMarkerCount && after.datedResultLinks<=before.datedResultLinks)) break;
      } catch(e) {
        out.clicks.push({click:n,status:"HANDLER_ERROR",error:String(e).slice(0,500),
          requests:s.requests.slice(reqStart),responses:s.responses.slice(resStart)});
        break;
      }
    }
    out.after=await xsktState(s.page);
    out.directContinuation=await continueXsktPastUiLimit(s.page,product,label);
  } catch(e) { out.error=String(e).slice(0,400); }
  await s.flush();
  out.allRequests=s.requests; out.allResponses=s.responses;
  await fs.writeFile(path.join(OUT,label+".json"),JSON.stringify(out,null,2)+"\n");
  await s.context.close();
  return out;
}
async function continueXsktPastUiLimit(page, product, label) {
  const state = await page.evaluate(() => {
    const button = document.querySelector("#xemthem");
    const inline = button?.getAttribute("onclick") || "";
    const match = inline.match(/viewMorePrvPC\('([^']+)'\s*,\s*'([^']+)'\)/);
    return {
      areaCode: match?.[1] || null,
      productCode: match?.[2] || null,
      date: document.querySelector("#lastDateStr")?.value || null,
      cursor: Number(window.lrPosition || 0)
    };
  });
  const pages = [];
  let date = state.date;
  let cursor = state.cursor;
  let exhausted = false;
  if (!state.areaCode || !state.productCode || !date) {
    return {state, pages, exhausted:false, error:"Missing observed XSKT handler parameters."};
  }
  for (let n=1; n<=500; n++) {
    const url = "https://xskt.com.vn/moreLr.jsp?areaCode=" + encodeURIComponent(state.areaCode) +
      "&p=" + encodeURIComponent(state.productCode) +
      "&d=" + encodeURIComponent(date) + "&lrPosition=" + cursor;
    const result = await page.evaluate(async url => {
      const r = await fetch(url, {
        method:"GET", credentials:"same-origin",
        headers:{"Accept":"*/*","X-Requested-With":"XMLHttpRequest"}
      });
      return {status:r.status, body:await r.text()};
    }, url);
    const bytes = Buffer.from(result.body, "utf8");
    const sha256 = crypto.createHash("sha256").update(bytes).digest("hex");
    const filename = label + "_direct_" + String(n).padStart(3,"0") + ".body";
    await fs.writeFile(path.join(OUT, filename), bytes);
    const separator = result.body.indexOf(";");
    let nextDate = null;
    let draws = [];
    if (separator > 0 && separator < 20) {
      nextDate = result.body.slice(0, separator).trim();
      const fragment = result.body.slice(separator + 1);
      const matches = [...fragment.matchAll(/<b>\s*#(\d{1,6})/gi)];
      draws = [...new Set(matches.map(m => m[1].padStart(5,"0")))];
    }
    pages.push({
      requestUrl:url, cursor, requestDate:date, httpStatus:result.status,
      bodyBytes:bytes.length, sha256, bodyFile:filename,
      responseDatePrefix:nextDate, drawIds:draws
    });
    if (result.status !== 200 || separator <= 0 || separator >= 20 || draws.length === 0) {
      exhausted = result.status === 200;
      break;
    }
    date = nextDate;
    cursor += 3;
    await page.waitForTimeout(120);
  }
  return {state, pages, exhausted, limitReached:pages.length >= 500, finalDate:date, finalCursor:cursor};
}

async function mnListState(page) {
  return page.evaluate(() => {
    const list=document.querySelector("ul.vlds");
    if(!list) return null;
    return {
      dataThem:list.getAttribute("data-them"),dataTinh:list.getAttribute("data-tinh"),
      dataStart:list.getAttribute("data-start"),dataMoiLan:list.getAttribute("data-moilan"),
      dataNgay:list.getAttribute("data-ngay"),childCount:list.querySelectorAll(":scope > li").length,
      textEnd:(list.innerText||"").slice(-350)
    };
  });
}
async function minhNgocProbe(browser, product) {
  const label="minhngoc_"+product.id.toLowerCase();
  const s=await initPage(browser,label);
  const out={source:"MINH_NGOC_NET_VN",productId:product.id,url:product.mn};
  try {
    const nav=await s.page.goto(product.mn,{waitUntil:"domcontentloaded",timeout:60000});
    out.httpStatus=nav?nav.status():null;
    await s.page.waitForTimeout(2200);
    out.beforeScroll=await mnListState(s.page);
    let stableCount = 0;
    let pageCount = 0;
    for(let n=1;n<=250;n++) {
      const before = await mnListState(s.page);
      const oldCount = before?.childCount ?? 0;
      await s.page.evaluate(()=>window.scrollTo(0,document.body.scrollHeight));
      try {
        await s.page.waitForFunction(
          previous => {
            const list = document.querySelector("ul.vlds");
            return !!list && list.querySelectorAll(":scope > li").length > previous;
          },
          oldCount,
          {timeout:3500}
        );
      } catch {}
      await s.page.waitForTimeout(350);
      const after = await mnListState(s.page);
      out["afterScroll"+n]=after;
      if ((after?.childCount ?? 0) > oldCount) {
        pageCount++;
        stableCount=0;
      } else {
        stableCount++;
        if (stableCount>=2) break;
      }
    }
    out.paginationPagesAppended=pageCount;
    out.paginationExhausted=stableCount>=2;
    out.paginationLimitReached=pageCount>=250;

    // The page's scroll loader stops at 300 appended records. Continue from the
    // observed dataStart value using the same live endpoint/step and same-origin XHR headers.
    const stoppedState = await mnListState(s.page);
    const continuation = [];
    const pageSize = Number(stoppedState?.dataMoiLan || 10);
    let offset = Number(stoppedState?.dataStart || 0);
    for (let n=0;n<250;n++) {
      const nextStart = offset;
      const result = await s.page.evaluate(async ({endpoint,tinh,ngay,start}) => {
        const url = new URL(endpoint, location.origin);
        url.searchParams.set("tinh", tinh);
        url.searchParams.set("start", String(start));
        url.searchParams.set("ngay", ngay);
        const response = await fetch(url.toString(), {
          method:"GET",
          credentials:"same-origin",
          headers:{
            "Accept":"text/html, */*; q=0.01",
            "X-Requested-With":"XMLHttpRequest"
          }
        });
        const body = await response.text();
        const ids = [...body.matchAll(/#\s*(\d{3,6})/g)].map(match => match[1]);
        const dates = [...body.matchAll(/\b\d{1,2}\/\d{1,2}\/\d{4}\b/g)].map(match => match[0]);
        return {
          start,
          status:response.status,
          bodyBytes:new TextEncoder().encode(body).length,
          drawCount:ids.length,
          firstDrawId:ids[0] || null,
          lastDrawId:ids[ids.length-1] || null,
          firstDate:dates[0] || null,
          lastDate:dates[dates.length-1] || null
        };
      }, {
        endpoint:stoppedState?.dataThem || "",
        tinh:stoppedState?.dataTinh || "",
        ngay:stoppedState?.dataNgay || "",
        start:nextStart
      });
      continuation.push(result);
      if (result.status !== 200 || result.drawCount === 0) break;
      offset += pageSize;
      await s.page.waitForTimeout(250);
    }
    out.directContinuation=continuation;
    out.directContinuationExhausted=continuation.length>0 &&
      continuation[continuation.length-1].status===200 &&
      continuation[continuation.length-1].drawCount===0;
    out.directContinuationLimitReached=continuation.length>=250;
  } catch(e) { out.error=String(e).slice(0,400); }
  await s.flush();
  out.allRequests=s.requests; out.allResponses=s.responses;
  out.ajaxRequests=s.requests.filter(r=>/\/ajax\/kqxs_vietlott_list\.php(?:\?|$)/i.test(r.url));
  out.ajaxResponses=s.responses.filter(r=>/\/ajax\/kqxs_vietlott_list\.php(?:\?|$)/i.test(r.url));
  await fs.writeFile(path.join(OUT,label+".json"),JSON.stringify(out,null,2)+"\n");
  await s.context.close();
  return out;
}
function padDate(raw) {
  if(!raw || !/^\d{1,2}-\d{1,2}-\d{4}$/.test(raw)) return null;
  const p=raw.split("-");
  return p[0].padStart(2,"0")+"-"+p[1].padStart(2,"0")+"-"+p[2];
}
async function datedArchiveProbe(browser, source, product, date, url) {
  const label=source.toLowerCase()+"_dated_"+product.id.toLowerCase();
  const s=await initPage(browser,label);
  const out={source:source,productId:product.id,date:date,url:url};
  try {
    const nav=await s.page.goto(url,{waitUntil:"domcontentloaded",timeout:60000});
    out.httpStatus=nav?nav.status():null;
    await s.page.waitForTimeout(500);
    out.pageTitle=await s.page.title();
    out.productTextPresent=(await s.page.locator("body").innerText()).toLowerCase().includes(product.name.toLowerCase());
  } catch(e) { out.error=String(e).slice(0,400); }
  await s.flush();
  out.allRequests=s.requests; out.allResponses=s.responses;
  await fs.writeFile(path.join(OUT,label+".json"),JSON.stringify(out,null,2)+"\n");
  await s.context.close();
  return out;
}
async function main() {
  await fs.mkdir(OUT,{recursive:true});
  const browser=await chromium.launch({headless:true,args:["--no-sandbox"]});
  const report={
    capturedAt:new Date().toISOString(),sourceCommit:require("child_process").execFileSync("git",["rev-parse","HEAD"],{encoding:"utf8"}).trim(),
    notice:"Read-only live request probe; no data is admitted to Canonical History or AI Training.",
    xskt:[],minhNgoc:[],minhChinhDatedArchive:[],minhNgocDatedArchive:[]
  };
  const xsktRaw=[];
  try {
    for(const p of PRODUCTS) {
      const x=await xsktProbe(browser,p); xsktRaw.push(x);
      const firstState=x.before || x.clicks?.[0]?.before || null;
      const lastState=x.after || x.clicks?.[x.clicks.length-1]?.after || firstState;
      report.xskt.push({
        productId:p.id,httpStatus:x.httpStatus||null,
        lastDateStr:firstState?.lastDateStr || null,
        initialResultMarkers:firstState?.resultMarkerCount ?? null,
        afterResultMarkers:lastState?.resultMarkerCount ?? null,
        handlerType:x.handler?.handlerType || null,
        handlerSource:x.handler?.handlerSource || null,
        directPagination:{
          initial:x.directContinuation?.state || null,
          pageCount:x.directContinuation?.pages?.length || 0,
          exhausted:x.directContinuation?.exhausted || false,
          limitReached:x.directContinuation?.limitReached || false,
          finalDate:x.directContinuation?.finalDate || null,
          finalCursor:x.directContinuation?.finalCursor || null,
          pages:x.directContinuation?.pages || []
        },
        clicks:(x.clicks||[]).map(c=>({
          click:c.click,status:c.status,invoked:c.invoked || null,
          newResultMarkers:c.newResultMarkers??null,
          newDatedResultLinks:c.newDatedResultLinks??null,
          requests:(c.requests||[]).map(r=>({method:r.method,resourceType:r.resourceType,url:r.url,postData:r.postData})),
          responses:(c.responses||[]).map(r=>({status:r.status,url:r.url,contentType:r.contentType,bodyBytes:r.bodyBytes,sha256:r.sha256}))
        })),
        error:x.error||null
      });
    }
    for(const p of PRODUCTS) {
      const m=await minhNgocProbe(browser,p);
      const afterKeys=Object.keys(m).filter(k=>/^afterScroll\d+$/.test(k)).sort((a,b)=>Number(a.slice(11))-Number(b.slice(11)));
      report.minhNgoc.push({
        productId:p.id,httpStatus:m.httpStatus||null,
        initialList:m.beforeScroll||null,
        finalList:afterKeys.length ? m[afterKeys[afterKeys.length-1]] : null,
        scrollPagesAppended:m.paginationPagesAppended ?? null,
        scrollStopped:m.paginationExhausted ?? false,
        directContinuation:m.directContinuation || [],
        directContinuationExhausted:m.directContinuationExhausted ?? false,
        directContinuationLimitReached:m.directContinuationLimitReached ?? false,
        ajaxRequests:(m.ajaxRequests||[]).map(r=>({method:r.method,url:r.url,postData:r.postData})),
        ajaxResponses:(m.ajaxResponses||[]).map(r=>({status:r.status,url:r.url,contentType:r.contentType,bodyBytes:r.bodyBytes,sha256:r.sha256})),
        error:m.error||null
      });
    }
    for(const p of PRODUCTS) {
      const x=xsktRaw.find(v=>v.productId===p.id);
      const date=padDate((x?.before || x?.clicks?.[0]?.before || x?.after)?.lastDateStr);
      if(!date) {
        report.minhChinhDatedArchive.push({productId:p.id,status:"NO_VERIFIED_XSKT_DATE"});
        report.minhNgocDatedArchive.push({productId:p.id,status:"NO_VERIFIED_XSKT_DATE"});
        continue;
      }
      const mcUrl="https://www.minhchinh.com/xo-so-dien-toan/"+date+".html";
      const mnUrl="https://xosominhngoc.net.vn/"+p.slug+"-ngay-"+date;
      const mc=await datedArchiveProbe(browser,"MINH_CHINH",p,date,mcUrl);
      const mn=await datedArchiveProbe(browser,"MINH_NGOC_NET_VN",p,date,mnUrl);
      report.minhChinhDatedArchive.push({
        productId:p.id,date:date,httpStatus:mc.httpStatus||null,pageTitle:mc.pageTitle||null,
        productTextPresent:mc.productTextPresent||false,error:mc.error||null
      });
      report.minhNgocDatedArchive.push({
        productId:p.id,date:date,httpStatus:mn.httpStatus||null,pageTitle:mn.pageTitle||null,
        productTextPresent:mn.productTextPresent||false,error:mn.error||null
      });
    }
  } finally { await browser.close(); }
  await fs.writeFile(path.join(OUT,"manifest.json"),JSON.stringify(report,null,2)+"\n");
  console.log("LOTOSI live history pagination probe summary:");
  console.log(JSON.stringify(report,null,2));
}
main().catch(async e=>{
  await fs.mkdir(OUT,{recursive:true});
  await fs.writeFile(path.join(OUT,"fatal-error.txt"),String(e&&e.stack||e)+"\n");
  console.error(e);
  process.exitCode=1;
});
