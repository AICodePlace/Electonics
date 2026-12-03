// Small on-device page: current readings + the device's own forecast.
// Full history and charts live on the server UI.
#pragma once
#include <Arduino.h>

static const char INDEX_HTML[] PROGMEM = R"HTML(<!doctype html>
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>Weather station</title>
<style>
:root{--bg:#f6f7f9;--card:#fff;--text:#191919;--muted:#666;--line:#e3e5e8;--accent:#257de0}
@media (prefers-color-scheme:dark){:root{--bg:#111;--card:#191919;--text:#efefef;--muted:#9c9c9c;--line:#2c2c2c;--accent:#338ced}}
*{box-sizing:border-box}body{margin:0;font:15px/1.4 system-ui,-apple-system,Segoe UI,Roboto,sans-serif;background:var(--bg);color:var(--text)}
main{max-width:760px;margin:0 auto;padding:16px}
h1{font-size:20px;margin:0 0 4px}.muted{color:var(--muted);font-size:13px}
.card{background:var(--card);border:1px solid var(--line);border-radius:12px;padding:14px;margin:12px 0}
.now{display:grid;grid-template-columns:repeat(auto-fit,minmax(130px,1fr));gap:10px}
.k{color:var(--muted);font-size:12px}.v{font-size:22px;font-weight:600}
.days{display:grid;grid-template-columns:repeat(auto-fit,minmax(130px,1fr));gap:10px}
.day{border:1px solid var(--line);border-radius:10px;padding:10px;text-align:center}
.ico{font-size:30px}.t{font-weight:600}.conf{height:4px;border-radius:2px;background:var(--line);margin-top:8px}
.conf>i{display:block;height:4px;border-radius:2px;background:var(--accent)}
a{color:var(--accent)}
</style></head><body><main>
<h1>Weather station <span id="dev" class="muted"></span></h1>
<div class="muted" id="upd">loading&hellip;</div>
<div class="card"><div class="now" id="now"></div></div>
<div class="card"><div class="k">Next 12 hours</div><div id="st" class="v"></div><div id="st2" class="muted"></div></div>
<div class="card"><div class="k" style="margin-bottom:8px">Forecast</div><div class="days" id="days"></div>
<p class="muted">Forecast computed on this device from its own sensors (pressure tendency, humidity, temperature history). Confidence drops with lead time.</p></div>
<p class="muted">History &amp; charts: <a id="srv" href="#"></a></p>
</main><script>
const ICON={sunny:"☀️",partly_cloudy:"⛅",cloudy:"☁️",showers:"🌦️",rain:"🌧️",storm:"⛈️"};
const NAME={sunny:"Sunny",partly_cloudy:"Partly cloudy",cloudy:"Cloudy",showers:"Showers",rain:"Rain",storm:"Storm"};
function el(t,c,txt){const e=document.createElement(t);if(c)e.className=c;if(txt!=null)e.textContent=txt;return e}
function kv(k,v){const d=el("div");d.append(el("div","k",k),el("div","v",v));return d}
function f(x,d,u){return x==null||isNaN(x)?"–":Number(x).toFixed(d)+u}
async function load(){
 try{
  const r=await fetch("/api/forecast");const j=await r.json();
  document.getElementById("dev").textContent=j.device_id||"";
  const s=document.getElementById("srv");s.textContent=j.server_url;s.href=j.server_url;
  const c=j.current||{};const now=document.getElementById("now");now.replaceChildren(
   kv("Temperature",f(c.temperature,1," °C")),kv("Humidity",f(c.humidity,0," %")),
   kv("Pressure (sea level)",f(c.pressure_sea,1," hPa")),kv("Light",c.lux<0?"–":f(c.lux,0," lx")),
   kv("3 h trend",(j.now&&j.now.trend_3h!=null)?(j.now.trend_3h>0?"+":"")+j.now.trend_3h.toFixed(1)+" hPa":"–"));
  document.getElementById("upd").textContent=(j.time_valid?new Date(j.generated_at*1000).toLocaleString():"time not synced")+" · "+j.history_hours+" h of history";
  if(j.now){document.getElementById("st").textContent=(ICON[j.now.condition]||"")+" "+j.now.text;
   document.getElementById("st2").textContent="Pressure "+j.now.trend+", sky: "+j.now.sky.replace("_"," ");}
  const days=document.getElementById("days");days.replaceChildren();
  (j.days||[]).forEach(d=>{const b=el("div","day");
   const dt=new Date((j.generated_at+86400*d.day)*1000);
   b.append(el("div","k",j.time_valid?dt.toLocaleDateString(undefined,{weekday:"short",day:"numeric"}):"Day +"+d.day),
    el("div","ico",ICON[d.condition]||"?"),el("div",null,NAME[d.condition]||d.condition),
    el("div","t",f(d.t_max,0,"°")+" / "+f(d.t_min,0,"°")),
    el("div","muted","Rain "+Math.round(d.rain_prob*100)+"% · "+f(d.humidity,0,"%")),
    el("div","muted",d.text));
   const bar=el("div","conf");const i=el("i");i.style.width=d.confidence+"%";bar.title="confidence "+d.confidence+"%";bar.append(i);b.append(bar);
   days.append(b);});
 }catch(e){document.getElementById("upd").textContent="error: "+e}
}
load();setInterval(load,60000);
</script></body></html>)HTML";
