'use strict';
const CACHE='kol-bestilling-shell-v1';
const BASE=new URL('./',self.location.href);
const INDEX=new URL('index.html',BASE).href;
const ASSETS=['index.html','handwriting.js?v=12-1','manifest.webmanifest','icons/kol-192.png','icons/kol-512.png'].map(p=>new URL(p,BASE).href);
self.addEventListener('install',event=>event.waitUntil(caches.open(CACHE).then(cache=>cache.addAll(ASSETS.map(url=>new Request(url,{cache:'reload'}))))));
self.addEventListener('activate',event=>event.waitUntil(caches.keys().then(keys=>Promise.all(keys.filter(k=>k.startsWith('kol-bestilling-shell-')&&k!==CACHE).map(k=>caches.delete(k))))));
self.addEventListener('fetch',event=>{
 const req=event.request,url=new URL(req.url);
 if(req.method!=='GET'||url.origin!==BASE.origin)return;
 const isIndex=req.mode==='navigate'&&(url.pathname===BASE.pathname||url.pathname===new URL(INDEX).pathname);
 const key=isIndex?INDEX:ASSETS.includes(url.href)?url.href:null;
 if(!key)return;
 event.respondWith((async()=>{
  const cache=await caches.open(CACHE);
  try{const response=await fetch(new Request(req,{cache:'no-cache'}));if(!response.ok)throw new Error('HTTP '+response.status);try{await cache.put(key,response.clone());}catch{}return response;}
  catch(error){const saved=await cache.match(key);if(saved)return saved;return Response.error();}
 })());
});