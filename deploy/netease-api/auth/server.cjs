'use strict'

const fs = require('node:fs')
const http = require('node:http')
const path = require('node:path')
const { createSession } = require('./session.cjs')
const ncm = require('NeteaseCloudMusicApi')

// Only aggregate results enter the container's temporary filesystem.
const session = createSession(ncm, report => {
  fs.writeFileSync('/tmp/result.new', JSON.stringify(report), { mode: 0o600 })
  fs.renameSync('/tmp/result.new', '/tmp/result.json')
})
const assets = new Map([
  ['/', ['index.html', 'text/html']],
  ['/page.css', ['page.css', 'text/css']],
  ['/page.js', ['page.js', 'text/javascript']],
])
const origin = 'http://127.0.0.1:13001'
http.createServer((req, res) => {
  const send = (status, value, type = 'application/json') => {
    res.writeHead(status, {
      'content-type': type + '; charset=utf-8',
      'cache-control': 'no-store',
      'content-security-policy': "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; img-src data:; frame-ancestors 'none'; base-uri 'none'; form-action 'none'",
      'referrer-policy': 'no-referrer',
      'x-content-type-options': 'nosniff',
      'cross-origin-resource-policy': 'same-origin',
    })
    res.end(type === 'application/json' ? JSON.stringify(value) : value)
  }
  if (req.url === '/healthz') return send(200, { status: 'ok' })
  if (req.headers.host !== '127.0.0.1:13001') return send(403, {})
  const file = assets.get(req.url)
  if (req.method === 'GET' && file) return send(200, fs.readFileSync(path.join(__dirname, file[0])), file[1])
  const owner = req.headers['x-local-session']
  if (req.method !== 'POST' || req.headers.origin !== origin ||
      !/^[a-f0-9-]{36}$/.test(owner)) return send(403, {})
  if (!['/start', '/state', '/clear'].includes(req.url)) return send(404, {})
  return send(200, session(owner, req.url.slice(1)))
}).listen(3000, '0.0.0.0')
