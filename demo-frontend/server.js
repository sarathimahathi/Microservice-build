// Local development server: static UI plus same-origin proxy to the CircleUp gateway.
'use strict';
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const port = 5173;
const host = '127.0.0.1';
const origin = 'http://' + host + ':' + port;
const assets = {'/':['index.html','text/html'], '/app.js':['app.js','text/javascript'], '/style.css':['style.css','text/css']};
const api = /^(?:\/actuator\/health|\/api\/v1\/(?:auth\/(?:register|login|logout)|users\/me|admin\/policies|invitations\/[\w-]+\/accept|groups(?:\/[\w-]+(?:\/(?:invitations|locations|location-sessions|location-pins|members\/[\w-]+))?)?|location-sessions\/[\w-]+|location-pins\/[\w-]+))$/;

http.createServer((req,res) => {
  function error(status,code) { if (!res.headersSent) res.writeHead(status, {'Content-Type':'application/json'}).end(JSON.stringify({code})); else res.destroy(); }
  res.setHeader('Cache-Control','no-store');
  res.setHeader('X-Content-Type-Options','nosniff');
  res.setHeader('Referrer-Policy','no-referrer');
  res.setHeader('Content-Security-Policy',"default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
  if (req.headers.host !== host+':'+port || (req.headers.origin && req.headers.origin !== origin) ||
      req.headers['sec-fetch-site'] === 'cross-site') return error(403,'local_demo_only');
  const asset = assets[req.url];
  if (asset && req.method === 'GET') {
    fs.readFile(path.join(__dirname,asset[0]),(err,data) => err ? error(500,'asset_unavailable') :
      res.writeHead(200,{'Content-Type':asset[1]+'; charset=utf-8'}).end(data));
    return;
  }
  if (!api.test(req.url) || !['GET','POST','PUT','DELETE'].includes(req.method)) return error(404,'not_found');
  if (req.method !== 'GET' && req.headers.origin !== origin) return error(403,'same_origin_required');
  const chunks = [];
  let size = 0;
  req.on('error', () => error(400,'request_interrupted'));
  req.on('data', c => { size += c.length; if (size > 16384) { error(413,'payload_too_large'); return; } chunks.push(c); });
  req.on('end', () => {
    if (size > 16384 || res.writableEnded) return;
    const payload = Buffer.concat(chunks);
    const headers = {Accept:'application/json'};
    if (req.headers.authorization) headers.Authorization = req.headers.authorization;
    if (payload.length) { headers['Content-Type']='application/json'; headers['Content-Length']=payload.length; }
    const upstream = http.request({host,port:8080,path:req.url,method:req.method,headers,timeout:12000}, up => {
      res.writeHead(up.statusCode, {'Content-Type': up.headers['content-type'] || 'application/json'});
      up.on('error', () => res.destroy());
      up.pipe(res);
    });
    upstream.on('timeout', () => upstream.destroy());
    upstream.on('error', () => error(502,'gateway_unreachable'));
    upstream.end(payload);
  });
}).listen(port,host,() => console.log('CircleUp Studio: '+origin+' (gateway: http://127.0.0.1:8080)'));
