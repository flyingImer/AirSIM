import {spawn,execFileSync} from 'node:child_process'
import {mkdtempSync,rmSync,readFileSync} from 'node:fs'
import {tmpdir} from 'node:os'
import {join,resolve} from 'node:path'
import {fileURLToPath} from 'node:url'
import {createHash,verify} from 'node:crypto'
import {createSecureServer} from 'node:http2'
import {once} from 'node:events'
import assert from 'node:assert/strict'

const root = fileURLToPath(new URL('../../', import.meta.url))
const relativeTarget = 'android/phone-control-app/src/com/airsim/phonecontrol/CloudCallTarget.java'
const upstream = process.argv[2] === '--standalone' ? null :
  (process.argv[2] ? resolve(process.argv[2]) : join(root, relativeTarget))
if(upstream) {
  const src=readFileSync(upstream,'utf8').replaceAll('\r\n','\n').trimEnd()+'\n'
  assert.equal(createHash('sha256').update(src).digest('hex'),'3fa7648382d69e4c4acd83d075bab18a8aac50ac503153beb736b3775aa2fdaf','expected the pinned v0.9.10 source')
}
process.chdir(fileURLToPath(new URL('.',import.meta.url)))
const tmp=mkdtempSync(join(tmpdir(),'c2-test-'))
const read = name => readFileSync(join(tmp,name))
const decode = part => JSON.parse(Buffer.from(part,'base64url').toString('utf8'))
let server, seen=0, failure
const sessions=new Set()
try {
  execFileSync('openssl',['req','-x509','-newkey','rsa:2048','-nodes','-days','1',
    '-subj','/CN=localhost','-addext','subjectAltName=IP:127.0.0.1','-keyout','key.pem','-out','cert.pem'],
    {cwd:tmp,stdio:'ignore'})
  server=createSecureServer({key:read('key.pem'),cert:read('cert.pem'),allowHTTP1:false})
  server.on('session',s=>{ sessions.add(s); s.once('close',()=>sessions.delete(s)) })
  server.on('stream',(stream,h)=>{
    let text=''
    stream.setEncoding('utf8')
    stream.on('data',s=>{text+=s;if(text.length>4096) stream.close()})
    stream.on('end',()=>{
      try {
        const k=++seen, isCall=k===1
        assert.equal(stream.session.socket.alpnProtocol,'h2')
        assert.equal(h[':method'],'POST')
        assert.equal(h[':path'],'/3/device/'+(isCall?'a':'b').repeat(64))
        assert.equal(h['apns-push-type'],isCall?'voip':'alert')
        assert.equal(h['apns-topic'],'example.test.two'+(isCall?'.voip':''))
        assert.equal(h['apns-expiration'],'0')
        assert.equal(h['apns-priority'],'10')
        assert.equal(h['content-type'],'application/json')
        assert.ok(h.authorization.startsWith('bearer '))
        const jwt=h.authorization.substring(7).split('.')
        assert.equal(jwt.length,3)
        const [header,claims,signature]=jwt
        assert.deepEqual(decode(header),{alg:'ES256',kid:'TESTKEY000'})
        const now=Math.floor(Date.now()/1000)
        const iat=decode(claims).iat
        assert.ok(Number.isInteger(iat)&&Math.abs(iat-now)<30)
        assert.deepEqual(decode(claims),{iss:'TESTTEAM00',iat})
        assert.ok(verify('sha256',Buffer.from(header+'.'+claims),
          {key:read('testpub.der'),type:'spki',format:'der',dsaEncoding:'ieee-p1363'},Buffer.from(signature,'base64url')))
        const o=JSON.parse(text)
        if(isCall) {
          assert.match(o.call_id,/^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/)
          assert.deepEqual(o,{aps:{'content-available':1},event:'incoming_call',direct_wake:true,agent_id:'android-123456abcdef123456abcdef',
            call_id:o.call_id,call_uuid:o.call_id,generation:1,expires_at:iat+25})
        } else {
          assert.deepEqual(o,{event:'incoming_sms',aps:{alert:{title:'AirSIM',body:'有新短信，点按查看'},sound:'default'}})
        }
        stream.respond({':status':k===3?410:200,'content-type':'application/json'})
        stream.end(k===3?'{"reason":"Unregistered"}':'')
      } catch(e) { failure=e;stream.respond({':status':400});stream.end() }
    })
  })
  server.listen(0,'127.0.0.1')
  await once(server,'listening')
  const proc=spawn('java',['Run.java',tmp,String(server.address().port),...(upstream?[upstream]:[])],
    {stdio:'inherit',timeout:45000})
  const [code]=await once(proc,'exit')
  if(failure) throw failure
  assert.equal(code,0);assert.equal(seen,3)
  console.log('PASS TLS + HTTP/2 on loopback, 3 ES256 verifications, exact header values and JSON allowlists.')
  if(!upstream) console.log('SKIP AirSIM CloudCallTarget integration (--standalone).')
} finally {
  for(const session of sessions) session.destroy()
  server?.close()
  rmSync(tmp,{recursive:true,force:true})
}
