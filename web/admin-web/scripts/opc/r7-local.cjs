// Run only in the isolated .tools/opc-r7/workspace copy after building backend, Web and H5.
const path = require('node:path')
const fs = require('node:fs')
const http = require('node:http')
const { spawn } = require('node:child_process')
const { randomUUID } = require('node:crypto')
const root = path.resolve(__dirname, '../../../..')
if (!root.endsWith(path.join('.tools', 'opc-r7', 'workspace'))) throw Error('Use the isolated R7 copy')
const host = '127.0.0.1'
let port = 0
const marker = randomUUID()
const runtime = path.resolve(root, '../runtime')
fs.mkdirSync(runtime, { recursive: true })
const executable = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', 'java') : 'java'
const java = spawn(executable, ['-jar', 'target/backend-0.0.1-SNAPSHOT.jar',
  '--spring.profiles.active=opc-r7', '--server.address=' + host, '--server.port=' + port,
  '--spring.datasource.url=jdbc:h2:mem:opc_r7;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE',
  '--spring.datasource.driver-class-name=org.h2.Driver', '--spring.datasource.username=sa', '--spring.datasource.password=',
  '--spring.flyway.enabled=false', '--spring.sql.init.mode=always', '--spring.sql.init.schema-locations=classpath:schema-h2.sql',
  '--app.rate-limit.enabled=false', '--app.auth.jwt-secret=' + randomUUID(), '--app.auth.registration-enabled=true'
], { cwd: path.join(root, 'backend'), windowsHide: true, stdio: ['ignore', 'pipe', 'inherit'] })
java.on('exit', code => process.exit(code || 0))
process.on('exit', () => java.kill())
java.stdout.on('data', bytes => {
  process.stdout.write(bytes)
  const bound = bytes.toString().match(/Tomcat started on port (\d+)/)
  if (bound) port = Number(bound[1])
  if (port && bytes.toString().includes('Started ScoringBackendApplication')) {
    fs.writeFileSync(path.join(runtime, 'r7.json'), JSON.stringify({ root, marker, pid: java.pid }))
    serve('web/admin-web/dist', 15770)
    serve('frontend/dist/build/h5', 15771)
  }
})
function serve(folder, listenPort) {
  const dir = path.join(root, folder)
  const mime = { '.js': 'text/javascript', '.css': 'text/css', '.html': 'text/html', '.svg': 'image/svg+xml', '.json': 'application/json', '.png': 'image/png', '.woff2': 'font/woff2' }
  http.createServer((req, res) => {
    const { pathname } = new URL(req.url, 'http://localhost')
    if (pathname === '/r7-instance') return res.end(marker)
    if (pathname.startsWith('/api/')) {
      const headers = { ...req.headers, host: host + ':' + port }
      delete headers.origin
      const upstream = http.request({ host, port, method: req.method, path: req.url, headers }, reply => {
        res.writeHead(reply.statusCode, reply.headers)
        reply.pipe(res)
      })
      upstream.on('error', () => { res.writeHead(502); res.end() })
      req.pipe(upstream)
      return
    }
    let file = path.resolve(dir, '.' + pathname)
    if (!file.startsWith(dir + path.sep) || !fs.statSync(file, { throwIfNoEntry: false })?.isFile()) file = path.join(dir, 'index.html')
    if (!fs.existsSync(file)) { res.writeHead(404); return res.end() }
    res.writeHead(200, { 'Content-Type': mime[path.extname(file)] || 'application/octet-stream', 'Cache-Control': 'no-store' })
    fs.createReadStream(file).pipe(res)
  }).listen(listenPort, host)
}
