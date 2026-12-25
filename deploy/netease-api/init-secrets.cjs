'use strict'

const fs = require('node:fs')
const path = require('node:path')
const { randomBytes } = require('node:crypto')
const { execFileSync } = require('node:child_process')

const dir = path.resolve(__dirname, '../../.netease-secrets')
fs.mkdirSync(dir, { recursive: true, mode: 0o700 })
for (const name of ['storage.key', 'bridge.token']) {
  const file = path.join(dir, name)
  try {
    fs.writeFileSync(file, randomBytes(32).toString('hex'), { flag: 'wx', mode: 0o600 })
  } catch (e) {
    if (e.code !== 'EEXIST') throw e
    if (!/^[a-f0-9]{64}$/.test(fs.readFileSync(file, 'utf8'))) throw Error('Invalid ' + name)
  }
}

const cert = path.join(dir, 'bridge.crt')
const key = path.join(dir, 'bridge.key')
if (fs.existsSync(cert) !== fs.existsSync(key)) throw Error('Incomplete bridge TLS key pair')
if (!fs.existsSync(cert)) {
  execFileSync('openssl', ['req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:prime256v1',
    '-nodes', '-days', '825', '-subj', '/CN=netease-bridge',
    '-addext', 'subjectAltName=DNS:netease-bridge', '-addext', 'basicConstraints=critical,CA:FALSE',
    '-addext', 'extendedKeyUsage=serverAuth', '-keyout', key, '-out', cert])
}
